package com.patternspace.sdk.server.websocket

import com.patternspace.sdk.core.InternalPatternSpaceApi
import com.patternspace.sdk.core.websocket.FrameDecodeResult
import com.patternspace.sdk.core.websocket.WebSocketFrame
import com.patternspace.sdk.core.websocket.WebSocketFrameBuffer
import com.patternspace.sdk.core.websocket.WebSocketFrameCodec
import com.patternspace.sdk.core.websocket.WebSocketMessageAssembler
import com.patternspace.sdk.server.DeadlineTimer
import com.patternspace.sdk.server.OutputRequestContext
import com.patternspace.sdk.server.dispatch.JSONRPCDispatcher
import com.patternspace.sdk.server.dispatch.JSONRPCRoute
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** One accepted socket, from the HTTP header to its close. */
@OptIn(InternalPatternSpaceApi::class)
internal class ClientConnection(
    private val socket: Socket,
    private val upgradeHandler: WebSocketUpgradeHandler,
    private val dispatcher: JSONRPCDispatcher,
    private val scope: CoroutineScope,
    private val timer: DeadlineTimer,
    private val clockMillis: () -> Long,
    private val requestsPerSecond: Int,
) {
    enum class Lifecycle {
        /** Not registered as a client (yet). */
        PENDING,

        /** Reported as connected. */
        REGISTERED,

        /** Reported as disconnected, or never to be reported. */
        DISCONNECT_NOTIFIED,
    }

    /** Sent with every request of this client. */
    val id: UUID = UUID.randomUUID()

    /** Guarded by the server's state lock. */
    var lifecycle = Lifecycle.PENDING

    /** False once the client was replaced or the server stopped. Later messages are dropped. */
    @Volatile var accepting = true

    val queuedBytes: Int get() = writer.queuedBytes
    val unanswered: Int get() = unansweredRequests.get()

    private val writer = SocketWriter(socket, scope, timer)
    private val unansweredRequests = AtomicInteger()

    /** Events that came before `connectionReady`, which must be the first message. Null afterwards. */
    private var eventsBeforeReady: MutableList<ByteArray>? = mutableListOf()
    private var windowStartMillis: Long? = null
    private var requestsInWindow = 0

    /**
     * Serves the connection until it closes.
     *
     * @param onUpgraded registers the client. Returns false when the server no longer wants it.
     * @param onClosed runs exactly once, after the socket was closed.
     */
    fun start(handshakeDispatcher: CoroutineDispatcher, onUpgraded: () -> Boolean, onClosed: () -> Unit) {
        // Closing the socket also ends a blocked read. A read timeout would not be enough: it
        // starts again with every byte, so a slow sender could hold its place forever.
        val cancelDeadline = timer.schedule(HANDSHAKE_DEADLINE_MILLIS, ::close)
        scope.launch(handshakeDispatcher) {
            try {
                socket.tcpNoDelay = true
                val input = BufferedInputStream(socket.getInputStream())
                if (upgrade(input)) {
                    cancelDeadline()
                    if (onUpgraded()) withContext(Dispatchers.IO) { readFrames(input) }
                }
            } catch (_: IOException) {
                // The peer reset the connection, or close() ended a blocked read.
            }
        }.invokeOnCompletion {
            // Also runs when the scope was cancelled before the coroutine started.
            cancelDeadline()
            close()
            onClosed()
        }
    }

    fun close() {
        try {
            socket.close()
        } catch (_: IOException) {
            // Closed all the same.
        }
    }

    fun sendConnectionReady(message: ByteArray) = synchronized(this) {
        sendText(message)
        eventsBeforeReady?.forEach(::sendText)
        eventsBeforeReady = null
    }

    fun sendEvent(message: ByteArray): Unit = synchronized(this) {
        eventsBeforeReady?.add(message) ?: sendText(message)
    }

    private fun sendText(message: ByteArray) = writer.send(WebSocketFrameCodec.encode(WebSocketFrame.text(message)))

    // Handshake

    /** Returns true when the peer may become a client. */
    private suspend fun upgrade(input: BufferedInputStream): Boolean {
        val request = readHeader(input) ?: return false
        upgradeHandler.healthResponse(request)?.let {
            finish(it, input)
            return false
        }
        return when (val result = upgradeHandler.handle(request)) {
            is UpgradeResult.Accept -> {
                writer.send(result.response)
                true
            }
            is UpgradeResult.Reject -> {
                finish(result.response, input)
                false
            }
        }
    }

    /** Null when the peer closed the connection or the header is too long. */
    private fun readHeader(input: BufferedInputStream): ByteArray? {
        val header = ByteArrayOutputStream()
        var matched = 0
        while (header.size() < MAX_HEADER_BYTES) {
            val next = input.read()
            if (next < 0) return null
            header.write(next)
            matched = when {
                next == TERMINATOR[matched].code -> matched + 1
                next == TERMINATOR[0].code -> 1
                else -> 0
            }
            if (matched == TERMINATOR.length) return header.toByteArray()
        }
        return null
    }

    // Messages

    private suspend fun readFrames(input: BufferedInputStream) {
        val frames = WebSocketFrameBuffer(expectMasked = true)
        val assembler = WebSocketMessageAssembler()
        val chunk = ByteArray(65_536)
        while (true) {
            val closeCode = when (val result = frames.next()) {
                is FrameDecodeResult.Frame -> handle(assembler.consume(result.frame))
                FrameDecodeResult.Oversized -> 1009
                FrameDecodeResult.ProtocolError -> 1002
                FrameDecodeResult.Incomplete -> {
                    val count = input.read(chunk)
                    if (count < 0) return
                    frames.append(chunk, count)
                    null
                }
            }
            if (closeCode != null) return finish(WebSocketFrameCodec.encode(WebSocketFrame.close(closeCode)), input)
        }
    }

    /** Returns the status code when the connection must close. */
    private fun handle(action: WebSocketMessageAssembler.Action): Int? {
        when (action) {
            WebSocketMessageAssembler.Action.Wait -> Unit
            is WebSocketMessageAssembler.Action.Text -> handleMessage(action.bytes)
            is WebSocketMessageAssembler.Action.Pong ->
                writer.send(WebSocketFrameCodec.encode(WebSocketFrame(WebSocketFrame.Opcode.PONG, action.bytes)))
            is WebSocketMessageAssembler.Action.Close -> return action.code
        }
        return null
    }

    private fun handleMessage(message: ByteArray) {
        if (!accepting) return
        val request = JSONRPCDispatcher.parse(message)
        val route = request?.objectValue?.get("method")?.stringValue?.let(JSONRPCRoute::fromMethod)
        val limit = MAX_UNANSWERED + if (route?.isStop == true) RESERVED_FOR_STOP else 0
        if (isRateLimited() || unansweredRequests.get() >= limit) {
            return sendText(JSONRPCDispatcher.rateLimitResponse(request))
        }
        unansweredRequests.incrementAndGet()
        // Undispatched: the delegate sees requests in the order they were sent, and only waiting
        // for the outcome runs next to other requests.
        scope.launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) {
            val response = try {
                dispatcher.dispatch(request, OutputRequestContext(id))
            } finally {
                unansweredRequests.decrementAndGet()
            }
            sendText(response)
        }
    }

    private fun isRateLimited(): Boolean {
        val now = clockMillis()
        val start = windowStartMillis
        if (start == null || now - start >= 1_000) {
            windowStartMillis = now
            requestsInWindow = 0
        }
        requestsInWindow += 1
        return requestsInWindow > requestsPerSecond
    }

    /**
     * Sends the last bytes. Closing a socket with unread input makes the system discard what it
     * has not delivered, so this first reads what the peer still sends, for up to a second.
     */
    private suspend fun finish(bytes: ByteArray, input: BufferedInputStream) {
        writer.finish(bytes)
        socket.shutdownOutput()
        val end = System.nanoTime() + 1_000_000_000
        val ignored = ByteArray(4_096)
        do {
            socket.soTimeout = ((end - System.nanoTime()) / 1_000_000).toInt().coerceAtLeast(1)
        } while (input.read(ignored) >= 0 && System.nanoTime() < end)
    }

    companion object {
        const val HANDSHAKE_DEADLINE_MILLIS = 5_000L
        const val MAX_UNANSWERED = 64

        /** More places for the requests that take content off the output, for when the host is slow. */
        const val RESERVED_FOR_STOP = 8

        /** Includes the empty line at the end. */
        const val MAX_HEADER_BYTES = 16_384
        private const val TERMINATOR = "\r\n\r\n"
    }
}
