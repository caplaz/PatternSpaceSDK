package com.patternspace.sdk.server

import com.patternspace.sdk.core.events.PatternSpaceEvent
import com.patternspace.sdk.core.json.JSONRPCErrorPayload
import com.patternspace.sdk.core.json.JSONRPCNotification
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.ConnectionReadyParams
import com.patternspace.sdk.server.dispatch.JSONRPCDispatcher
import com.patternspace.sdk.server.websocket.WebSocketFrame
import com.patternspace.sdk.server.websocket.WebSocketFrameCodec
import com.patternspace.sdk.server.websocket.FrameDecodeResult
import com.patternspace.sdk.server.websocket.UpgradeResult
import com.patternspace.sdk.server.websocket.WebSocketUpgradeHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.net.ServerSocket
import java.net.Socket

/**
 * WebSocket JSON-RPC server for hosts that support PatternSpace Link.
 *
 * It serves one client: a new authenticated client replaces the current one.
 *
 * Connections that have not finished the handshake are limited to 16 at once and 5 seconds each.
 */
public class PatternSpaceServer internal constructor(
    private val token: String?,
    delegate: PatternSpaceServerDelegate,
    private val connectionReady: (authenticated: Boolean) -> ConnectionReadyParams,
    private val scope: CoroutineScope,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    handshakeTimer: HandshakeTimer,
) {
    /**
     * @param token bearer token that clients must send in the `Authorization` header, or null to
     *   accept every client. Use null only on a trusted local network.
     * @param connectionReady builds the first message sent to each new client.
     */
    public constructor(
        token: String?,
        delegate: PatternSpaceServerDelegate,
        connectionReady: (authenticated: Boolean) -> ConnectionReadyParams,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ) : this(
        token = token,
        delegate = delegate,
        connectionReady = connectionReady,
        scope = scope,
        handshakeTimer = HandshakeTimer { delayMillis, action ->
            val job = scope.launch(Dispatchers.Default) {
                delay(delayMillis)
                action()
            }
            val cancel: () -> Unit = { job.cancel() }
            cancel
        },
    )

    private val pending = PendingHandshakes(handshakeTimer)

    // Unauthenticated peers block here, not on the threads that the host app shares.
    private val handshakeDispatcher = Dispatchers.IO.limitedParallelism(PendingHandshakes.MAX_PENDING)
    private val dispatcher = JSONRPCDispatcher(delegate)
    private val clients = LinkedHashSet<ClientSession>()
    private val authenticatedOnConnect = token != null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    @Volatile private var stopping = false

    internal val pendingHandshakes: Int get() = pending.count

    /** The port the server listens on, or 0 when it is stopped. */
    public val boundPort: Int get() = serverSocket?.localPort ?: 0

    /** Starts listening. Throws if the port cannot be bound. */
    public fun start(port: Int = DEFAULT_PORT, deviceName: String = "PatternSpace") {
        if (serverSocket != null) return
        stopping = false
        val socket = ServerSocket(port)
        serverSocket = socket
        pending.open()
        acceptJob = scope.launch(Dispatchers.IO) {
            while (isActive && !socket.isClosed) {
                try {
                    handleSocket(socket.accept(), deviceName)
                } catch (error: Exception) {
                    if (stopping || socket.isClosed) break
                    delay(ACCEPT_RETRY_DELAY_MILLIS) // keep a persistently failing accept from spinning
                }
            }
        }
    }

    internal fun register(client: ClientSession) {
        val evicted = clients.toList()
        clients.clear()
        evicted.forEach { it.close() }
        clients.add(client)
        sendConnectionReady(client)
    }

    internal suspend fun dispatch(data: ByteArray): ByteArray = dispatcher.dispatch(data)

    /** Sends an event to the connected client. */
    public fun broadcast(event: PatternSpaceEvent) {
        val payload = encodeEvent(event) ?: return
        val frame = WebSocketFrameCodec.encode(WebSocketFrame(WebSocketFrame.Opcode.TEXT, payload))
        clients.forEach { it.send(frame) }
    }

    /** Stops listening and closes every connection. */
    public fun stop() {
        stopping = true
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        pending.closeAll()
        val snapshot = clients.toList()
        clients.clear()
        snapshot.forEach { it.close() }
    }

    internal fun encodedEventForTest(event: PatternSpaceEvent): ByteArray =
        encodeEvent(event) ?: throw IllegalStateException("failed to encode notification")

    private fun sendConnectionReady(client: ClientSession) {
        val params = JSONValue.parse(JSONValue.json.encodeToString(connectionReady(authenticatedOnConnect)))
        val payload = JSONRPCNotification("connectionReady", params).toJsonValue()
        client.send(WebSocketFrameCodec.encode(WebSocketFrame(WebSocketFrame.Opcode.TEXT, JSONValue.stringify(payload).encodeToByteArray())))
    }

    private fun handleSocket(socket: Socket, deviceName: String) {
        if (!pending.admit(socket)) {
            runCatching { socket.close() }
            return
        }
        scope.launch(handshakeDispatcher) {
            // A peer can reset the connection at any point, and the deadline or stop() can close
            // it during a read. Neither may escape: an uncaught exception ends an Android app.
            try {
                SocketClientSession(socket).use { session ->
                    if (acceptHandshake(session, socket)) withContext(Dispatchers.IO) { readFrames(session) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The connection is already closed by `use`.
            }
        }.invokeOnCompletion {
            // Also runs when the scope was cancelled before the coroutine started.
            pending.finish(socket)
            runCatching { socket.close() }
        }
    }

    /** Returns true when the client is registered and its frames can be read. */
    private fun acceptHandshake(session: SocketClientSession, socket: Socket): Boolean {
        try {
            val request = readHttpRequest(socket) ?: return false
            return when (val upgrade = WebSocketUpgradeHandler(token).handle(request)) {
                is UpgradeResult.Accept -> {
                    session.send(upgrade.data)
                    val running = pending.finish(socket)
                    if (running) register(session)
                    // stop() may have run between the two calls above and missed this client.
                    if (stopping) session.close()
                    running
                }
                is UpgradeResult.Reject -> {
                    session.send(upgrade.data)
                    false
                }
            }
        } finally {
            pending.finish(socket)
        }
    }

    private fun readHttpRequest(socket: Socket): ByteArray? {
        val input = socket.getInputStream()
        val bytes = ArrayList<Byte>()
        while (bytes.size < 16_384) {
            val next = input.read()
            if (next < 0) return null
            bytes.add(next.toByte())
            val size = bytes.size
            if (size >= 4 &&
                bytes[size - 4] == '\r'.code.toByte() &&
                bytes[size - 3] == '\n'.code.toByte() &&
                bytes[size - 2] == '\r'.code.toByte() &&
                bytes[size - 1] == '\n'.code.toByte()
            ) return bytes.toByteArray()
        }
        return null
    }

    private suspend fun readFrames(session: SocketClientSession) {
        var buffer = ByteArray(0)
        while (!session.isClosed) {
            val chunk = session.receiveAvailable() ?: break
            buffer += chunk
            while (true) {
                when (val decoded = WebSocketFrameCodec.decode(buffer)) {
                    FrameDecodeResult.Incomplete -> break
                    FrameDecodeResult.Oversized -> {
                        session.send(closeFrame(1009))
                        session.close()
                        return
                    }
                    FrameDecodeResult.ProtocolError -> {
                        session.send(closeFrame(1002))
                        session.close()
                        return
                    }
                    is FrameDecodeResult.Frame -> {
                        buffer = buffer.copyOfRange(decoded.consumed, buffer.size)
                        handleFrame(decoded.frame, session)
                    }
                }
            }
        }
    }

    private suspend fun handleFrame(frame: WebSocketFrame, session: SocketClientSession) {
        when (frame.opcode) {
            WebSocketFrame.Opcode.TEXT -> {
                val response = if (session.allowTextRequest(clockMillis())) {
                    dispatch(frame.payload)
                } else {
                    rateLimitResponse(frame.payload)
                }
                session.send(WebSocketFrameCodec.encode(WebSocketFrame(WebSocketFrame.Opcode.TEXT, response)))
            }
            WebSocketFrame.Opcode.PING -> session.send(WebSocketFrameCodec.encode(WebSocketFrame(WebSocketFrame.Opcode.PONG, frame.payload)))
            WebSocketFrame.Opcode.CLOSE -> {
                // Swift always replies with a normal-closure status (1000), never echoing the
                // client payload. This server does the same.
                session.send(closeFrame(1000))
                session.close()
            }
            else -> Unit
        }
    }

    private fun closeFrame(code: Int): ByteArray {
        val payload = byteArrayOf(((code shr 8) and 0xff).toByte(), (code and 0xff).toByte())
        return WebSocketFrameCodec.encode(WebSocketFrame(WebSocketFrame.Opcode.CLOSE, payload))
    }

    private fun rateLimitResponse(requestPayload: ByteArray): ByteArray {
        // Swift only preserves string/int ids, coercing other types to null.
        // This server does the same.
        val id = runCatching {
            when (val parsed = JSONValue.parse(requestPayload).objectValue?.get("id")) {
                is JSONValue.StringValue, is JSONValue.IntValue -> parsed
                else -> JSONValue.Null
            }
        }.getOrDefault(JSONValue.Null)
        return JSONValue.stringify(
            jsonObjectOf(
                "jsonrpc" to "2.0".jsonString(),
                "id" to id,
                "error" to JSONRPCErrorPayload(
                    PSErrorCode.RATE_LIMIT_EXCEEDED.rawValue,
                    PSErrorCode.RATE_LIMIT_EXCEEDED.defaultMessage,
                ).toJsonValue(),
            ),
        ).encodeToByteArray()
    }

    private fun encodeEvent(event: PatternSpaceEvent): ByteArray? {
        val notification = when (event) {
            is PatternSpaceEvent.ConnectionReady -> JSONRPCNotification(
                "connectionReady",
                JSONValue.parse(JSONValue.json.encodeToString(event.params)),
            )
            is PatternSpaceEvent.PatternChanged -> JSONRPCNotification(
                "pattern.changed",
                jsonObjectOf(
                    "patternId" to (event.patternId?.jsonString() ?: JSONValue.Null),
                    "source" to event.source.jsonString(),
                ),
            )
            is PatternSpaceEvent.DeviceStatusChanged -> JSONRPCNotification(
                "device.statusChanged",
                JSONValue.parse(JSONValue.json.encodeToString(event.snapshot)),
            )
            is PatternSpaceEvent.DisplayChanged -> JSONRPCNotification(
                "display.changed",
                JSONValue.parse(JSONValue.json.encodeToString(event.result)),
            )
            is PatternSpaceEvent.ConnectionFailed -> return null
        }
        return JSONValue.stringify(notification.toJsonValue()).encodeToByteArray()
    }
}

internal interface ClientSession {
    fun send(bytes: ByteArray)
    fun close()
}

private class SocketClientSession(private val socket: Socket) : ClientSession, AutoCloseable {
    val isClosed: Boolean get() = socket.isClosed
    private var windowStartMillis: Long = 0
    private var requestsInWindow: Int = 0

    fun allowTextRequest(nowMillis: Long): Boolean {
        if (windowStartMillis == 0L || nowMillis - windowStartMillis >= 1_000L) {
            windowStartMillis = nowMillis
            requestsInWindow = 0
        }
        requestsInWindow += 1
        return requestsInWindow <= 60
    }

    fun receiveAvailable(maxBytes: Int = 65_536): ByteArray? {
        val buffer = ByteArray(maxBytes)
        val count = runCatching { socket.getInputStream().read(buffer) }.getOrNull() ?: return null
        return if (count < 0) null else buffer.copyOf(count)
    }

    override fun send(bytes: ByteArray) {
        synchronized(socket) {
            runCatching {
                socket.getOutputStream().write(bytes)
                socket.getOutputStream().flush()
            }.onFailure {
                close()
            }
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }
}

private operator fun ByteArray.plus(other: ByteArray): ByteArray {
    val out = copyOf(size + other.size)
    other.copyInto(out, size)
    return out
}

private const val DEFAULT_PORT = 7878
private const val ACCEPT_RETRY_DELAY_MILLIS = 100L
