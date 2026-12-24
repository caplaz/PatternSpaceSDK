package com.patternspace.sdk.client

import com.patternspace.sdk.client.transport.WebSocketTransport
import com.patternspace.sdk.core.events.PatternSpaceEvent
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.websocket.FrameDecodeResult
import com.patternspace.sdk.core.websocket.WebSocketFrame
import com.patternspace.sdk.core.websocket.WebSocketFrameBuffer
import com.patternspace.sdk.core.websocket.WebSocketFrameCodec
import com.patternspace.sdk.core.websocket.WebSocketHandshake
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

operator fun JSONValue?.get(member: String): JSONValue? = this?.objectValue?.get(member)

/** Waits for something that happens on another thread. */
suspend fun poll(what: String, condition: () -> Boolean) = try {
    withTimeout(10_000) { while (!condition()) delay(5) }
} catch (error: kotlinx.coroutines.TimeoutCancellationException) {
    throw AssertionError("timed out waiting until $what", error)
}

/** The error that [block] throws, which must be a [T]. */
suspend inline fun <reified T : Throwable> failure(crossinline block: suspend () -> Unit): T {
    val error = runCatching { withTimeout(10_000) { block() } }.exceptionOrNull()
    return error as? T ?: throw AssertionError("expected ${T::class.simpleName}, got $error", error)
}

fun patternChanged(marker: String) =
    """{"jsonrpc":"2.0","method":"pattern.changed","params":{"patternId":"$marker","source":"test"}}"""

/** Holds back what a socket received while [holding] is set. */
class ReceiveGate {
    private val held = mutableListOf<() -> Unit>()

    @Volatile var holding = false
    val heldCount: Int get() = synchronized(held) { held.size }

    val hook: (() -> Unit) -> Unit = { deliver ->
        if (holding) synchronized(held) { held += deliver } else deliver()
    }

    fun releaseAll() = synchronized(held) { held.toList().also { held.clear() } }.forEach { it() }
}

/** Collects `patternChanged` markers and connection failures in their order. */
class EventRecorder(client: PatternSpaceClient) {
    val markers = CopyOnWriteArrayList<String>()
    val failures = CopyOnWriteArrayList<Throwable>()

    init {
        CoroutineScope(Dispatchers.Default).launch {
            client.events.collect { event ->
                when (event) {
                    is PatternSpaceEvent.PatternChanged -> markers += event.patternId.orEmpty()
                    is PatternSpaceEvent.ConnectionFailed -> failures += event.error
                    else -> Unit
                }
            }
        }
    }
}

/**
 * A scripted host. Each client it accepted has an index and is greeted with a `ready-<index>` marker.
 *
 * @param answersUpgrade false leaves a client waiting after the TCP connection
 * @param greets false leaves a client waiting after the upgrade
 */
class TestWebSocketServer(private val answersUpgrade: Boolean = true, private val greets: Boolean = true) : Closeable {
    private class Client(val socket: Socket, val requests: CopyOnWriteArrayList<JSONValue> = CopyOnWriteArrayList())

    private val listener = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val clients = CopyOnWriteArrayList<Client>()
    private val sockets = CopyOnWriteArrayList<Socket>()
    val port: Int = listener.localPort
    val service = PatternSpaceService("test", "127.0.0.1", port)

    /** Counts TCP connections, also those without an upgrade. */
    val acceptedCount = AtomicInteger()
    val connectionCount: Int get() = clients.size

    /** Headers of the last upgrade request. */
    @Volatile var upgradeHeaders: Map<String, String> = emptyMap()

    /** Called for every request. Returns the members after the ID, such as `"result":{}`, or null to stay silent. */
    @Volatile var responder: ((JSONValue) -> String?)? = null

    init {
        thread(isDaemon = true) {
            try {
                while (true) {
                    val socket = listener.accept()
                    sockets += socket
                    acceptedCount.incrementAndGet()
                    thread(isDaemon = true) { serve(socket) }
                }
            } catch (_: IOException) {
                // Closed.
            }
        }
    }

    private fun serve(socket: Socket) = try {
        val input = socket.getInputStream().buffered()
        upgradeHeaders = WebSocketHandshake.parseHeaders(WebSocketHandshake.readHeader(input)!!.decodeToString().split("\r\n"))
        if (answersUpgrade) {
            val accept = WebSocketHandshake.acceptKey(upgradeHeaders.getValue("sec-websocket-key"))
            val answer = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
            socket.getOutputStream().write(answer.encodeToByteArray())
            val client = Client(socket)
            val index = synchronized(clients) { clients += client; clients.size - 1 }
            if (greets) send(patternChanged("ready-$index"), index)
            val frames = WebSocketFrameBuffer(expectMasked = true, maxPayloadBytes = 1 shl 20)
            val chunk = ByteArray(65_536)
            while (true) {
                val result = frames.next()
                if (result is FrameDecodeResult.Frame) {
                    receive(client, index, JSONValue.parse(result.frame.payload))
                } else {
                    val count = input.read(chunk)
                    if (count < 0) break
                    frames.append(chunk, count)
                }
            }
        }
        Unit
    } catch (_: IOException) {
        // Closed.
    }

    private fun receive(client: Client, index: Int, request: JSONValue) {
        client.requests += request
        val members = responder?.invoke(request) ?: return
        send("""{"jsonrpc":"2.0","id":"${request["id"]?.stringValue}",$members}""", index)
    }

    fun requests(index: Int = 0): List<JSONValue> = clients.getOrNull(index)?.requests.orEmpty()
    fun methods(index: Int = 0): List<String> = requests(index).mapNotNull { it["method"]?.stringValue }
    fun requestIDs(index: Int): List<String> = requests(index).mapNotNull { it["id"]?.stringValue }

    fun send(text: String, index: Int) = send(WebSocketFrame.text(text.encodeToByteArray()), index)

    fun send(frame: WebSocketFrame, index: Int) {
        val socket = clients[index].socket
        synchronized(socket) { socket.getOutputStream().write(WebSocketFrameCodec.encode(frame)) }
    }

    /** Answers every request of a client with a null result. */
    fun reply(index: Int) = requestIDs(index).forEach { send("""{"jsonrpc":"2.0","id":"$it","result":null}""", index) }

    fun closeClient(index: Int) = clients[index].socket.close()

    /** Ends the connection with a TCP reset, as a lost network does. */
    fun resetClient(index: Int) = clients[index].socket.run {
        setSoLinger(true, 0)
        close()
    }

    override fun close() {
        listener.close()
        sockets.forEach { it.close() }
    }
}

internal fun makeClient(
    server: TestWebSocketServer,
    transport: WebSocketTransport = WebSocketTransport(),
    reconnectDelayMillis: Long = 200,
) = PatternSpaceClient(server.service, null, transport, reconnectDelayMillis)

/** Runs a test with a client that is connected to a scripted host. */
suspend fun withHost(responder: (JSONValue) -> String?, body: suspend (TestWebSocketServer, PatternSpaceClient) -> Unit) {
    TestWebSocketServer().use { server ->
        server.responder = responder
        val client = makeClient(server)
        client.connect()
        try {
            body(server, client)
        } finally {
            client.disconnect()
        }
    }
}

/** The `result` of `capabilities.list` with extra features. */
fun capabilities(features: Map<String, Boolean>): String {
    val extra = features.entries.joinToString("") { ""","${it.key}":${it.value}""" }
    return """"result":{"protocolVersion":"1.4","app":{"name":"PatternSpace","version":"2.6.0","build":"1"},""" +
        """"sdkVersion":"1.5.0","platform":"macOS","authRequired":false,"namespaces":{"capabilities":["list"]},""" +
        """"features":{"events":true,"displayInventory":true,"peakWhiteControl":true,"outputColorPresets":true,""" +
        """"measurementRange":true,"catalogPatterns":true,"customICCBuilder":false,"httpBridge":false$extra}}"""
}
