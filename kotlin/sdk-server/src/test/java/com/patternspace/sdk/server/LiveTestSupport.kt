@file:OptIn(InternalPatternSpaceApi::class)

package com.patternspace.sdk.server

import com.patternspace.sdk.core.InternalPatternSpaceApi
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.models.PlatformName
import com.patternspace.sdk.core.websocket.FrameDecodeResult
import com.patternspace.sdk.core.websocket.WebSocketFrame
import com.patternspace.sdk.core.websocket.WebSocketFrame.Opcode
import com.patternspace.sdk.core.websocket.WebSocketFrameBuffer
import com.patternspace.sdk.core.websocket.WebSocketFrameCodec
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import java.io.Closeable
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random

const val TOKEN = "test-token"

/** Blocks until the condition holds, for things that happen on the server's own threads. */
fun await(what: String, condition: () -> Boolean) {
    val deadline = System.nanoTime() + 10_000_000_000
    while (!condition()) {
        check(System.nanoTime() < deadline) { "timed out waiting until $what" }
        Thread.sleep(2)
    }
}

fun freePort(): Int = ServerSocket(0).use { it.localPort }

/** A server on a free port. Closing it fails the test if an exception escaped, which ends an Android app. */
internal class LiveServer(
    val delegate: MockDelegate = MockDelegate(),
    token: String? = TOKEN,
    timer: DeadlineTimer? = null,
    clockMillis: () -> Long = { System.nanoTime() / 1_000_000 },
    requestsPerSecond: Int = Int.MAX_VALUE,
    connectionReady: (Boolean) -> com.patternspace.sdk.core.models.ConnectionReadyParams = ::readyParams,
) : Closeable {
    private val uncaught = CopyOnWriteArrayList<Throwable>()
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error -> uncaught += error },
    )
    val server = PatternSpaceServer(
        token, PlatformName.ANDROID, delegate, connectionReady, scope, timer ?: DeadlineTimer.on(scope), clockMillis, requestsPerSecond,
    )
    val listenerEvents = LinkedBlockingQueue<PatternSpaceServerListenerEvent>()

    /** `connected` or a disconnect reason, with the client's ID. */
    val clientEvents = CopyOnWriteArrayList<Pair<String, UUID>>()
    val port: Int get() = server.boundPort

    init {
        server.onListenerEvent = { listenerEvents += it }
        server.onClientConnected = { clientEvents += "connected" to it }
        server.onClientDisconnected = { id, reason -> clientEvents += reason.name to id }
    }

    fun start(port: Int = 0): LiveServer {
        server.start(port)
        val event = nextListenerEvent()
        assertEquals(PatternSpaceServerListenerEvent.Ready(server.boundPort), event)
        return this
    }

    fun nextListenerEvent(): PatternSpaceServerListenerEvent? = listenerEvents.poll(5, TimeUnit.SECONDS)

    /** Connects and waits for `connectionReady`. */
    fun client(token: String? = TOKEN): RawClient = RawClient(port).also {
        it.upgrade(token)
        assertEquals("connectionReady", it.nextMessage()["method"]?.stringValue)
    }

    override fun close() {
        server.stop()
        assertEquals(emptyList<Throwable>(), uncaught)
    }
}

/** Runs a test body against a started server. */
internal fun serve(live: LiveServer = LiveServer(), body: (LiveServer) -> Unit) = live.start().use(body)

/** A client that controls every byte it sends. A WebSocket library would choose where to split. */
internal class RawClient(port: Int) : Closeable {
    val socket = Socket("127.0.0.1", port).apply {
        soTimeout = 10_000
        tcpNoDelay = true
    }
    private val frames = WebSocketFrameBuffer(expectMasked = false, maxPayloadBytes = 8 * 1_048_576)
    private val chunk = ByteArray(65_536)

    fun send(bytes: ByteArray) = socket.getOutputStream().write(bytes)
    fun send(text: String) = send(text.encodeToByteArray())

    fun upgrade(token: String?) {
        send(upgradeRequest(token))
        check(readHeader().startsWith("HTTP/1.1 101"))
    }

    /** Leaves the bytes after the header for [nextFrame]. */
    fun readHeader(): String {
        val header = StringBuilder()
        while (!header.endsWith("\r\n\r\n")) {
            val next = socket.getInputStream().read()
            if (next < 0) break
            header.append(next.toChar())
        }
        return header.toString()
    }

    fun nextFrame(): WebSocketFrame {
        while (true) {
            when (val result = frames.next()) {
                is FrameDecodeResult.Frame -> return result.frame
                FrameDecodeResult.Incomplete -> {
                    val count = socket.getInputStream().read(chunk)
                    if (count < 0) throw IOException("The server closed the connection")
                    frames.append(chunk, count)
                }
                else -> error("The server sent an invalid frame: $result")
            }
        }
    }

    fun nextMessage(): JSONValue {
        val frame = nextFrame()
        assertEquals(Opcode.TEXT, frame.opcode)
        return JSONValue.parse(frame.payload)
    }

    /** Payload of the next frame, which must close the connection, followed by the end of the stream. */
    fun closeCode(): Int {
        val frame = nextFrame()
        assertEquals(Opcode.CLOSE, frame.opcode)
        assertEquals(-1, socket.getInputStream().read())
        return (frame.payload[0].toInt() and 0xff shl 8) or (frame.payload[1].toInt() and 0xff)
    }

    fun request(id: Int, method: String, params: String? = "{}") = send(masked(request(method, params, id.toString())))

    fun isClosedByServer(ignoringData: Boolean = false): Boolean {
        val previous = socket.soTimeout
        socket.soTimeout = 20
        return try {
            var next = socket.getInputStream().read()
            while (ignoringData && next >= 0) next = socket.getInputStream().read(chunk)
            next < 0
        } catch (_: SocketTimeoutException) {
            false
        } catch (_: IOException) {
            true
        } finally {
            if (!socket.isClosed) socket.soTimeout = previous
        }
    }

    override fun close() = socket.close()

    companion object {
        fun upgradeRequest(token: String?, extraHeaders: String = ""): String =
            "GET /patternspace HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n" +
                token?.let { "Authorization: Bearer $it\r\n" }.orEmpty() + extraHeaders + "\r\n"

        fun masked(payload: ByteArray, opcode: Opcode = Opcode.TEXT, fin: Boolean = true): ByteArray =
            WebSocketFrameCodec.encode(WebSocketFrame(opcode, payload, fin), Random.nextBytes(4))

        /** One message in frames of [size] bytes. */
        fun fragments(message: ByteArray, size: Int): List<ByteArray> = message.indices.step(size).map { start ->
            val end = minOf(start + size, message.size)
            masked(message.copyOfRange(start, end), if (start == 0) Opcode.TEXT else Opcode.CONTINUATION, fin = end == message.size)
        }
    }
}

/** A deadline timer that only moves when the test says so. */
internal class ManualTimer : DeadlineTimer {
    private class Entry(val at: Long, val action: () -> Unit)

    private val entries = mutableListOf<Entry>()
    private var now = 0L

    override fun schedule(delayMillis: Long, action: () -> Unit): () -> Unit {
        val entry = synchronized(this) { Entry(now + delayMillis, action).also { entries += it } }
        return { synchronized(this) { entries -= entry } }
    }

    fun advance(millis: Long) {
        val due = synchronized(this) {
            now += millis
            entries.filter { it.at <= now }.also { entries -= it.toSet() }
        }
        due.forEach { it.action() }
    }
}
