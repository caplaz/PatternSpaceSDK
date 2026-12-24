package com.patternspace.sdk.client.transport

import com.patternspace.sdk.client.PatternSpaceClientError
import com.patternspace.sdk.client.PatternSpaceService
import com.patternspace.sdk.core.models.SignalSnapshotResponse
import com.patternspace.sdk.core.websocket.FrameDecodeResult
import com.patternspace.sdk.core.websocket.WebSocketFrame
import com.patternspace.sdk.core.websocket.WebSocketFrameBuffer
import com.patternspace.sdk.core.websocket.WebSocketFrameCodec
import com.patternspace.sdk.core.websocket.WebSocketHandshake
import com.patternspace.sdk.core.websocket.WebSocketMessageAssembler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Base64

internal class ClientTimeouts(
    /** For the TCP connection, again for the answer to the upgrade, and again for the first message. */
    val openMillis: Long = 5_000,
    val callMillis: Long = 30_000,
)

/**
 * WebSocket connection to one host at a time.
 *
 * Everything that changes its state, and every callback, runs on one serial queue. Each socket has a
 * generation number, and what a socket delivers counts only while its generation is current. So a
 * late message or failure of a replaced socket can never reach the client after the new socket's.
 *
 * @param receiveHook lets a test hold back what a socket received; it must call its argument once
 */
internal class WebSocketTransport(
    val timeouts: ClientTimeouts = ClientTimeouts(),
    private val receiveHook: (deliver: () -> Unit) -> Unit = { it() },
) {
    sealed class EndReason {
        /** The socket failed, or the host closed it when [error] is null. */
        class Failed(val error: Exception?) : EndReason()

        /** [connect] opened a new one. */
        data object Replaced : EndReason()

        /** [disconnect] closed it. */
        data object Closed : EndReason()
    }

    /** @param tag what the caller passed to the [connect] that opened the socket */
    class Disconnect(val generation: Long, val tag: Long, val reason: EndReason)

    private class Connection(val generation: Long, val tag: Long) {
        val socket = Socket()

        /** Messages wait here until the socket is open. The limit only stops a host that never reads. */
        val outgoing = Channel<ByteArray>(1_024)
    }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Dispatchers.Default.limitedParallelism(1)
    private val random = SecureRandom()

    /** Called on the queue, in the order the host sent the messages. Set before [connect]. */
    var onMessage: (ByteArray) -> Unit = {}

    /** Called on the queue exactly once for each socket. Set before [connect]. */
    var onDisconnect: (Disconnect) -> Unit = {}

    // Used on the queue only.
    private var generation = 0L
    private var current: Connection? = null

    /** Opens a new connection. A current one is closed first and reported as replaced. */
    fun connect(service: PatternSpaceService, token: String?, tag: Long = 0) = enqueue {
        end(EndReason.Replaced)
        generation += 1
        val connection = Connection(generation, tag)
        current = connection
        scope.launch {
            val error = try {
                run(connection, service, token)
                null
            } catch (error: IOException) {
                error
            } catch (error: PatternSpaceClientError) {
                error
            }
            receiveHook { fail(connection.generation, error) }
        }
    }

    fun disconnect() = enqueue { end(EndReason.Closed) }

    /**
     * Sends a message, or keeps it until the connection is open.
     *
     * @param accepted called on the queue before the message is sent, with the generation it belongs
     *   to, or null when there is no connection and the message is dropped
     */
    fun send(message: ByteArray, accepted: (generation: Long?) -> Unit) = enqueue {
        val connection = current
        accepted(connection?.generation)
        if (connection != null) enqueueFrame(connection, WebSocketFrame.text(message))
    }

    /** Ends a generation as failed, if it is still current. */
    fun fail(generation: Long, error: Exception?) = enqueue {
        if (current?.generation == generation) end(EndReason.Failed(error))
    }

    /** Returns once everything asked so far has been done. */
    suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        enqueue { done.complete(Unit) }
        done.await()
    }

    private fun enqueue(block: () -> Unit) {
        scope.launch(queue) { block() }
    }

    private fun end(reason: EndReason) {
        val connection = current ?: return
        current = null
        connection.outgoing.close()
        connection.close()
        onDisconnect(Disconnect(connection.generation, connection.tag, reason))
    }

    // One socket

    /** Opens the socket and reads until the host closes it. */
    private suspend fun run(connection: Connection, service: PatternSpaceService, token: String?) {
        val socket = connection.socket
        val input = withDeadline(connection) {
            socket.connect(InetSocketAddress(service.host, service.port), timeouts.openMillis.toInt())
            socket.tcpNoDelay = true
            socket.keepAlive = true
            BufferedInputStream(socket.getInputStream())
        }
        withDeadline(connection) { upgrade(socket, input, service, token) }
        val writer = scope.launch { write(connection) }
        // Every host greets a new client with connectionReady.
        val greeting = startDeadline(connection)
        try {
            read(connection, input, onFirstMessage = greeting::cancel)
        } finally {
            greeting.cancel()
            writer.cancel()
        }
    }

    /** Reports the failure without waiting for the blocked call, which closing the socket ends. */
    private fun startDeadline(connection: Connection): Job = scope.launch {
        delay(timeouts.openMillis)
        fail(connection.generation, SocketTimeoutException("The host did not answer in time"))
    }

    private inline fun <T> withDeadline(connection: Connection, block: () -> T): T {
        val deadline = startDeadline(connection)
        try {
            return block()
        } finally {
            deadline.cancel()
        }
    }

    private fun upgrade(socket: Socket, input: BufferedInputStream, service: PatternSpaceService, token: String?) {
        val key = Base64.getEncoder().encodeToString(ByteArray(16).also(random::nextBytes))
        val address = service.host.substringBefore('%').let { if (':' in it) "[$it]" else it }
        val request = "GET /patternspace HTTP/1.1\r\nHost: $address:${service.port}\r\n" +
            "Upgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: $key\r\n" +
            token?.let { "Authorization: Bearer $it\r\n" }.orEmpty() + "\r\n"
        socket.getOutputStream().write(request.encodeToByteArray())

        val lines = (WebSocketHandshake.readHeader(input) ?: throw IOException("The host closed the connection"))
            .decodeToString().split("\r\n")
        val status = Regex("HTTP/1\\.1 (\\d{3})( .*)?").matchEntire(lines.first())?.groupValues?.get(1)?.toInt()
            ?: throw IOException("The host does not speak HTTP")
        if (status != 101) throw PatternSpaceClientError.ConnectionRefused(status)
        val headers = WebSocketHandshake.parseHeaders(lines)
        if (headers["upgrade"]?.lowercase() != "websocket" ||
            headers["sec-websocket-accept"] != WebSocketHandshake.acceptKey(key)
        ) {
            throw IOException("The host does not speak WebSocket")
        }
    }

    private suspend fun write(connection: Connection) {
        try {
            for (frame in connection.outgoing) connection.socket.getOutputStream().write(frame)
        } catch (error: IOException) {
            fail(connection.generation, error)
        }
    }

    private suspend fun read(connection: Connection, input: BufferedInputStream, onFirstMessage: () -> Unit) {
        var isFirst = true
        val frames = WebSocketFrameBuffer(expectMasked = false, maxPayloadBytes = MAX_MESSAGE_BYTES)
        val assembler = WebSocketMessageAssembler(MAX_MESSAGE_BYTES)
        val chunk = ByteArray(65_536)
        while (true) {
            when (val result = frames.next()) {
                FrameDecodeResult.Incomplete -> {
                    val count = input.read(chunk)
                    if (count < 0) return
                    frames.append(chunk, count)
                }
                FrameDecodeResult.Oversized -> throw IOException("The host sent a message that is too long")
                FrameDecodeResult.ProtocolError -> throw IOException("The host broke the WebSocket protocol")
                is FrameDecodeResult.Frame -> when (val action = assembler.consume(result.frame)) {
                    WebSocketMessageAssembler.Action.Wait -> Unit
                    is WebSocketMessageAssembler.Action.Text -> {
                        if (isFirst) onFirstMessage()
                        isFirst = false
                        deliver(connection, action.bytes)
                    }
                    is WebSocketMessageAssembler.Action.Pong ->
                        enqueue { enqueueFrame(connection, WebSocketFrame(WebSocketFrame.Opcode.PONG, action.bytes)) }
                    is WebSocketMessageAssembler.Action.Close -> {
                        if (action.code == 1000) return
                        throw IOException("The host sent an invalid message")
                    }
                }
            }
        }
    }

    /** Waits until the message is handled, so a fast host cannot fill the memory. */
    private suspend fun deliver(connection: Connection, message: ByteArray) {
        val handled = CompletableDeferred<Unit>()
        receiveHook {
            enqueue {
                if (connection === current) onMessage(message)
                handled.complete(Unit)
            }
        }
        handled.await()
    }

    private fun enqueueFrame(connection: Connection, frame: WebSocketFrame) {
        val bytes = WebSocketFrameCodec.encode(frame, mask = ByteArray(4).also(random::nextBytes))
        val result = connection.outgoing.trySend(bytes)
        if (result.isFailure && !result.isClosed) fail(connection.generation, IOException("The host does not read"))
    }

    private fun Connection.close() {
        try {
            socket.close()
        } catch (_: IOException) {
            // Closed all the same.
        }
    }

    private companion object {
        /** A signal snapshot is the largest answer. */
        const val MAX_MESSAGE_BYTES = SignalSnapshotResponse.MAXIMUM_PAYLOAD_BYTES
    }
}
