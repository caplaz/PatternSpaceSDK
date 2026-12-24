package com.patternspace.sdk.client.transport

import com.patternspace.sdk.client.EventRecorder
import com.patternspace.sdk.client.PatternSpaceClient
import com.patternspace.sdk.client.PatternSpaceClientError
import com.patternspace.sdk.client.ReceiveGate
import com.patternspace.sdk.client.TestWebSocketServer
import com.patternspace.sdk.client.failure
import com.patternspace.sdk.client.makeClient
import com.patternspace.sdk.client.patternChanged
import com.patternspace.sdk.client.poll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What a replaced socket still delivers must never reach the client, report a disconnect or fail the
 * calls of the new socket. Swift runs these with two system transports. Kotlin has one.
 */
class WebSocketTransportEpochTest {
    private class TransportRecorder(transport: WebSocketTransport) {
        val messages = CopyOnWriteArrayList<String>()
        val greetings = CopyOnWriteArrayList<String>()
        val disconnects = CopyOnWriteArrayList<WebSocketTransport.Disconnect>()

        init {
            transport.onMessage = { bytes ->
                val text = bytes.decodeToString()
                if (text.startsWith("{")) greetings += text else messages += text
            }
            transport.onDisconnect = { disconnects += it }
        }
    }

    private fun withServer(body: suspend CoroutineScope.(TestWebSocketServer) -> Unit) = runBlocking {
        supervisorScope { TestWebSocketServer().use { body(it) } }
    }

    private suspend fun settle(transport: WebSocketTransport) {
        transport.flush()
        delay(150)
        transport.flush()
    }

    private fun CoroutineScope.clear(client: PatternSpaceClient): Deferred<Unit> = async { client.pattern.clear() }

    private suspend fun Deferred<Unit>.expectSuccess() = withTimeout(10_000) { await() }

    // Transport

    private fun heldOldDelivery(cause: (TestWebSocketServer) -> Unit) = withServer { server ->
        val gate = ReceiveGate()
        val transport = WebSocketTransport(receiveHook = gate.hook)
        val recorder = TransportRecorder(transport)
        transport.connect(server.service, null)
        poll("the first socket is greeted") { recorder.greetings.size == 1 }
        gate.holding = true
        cause(server)
        poll("the delivery is held") { gate.heldCount == 1 }
        gate.holding = false

        transport.connect(server.service, null)
        poll("the second socket is greeted") { recorder.greetings.size == 2 }
        server.send("b-1", 1)
        poll("b-1 arrives") { recorder.messages == listOf("b-1") }
        assertEquals(listOf(WebSocketTransport.EndReason.Replaced), recorder.disconnects.map { it.reason })

        gate.releaseAll()
        settle(transport)
        server.send("b-2", 1)
        poll("b-2 arrives") { recorder.messages.size >= 2 }
        assertEquals(listOf("b-1", "b-2"), recorder.messages)
        assertEquals(1, recorder.disconnects.size)
        transport.disconnect()
        transport.flush()
        assertEquals(2, recorder.disconnects.size)
    }

    @Test fun heldOldMessageIsDroppedAfterReplacement() = heldOldDelivery { it.send("a-late", 0) }

    @Test fun heldOldErrorIsDroppedAfterReplacement() = heldOldDelivery { it.closeClient(0) }

    @Test fun messagesArriveInOrderWithoutReconnect() = withServer { server ->
        val transport = WebSocketTransport()
        val recorder = TransportRecorder(transport)
        transport.connect(server.service, null)
        poll("the socket is greeted") { recorder.greetings.size == 1 }
        val expected = List(100) { "m$it" }
        expected.forEach { server.send(it, 0) }
        poll("all arrive") { recorder.messages.size == expected.size }
        assertEquals(expected, recorder.messages)
        assertEquals(0, recorder.disconnects.size)
        transport.disconnect()
    }

    // Client

    @Test fun lateOldEventNeverFollowsNewConnection() = lateDelivery { it.send(patternChanged("a-late"), 0) }

    @Test fun lateOldDisconnectCannotFailNewRPCOrReconnect() = lateDelivery { it.closeClient(0) }

    private fun lateDelivery(cause: (TestWebSocketServer) -> Unit) = withServer { server ->
        val gate = ReceiveGate()
        val transport = WebSocketTransport(receiveHook = gate.hook)
        val client = makeClient(server, transport)
        val events = EventRecorder(client)
        client.connect()
        poll("the first connection is ready") { events.markers == listOf("ready-0") }
        gate.holding = true
        cause(server)
        poll("the delivery is held") { gate.heldCount == 1 }
        gate.holding = false

        client.connect()
        poll("the second connection is ready") { events.markers == listOf("ready-0", "ready-1") }
        val call = clear(client)
        poll("the call is sent") { server.requestIDs(1).size == 1 }
        gate.releaseAll()
        settle(transport)
        delay(400) // Longer than the reconnect delay.
        server.reply(1)
        call.expectSuccess()
        assertEquals(listOf("ready-0", "ready-1"), events.markers)
        assertEquals(0, events.failures.size)
        assertEquals(2, server.connectionCount)
        client.disconnect()
    }

    @Test fun replacementFailsOnlyOldGenerationRPCs() = withServer { server ->
        val client = makeClient(server)
        val events = EventRecorder(client)
        client.connect()
        poll("the first connection is ready") { events.markers == listOf("ready-0") }
        val old = clear(client)
        poll("the old call is sent") { server.requestIDs(0).size == 1 }
        client.connect()
        poll("the second connection is ready") { events.markers == listOf("ready-0", "ready-1") }
        assertEquals(PatternSpaceClientError.Disconnected, failure<Exception> { old.await() })
        val new = clear(client)
        poll("the new call is sent") { server.requestIDs(1).size == 1 }
        server.reply(1)
        new.expectSuccess()
        assertEquals(0, events.failures.size)
        client.disconnect()
    }

    @Test fun scheduledReconnectCannotReplaceManualConnection() = withServer { server ->
        val client = makeClient(server, reconnectDelayMillis = 300)
        val events = EventRecorder(client)
        client.connect()
        poll("the first connection is ready") { events.markers == listOf("ready-0") }
        server.closeClient(0)
        poll("the failure is reported") { events.failures.size == 1 }
        client.connect()
        poll("the second connection is ready") { events.markers == listOf("ready-0", "ready-1") }
        val call = clear(client)
        poll("the call is sent") { server.requestIDs(1).size == 1 }
        delay(600)
        server.reply(1)
        call.expectSuccess()
        assertEquals(2, server.connectionCount)
        assertEquals(1, events.failures.size)
        client.disconnect()
    }

    @Test fun repeatedFailuresReconnectAutomatically() = withServer { server ->
        val client = makeClient(server, reconnectDelayMillis = 50)
        val events = EventRecorder(client)
        client.connect()
        for (index in 0 until 3) {
            poll("connection $index is ready") { events.markers.size == index + 1 }
            server.closeClient(index)
        }
        poll("the last connection is ready") { events.markers == List(4) { "ready-$it" } }
        val call = clear(client)
        poll("the call is sent") { server.requestIDs(3).size == 1 }
        server.reply(3)
        call.expectSuccess()
        assertEquals(3, events.failures.size)
        client.disconnect()
    }

    @Test fun shutdownFailsPendingAndCancelsScheduledReconnect() = withServer { server ->
        val client = makeClient(server)
        val events = EventRecorder(client)
        client.connect()
        poll("the connection is ready") { events.markers == listOf("ready-0") }
        server.closeClient(0)
        poll("the failure is reported") { events.failures.size == 1 }
        client.disconnect()
        delay(500)
        assertEquals(1, server.connectionCount)

        val second = makeClient(server)
        val secondEvents = EventRecorder(second)
        second.connect()
        poll("the second client is ready") { secondEvents.markers == listOf("ready-1") }
        val call = clear(second)
        poll("the call is sent") { server.requestIDs(1).size == 1 }
        second.disconnect()
        assertEquals(PatternSpaceClientError.Disconnected, failure<Exception> { call.await() })
    }

    // Swift also checks that the client itself is freed. Here the garbage collector does that.
    @Test fun pendingCallFailsWhenClientIsReleasedAfterDisconnect() = withServer { server ->
        var client: PatternSpaceClient? = makeClient(server)
        val pattern = client!!.pattern
        client.connect()
        val call = async { pattern.clear() }
        poll("the call is sent") { server.requestIDs(0).size == 1 }
        client.disconnect()
        client = null
        System.gc()
        assertEquals(PatternSpaceClientError.Disconnected, failure<Exception> { call.await() })
    }

    @Test fun eventsPreserveServerOrder() = withServer { server ->
        val client = makeClient(server)
        val events = EventRecorder(client)
        client.connect()
        poll("the connection is ready") { events.markers == listOf("ready-0") }
        val expected = List(50) { "e$it" }
        expected.forEach { server.send(patternChanged(it), 0) }
        poll("all arrive") { events.markers.size == expected.size + 1 }
        assertEquals(listOf("ready-0") + expected, events.markers)
        client.disconnect()
    }
}
