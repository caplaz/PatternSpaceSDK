package com.patternspace.sdk.server.websocket

import com.patternspace.sdk.server.DeadlineTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.Socket

/**
 * Writes to one socket in the order of the calls, without blocking the caller. Closes the socket
 * when the peer does not read: too many bytes wait, or one write takes too long.
 */
internal class SocketWriter(
    private val socket: Socket,
    private val scope: CoroutineScope,
    private val timer: DeadlineTimer,
) {
    private val queue = ArrayDeque<ByteArray>()
    private var waitingBytes = 0
    private var draining: Job? = null
    private var finished = false

    val queuedBytes: Int get() = synchronized(queue) { waitingBytes }

    /** Dropped after [finish] or once the socket is closed. */
    fun send(bytes: ByteArray) {
        synchronized(queue) { enqueue(bytes) }
    }

    /** Sends the last bytes and waits until they are written. */
    suspend fun finish(bytes: ByteArray) {
        val job = synchronized(queue) {
            enqueue(bytes)
            finished = true
            draining
        }
        job?.join()
    }

    private fun enqueue(bytes: ByteArray) {
        if (finished || socket.isClosed) return
        // One answer may be larger than the limit, as long as nothing else waits.
        if (waitingBytes > 0 && waitingBytes + bytes.size > MAX_WAITING_BYTES) return abandon()
        queue += bytes
        waitingBytes += bytes.size
        if (draining == null) draining = scope.launch(Dispatchers.IO) { drain() }
    }

    private fun drain() {
        while (true) {
            val next = synchronized(queue) {
                queue.firstOrNull() ?: return run { draining = null }
            }
            val cancelDeadline = timer.schedule(WRITE_DEADLINE_MILLIS) { close() }
            try {
                socket.getOutputStream().write(next)
            } catch (_: IOException) {
                return synchronized(queue) { abandon() }
            } finally {
                cancelDeadline()
            }
            synchronized(queue) {
                // Empty when the queue was abandoned during the write.
                if (queue.removeFirstOrNull() != null) waitingBytes -= next.size
            }
        }
    }

    private fun abandon() {
        finished = true
        queue.clear()
        waitingBytes = 0
        close()
    }

    private fun close() {
        try {
            socket.close()
        } catch (_: IOException) {
            // Closed all the same.
        }
    }

    companion object {
        const val MAX_WAITING_BYTES = 1_048_576
        const val WRITE_DEADLINE_MILLIS = 10_000L
    }
}
