package com.patternspace.sdk.server

import com.patternspace.sdk.core.models.ConnectionReadyParams
import com.patternspace.sdk.core.models.Resolution
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList

/** Limits on connections that have not finished the WebSocket handshake. */
class HandshakeLimitTest {
    private val uncaught = CopyOnWriteArrayList<Throwable>()
    private val timer = ManualTimer()
    private val sockets = CopyOnWriteArrayList<Socket>()
    private val server = PatternSpaceServer(
        token = TOKEN,
        delegate = LiveTestDelegate(),
        connectionReady = ::readyParams,
        scope = CoroutineScope(
            SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error -> uncaught += error },
        ),
        handshakeTimer = timer,
    ).also { it.start(0) }

    @After fun tearDown() {
        server.stop()
        sockets.forEach { it.close() }
        assertEquals(emptyList<Throwable>(), uncaught)
    }

    @Test fun idleSocketsDoNotBlockARealClient() {
        val idle = List(100) { open() }
        await("the limit is reached") { idle.count { it.isClosedByServer() } == 84 }
        assertEquals(16, server.pendingHandshakes)

        timer.advance(5_000)
        awaitPending(0)
        assertTrue(upgrade(open()).contains("101 Switching Protocols"))
    }

    @Test fun slowHeaderIsClosedAfter5SecondsInTotal() {
        val socket = open()
        awaitPending(1)
        repeat(4) {
            socket.sendByte()
            timer.advance(1_000)
        }
        assertFalse(socket.isClosedByServer())
        socket.sendByte()
        timer.advance(1_000)
        await("the slow connection closes") { socket.isClosedByServer() }
        awaitPending(0)
    }

    @Test fun resetsDuringTheHandshakeFreeTheirPlace() {
        repeat(50) {
            val socket = open()
            socket.sendByte()
            socket.setSoLinger(true, 0) // close with a TCP reset
            socket.close()
        }
        awaitPending(0)
        assertTrue(upgrade(open()).contains("101 Switching Protocols"))
    }

    @Test fun stopClosesUnfinishedHandshakes() {
        val idle = List(3) { open() }
        awaitPending(3)
        server.stop()
        await("all connections close") { idle.all { it.isClosedByServer() } }
        awaitPending(0)
    }

    @Test fun finishedHandshakeIsNotClosedByTheDeadline() {
        val socket = open()
        assertTrue(upgrade(socket).contains("101 Switching Protocols"))
        awaitPending(0)
        timer.advance(60_000)
        assertFalse(socket.isClosedByServer(ignoringData = true))
    }

    private fun open() = Socket("127.0.0.1", server.boundPort).also { sockets += it }

    private fun upgrade(socket: Socket): String {
        socket.soTimeout = 5_000
        val request = listOf(
            "GET /patternspace HTTP/1.1", "Host: 127.0.0.1", "Upgrade: websocket", "Connection: Upgrade",
            "Sec-WebSocket-Version: 13", "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==",
            "Authorization: Bearer $TOKEN",
        ).joinToString("\r\n", postfix = "\r\n\r\n")
        socket.getOutputStream().write(request.encodeToByteArray())
        val response = StringBuilder()
        while (!response.endsWith("\r\n\r\n")) {
            val next = socket.getInputStream().read()
            if (next < 0) break
            response.append(next.toChar())
        }
        return response.toString()
    }

    private fun Socket.sendByte() = getOutputStream().write('G'.code)

    private fun Socket.isClosedByServer(ignoringData: Boolean = false): Boolean {
        soTimeout = 20
        return try {
            var next = getInputStream().read()
            while (ignoringData && next >= 0) next = getInputStream().read()
            next < 0
        } catch (_: SocketTimeoutException) {
            false
        } catch (_: IOException) {
            true
        }
    }

    private fun awaitPending(count: Int) = await("$count pending handshakes") { server.pendingHandshakes == count }

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            check(System.nanoTime() < deadline) { "timed out waiting until $what" }
            Thread.sleep(5)
        }
    }

    private companion object {
        const val TOKEN = "test-token"

        fun readyParams(authenticated: Boolean) = ConnectionReadyParams(
            protocolVersion = "1.0", name = "PatternSpace", resolution = Resolution(1, 1), colorFormat = "RGB",
            bitDepth = 10, hdrMode = "SDR", refreshRate = 60, outputRange = "full", currentPatternId = null,
            sourceActive = true, authenticated = authenticated,
        )
    }
}

/** A deadline timer that only moves when the test says so. */
private class ManualTimer : HandshakeTimer {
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
