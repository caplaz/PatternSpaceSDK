package com.patternspace.sdk.client

import com.patternspace.sdk.client.transport.ClientTimeouts
import com.patternspace.sdk.client.transport.WebSocketTransport
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.SignalSnapshotResponse
import com.patternspace.sdk.core.websocket.WebSocketFrame
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList

/** Time limits, and what a silent or hostile host can do. Swift has the tests about calls too. */
class PatternSpaceClientTest {
    private fun quick(openMillis: Long = 5_000, callMillis: Long = 30_000) = WebSocketTransport(ClientTimeouts(openMillis, callMillis))

    @Test fun droppedConnectionFailsPendingCallsOnce() = pendingCallsFail { it.closeClient(0) }

    @Test fun resetConnectionFailsPendingCallsWithTheSameError() = pendingCallsFail { it.resetClient(0) }

    @Test fun protocolErrorFailsPendingCallsWithTheSameError() =
        pendingCallsFail { it.send(WebSocketFrame(WebSocketFrame.Opcode.BINARY, byteArrayOf(1)), 0) }

    private fun pendingCallsFail(cause: (TestWebSocketServer) -> Unit) = runBlocking {
        supervisorScope {
            TestWebSocketServer().use { server ->
                val client = makeClient(server)
                client.connect()
                val calls = List(3) { async { client.device.status() } }
                poll("the calls are sent") { server.requestIDs(0).size == 3 }
                cause(server)
                for (call in calls) assertEquals(PatternSpaceClientError.Disconnected, failure<Exception> { call.await() })
                assertEquals(0, client.session.pendingCount)
                client.disconnect()
            }
        }
    }

    @Test fun onlyTheUnansweredCallTimesOut() = runBlocking {
        supervisorScope {
            TestWebSocketServer().use { server ->
                val client = makeClient(server, quick(callMillis = 1_000))
                client.connect()
                val first = async { client.device.status() }
                poll("the first call is sent") { server.requestIDs(0).size == 1 }
                delay(500)
                val second = async { client.device.info() }
                assertEquals(PatternSpaceClientError.TimedOut("device.status"), failure<Exception> { first.await() })
                assertEquals(PatternSpaceClientError.Disconnected, failure<Exception> { second.await() })
                client.disconnect()
            }
        }
    }

    @Test fun lateAnswerFromTheOldConnectionIsIgnored() = runBlocking {
        TestWebSocketServer().use { server ->
            val gate = ReceiveGate()
            val client = makeClient(server, WebSocketTransport(receiveHook = gate.hook))
            val events = EventRecorder(client)
            client.connect()
            poll("the connection is ready") { events.markers.size == 1 }
            val old = launch { failure<PatternSpaceClientError> { client.session.call("old") } }
            poll("the call is sent") { server.requestIDs(0).size == 1 }
            gate.holding = true
            server.reply(0)
            poll("the answer is held") { gate.heldCount == 1 }
            gate.holding = false
            client.connect()
            old.join()
            server.responder = { """"result":"new"""" }
            gate.releaseAll()
            assertEquals("new", client.session.call("new").stringValue)
            client.disconnect()
        }
    }

    @Test fun reconnectDelayDoublesTo30SecondsAndResets() = runBlocking {
        val closedPort = ServerSocket(0).use { it.localPort }
        val delays = CopyOnWriteArrayList<Long>()
        val refused = PatternSpaceClient(
            PatternSpaceService("test", "127.0.0.1", closedPort), null, WebSocketTransport(),
            sleep = { delays += it; if (delays.size >= 7) delay(60_000) },
        )
        refused.connect()
        poll("seven attempts failed") { delays.size == 7 }
        assertEquals(listOf(1_000L, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000), delays)
        refused.disconnect()

        TestWebSocketServer().use { server ->
            delays.clear()
            val client = PatternSpaceClient(server.service, null, WebSocketTransport(), sleep = { delays += it })
            val events = EventRecorder(client)
            client.connect()
            poll("the first connection is ready") { events.markers.size == 1 }
            server.closeClient(0)
            poll("the second connection is ready") { events.markers.size == 2 }
            server.closeClient(1)
            poll("the third connection is ready") { events.markers.size == 3 }
            server.send(
                """{"jsonrpc":"2.0","method":"connectionReady","params":{"protocolVersion":"1.4","name":"Test",""" +
                    """"resolution":{"width":1,"height":1},"colorFormat":"RGB","bitDepth":10,"hdrMode":"SDR","refreshRate":60,""" +
                    """"outputRange":"full","sourceActive":true,"authenticated":true}}""",
                2,
            )
            server.closeClient(2)
            poll("the fourth connection is ready") { events.markers.size == 4 }
            assertEquals(listOf(1_000L, 2_000, 1_000), delays)
            client.disconnect()
        }
    }

    @Test fun disconnectStopsReconnecting() = runBlocking {
        TestWebSocketServer().use { server ->
            val client = makeClient(server, reconnectDelayMillis = 20)
            client.connect()
            poll("the client is connected") { server.connectionCount == 1 }
            client.disconnect()
            withTimeout(5_000) { client.events.toList() } // The flow ends.
            delay(200)
            assertEquals(1, server.acceptedCount.get())
        }
    }

    private fun silentHost(server: TestWebSocketServer) = runBlocking {
        server.use {
            val client = makeClient(server, quick(openMillis = 200), reconnectDelayMillis = 20)
            val events = EventRecorder(client)
            client.connect()
            poll("the failure is reported") { events.failures.size >= 1 }
            assertTrue(events.failures.first() is SocketTimeoutException)
            poll("the client tries again") { server.acceptedCount.get() >= 2 }
            client.disconnect()
        }
    }

    @Test fun silenceAfterTcpConnectFails() = silentHost(TestWebSocketServer(answersUpgrade = false))

    @Test fun silenceAfterUpgradeFails() = silentHost(TestWebSocketServer(greets = false))

    @Test fun unansweredCallTimesOutAndReconnects() = runBlocking {
        TestWebSocketServer().use { server ->
            val client = makeClient(server, quick(callMillis = 200), reconnectDelayMillis = 20)
            client.connect()
            val error = failure<PatternSpaceClientError> { client.device.status() }
            assertEquals(PatternSpaceClientError.TimedOut("device.status"), error)
            assertEquals(0, client.session.pendingCount)
            poll("the client is connected again") { server.connectionCount == 2 }
            assertEquals(emptyList<String>(), server.methods(1))
            client.disconnect()
        }
    }

    @Test fun answeredCallKeepsTheConnection() = runBlocking {
        TestWebSocketServer().use { server ->
            server.responder = { """"result":true""" }
            val client = makeClient(server, quick(callMillis = 500))
            client.connect()
            client.pattern.clear()
            delay(800)
            client.pattern.clear()
            assertEquals(1, server.connectionCount)
            client.disconnect()
        }
    }

    @Test fun answerWithoutResultOrErrorFailsTheCall() = runBlocking {
        for (members in listOf(""""other":1""", """"error":{"message":"no code"}""", """"error":"text"""")) {
            withHost({ members }) { server, client ->
                assertEquals(
                    PatternSpaceClientError.InvalidResponse("the answer has neither a result nor an error"),
                    failure<PatternSpaceClientError> { client.pattern.clear() },
                )
                assertEquals(1, server.connectionCount)
            }
        }
    }

    @Test fun cancelledCallIsForgottenAndTheConnectionStays() = runBlocking {
        TestWebSocketServer().use { server ->
            val client = makeClient(server)
            client.connect()
            val call = launch { client.device.status() }
            poll("the call is sent") { server.requestIDs(0).size == 1 }
            assertEquals(1, client.session.pendingCount)
            call.cancelAndJoin()
            assertEquals(0, client.session.pendingCount)
            server.reply(0)
            server.responder = { """"result":true""" }
            assertEquals(true, client.session.call("next").boolValue)
            assertEquals(1, server.connectionCount)
            client.disconnect()
        }
    }

    @Test fun invalidServerDataClosesTheConnection() = runBlocking {
        val tooLong = ByteArray(SignalSnapshotResponse.MAXIMUM_PAYLOAD_BYTES + 1) { 'a'.code.toByte() }
        val half = tooLong.copyOf(tooLong.size / 2 + 1)
        val attacks = listOf(
            listOf(WebSocketFrame.text(tooLong)),
            listOf(
                WebSocketFrame(WebSocketFrame.Opcode.TEXT, half, fin = false),
                WebSocketFrame(WebSocketFrame.Opcode.CONTINUATION, half, fin = true),
            ),
            listOf(WebSocketFrame.text(byteArrayOf(0xC3.toByte()))),
            listOf(WebSocketFrame(WebSocketFrame.Opcode.BINARY, byteArrayOf(1))),
        )
        for (attack in attacks) TestWebSocketServer().use { server ->
            val client = makeClient(server)
            val events = EventRecorder(client)
            client.connect()
            poll("the connection is ready") { events.markers.size == 1 }
            try {
                attack.forEach { server.send(it, 0) }
            } catch (_: IOException) {
                // The client may close before everything is written.
            }
            poll("the failure is reported") { events.failures.size == 1 }
            client.disconnect()
        }
    }

    @Test fun messagesThatMeanNothingAreIgnored() = runBlocking {
        TestWebSocketServer().use { server ->
            val client = makeClient(server)
            client.connect()
            poll("the client is connected") { server.connectionCount == 1 }
            for (text in listOf(
                "", "x", "[]", "null", "{}", """{"id":7,"result":1}""", """{"id":"unknown","result":1}""",
                """{"method":"display.changed","params":{"displays":3}}""", """{"method":"connectionReady"}""", """{"method":"new"}""",
            )) server.send(text, 0)
            server.responder = { """"result":true""" }
            assertEquals(true, client.session.call("next").boolValue)
            assertEquals(1, server.connectionCount)
            client.disconnect()
        }
    }

    @Test fun hostErrorKeepsItsReason() = runBlocking {
        withHost({ """"error":{"code":-32603,"message":"Busy","data":{"reason":"outputSwitching"}}""" }) { server, client ->
            val error = failure<PSDispatchError> { client.pattern.clear() }
            assertEquals(PSErrorCode.INTERNAL_ERROR, error.code)
            assertEquals("Busy", error.message)
            assertEquals("outputSwitching", error.reason)
            // A result of another type.
            server.responder = { """"result":{"sourceActive":"yes"}""" }
            failure<PatternSpaceClientError.InvalidResponse> { client.device.status() }
        }
    }

    @Test fun slashesAreNotEscaped() = runBlocking<Unit> {
        lateinit var sent: String
        withHost({ request -> request["params"]["patternId"]?.stringValue?.let { sent = it }; """"result":{}""" }) { _, client ->
            client.pattern.display("a/b")
        }
        assertEquals("a/b", sent)
        val text = JSONValue.stringify(jsonObjectOf("data" to "//8/".jsonString()))
        assertEquals("""{"data":"//8/"}""", text)
    }

    @Test fun theTokenIsSentOnlyInTheUpgrade() {
        val invalid = assertThrows(IllegalArgumentException::class.java) {
            PatternSpaceClient(PatternSpaceService("test", "127.0.0.1", 1), "a\r\nX-Injected: 1")
        }
        assertEquals("token has control characters", invalid.message)
        runBlocking { sendsTheToken() }
    }

    private suspend fun sendsTheToken() =
        TestWebSocketServer().use { server ->
            val client = PatternSpaceClient(server.service, "secret", WebSocketTransport(), 200)
            client.connect()
            poll("the client is connected") { server.connectionCount == 1 }
            assertEquals("Bearer secret", server.upgradeHeaders["authorization"])
            assertEquals("127.0.0.1:${server.port}", server.upgradeHeaders["host"])
            client.disconnect()
        }

    @Test fun aHostThatDoesNotSpeakWebSocketIsAFailure() = runBlocking {
        val answers = mapOf(
            "HTTP/1.1 401 Unauthorized\r\n\r\n" to PatternSpaceClientError.ConnectionRefused(401).message,
            "SSH-2.0-Test\r\n\r\n" to "The host does not speak HTTP",
            "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nSec-WebSocket-Accept: wrong\r\n\r\n" to "The host does not speak WebSocket",
        )
        for ((answer, message) in answers) ServerSocket(0).use { listener ->
            val client = PatternSpaceClient(PatternSpaceService("test", "127.0.0.1", listener.localPort), null, WebSocketTransport(), 60_000)
            val events = EventRecorder(client)
            client.connect()
            listener.accept().use { socket ->
                val input = socket.getInputStream()
                while (input.read() != '\n'.code || input.available() > 0) Unit
                socket.getOutputStream().write(answer.encodeToByteArray())
                poll("the failure is reported") { events.failures.size == 1 }
            }
            assertEquals(message, events.failures.single().message)
            client.disconnect()
        }
    }
}
