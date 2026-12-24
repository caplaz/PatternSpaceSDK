package com.patternspace.sdk.server

import java.net.Socket

/** Runs an action after a delay. Returns a function that cancels it. Tests replace it. */
internal fun interface HandshakeTimer {
    fun schedule(delayMillis: Long, action: () -> Unit): () -> Unit
}

/**
 * Connections that have not finished the WebSocket handshake, and so have not proved that they
 * know the token. Anyone on the network can open one, so their number and lifetime are limited.
 */
internal class PendingHandshakes(private val timer: HandshakeTimer) {
    private val cancelDeadline = HashMap<Socket, () -> Unit>()
    private var open = false

    val count: Int get() = synchronized(this) { cancelDeadline.size }

    fun open() = synchronized(this) { open = true }

    /** Returns false when the server is stopped or full; the caller then closes the socket. */
    fun admit(socket: Socket): Boolean = synchronized(this) {
        if (!open || cancelDeadline.size >= MAX_PENDING) return false
        // Closing the socket also ends a blocked read. A read timeout would not be enough: it
        // starts again with every byte, so a slow sender could hold its place forever.
        cancelDeadline[socket] = timer.schedule(DEADLINE_MILLIS) { runCatching { socket.close() } }
        true
    }

    /** Ends the handshake, whatever its outcome. Returns false if the server stopped meanwhile. */
    fun finish(socket: Socket): Boolean = synchronized(this) {
        cancelDeadline.remove(socket)?.invoke()
        open
    }

    fun closeAll() {
        val sockets = synchronized(this) {
            open = false
            cancelDeadline.keys.toList()
        }
        sockets.forEach { runCatching { it.close() } }
    }

    companion object {
        const val MAX_PENDING = 16
        const val DEADLINE_MILLIS = 5_000L
    }
}
