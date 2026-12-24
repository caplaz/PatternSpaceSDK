@file:OptIn(InternalPatternSpaceApi::class)

package com.patternspace.sdk.server

import com.patternspace.sdk.core.InternalPatternSpaceApi
import com.patternspace.sdk.core.events.PatternSpaceEvent
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.websocket.WebSocketFrame.Opcode
import com.patternspace.sdk.server.RawClient.Companion.fragments
import com.patternspace.sdk.server.RawClient.Companion.masked
import com.patternspace.sdk.server.websocket.ClientConnection
import com.patternspace.sdk.server.websocket.SocketWriter
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/** What one connection guarantees, and how clients replace each other. */
class PatternSpaceServerLiveTest {
    /** Holds every color until it is released. The red component tells the requests apart. */
    private class HoldingDelegate : MockDelegate() {
        val admitted = CopyOnWriteArrayList<Int>()
        private val release = CompletableDeferred<Unit>()

        override suspend fun displayColor(color: PSColor, bitDepth: BitDepth, context: OutputRequestContext) {
            admitted += (color.r * 1000).toInt()
            release.await()
        }

        fun releaseAll() = release.complete(Unit)
        fun awaitAdmitted(count: Int) = await("$count requests are admitted") { admitted.size >= count }
    }

    private val holding = HoldingDelegate()
    private fun colorParams(number: Int) = """{"r":${number / 1000.0 + 0.0001},"g":0,"b":0,"bitDepth":10}"""
    private fun RawClient.color(number: Int) = request(number, "pattern.displayColor", colorParams(number))
    private val JSONValue.id get() = this["id"]?.intValue
    private val JSONValue.isRateLimited get() = errorCode == PSErrorCode.RATE_LIMIT_EXCEEDED.rawValue

    // Requests

    @Test fun blankIsAnsweredWhileAPatchIsWaiting() = serve(LiveServer(holding)) { live ->
        live.client().use { client ->
            client.color(1)
            holding.awaitAdmitted(1)
            client.request(2, "output.blank")
            val blank = client.nextMessage()
            assertEquals(2, blank.id)
            assertNotNull(blank["result"]["epoch"])
            holding.releaseAll()
            assertEquals(1, client.nextMessage().id)
        }
    }

    @Test fun requestsAreAdmittedInWireOrder() = serve(LiveServer(holding)) { live ->
        live.client().use { client ->
            client.send((1..60).map { masked(request("pattern.displayColor", colorParams(it), "$it")) }.reduce(ByteArray::plus))
            holding.awaitAdmitted(60)
            assertEquals((1..60).toList(), holding.admitted)
            holding.releaseAll()
        }
    }

    @Test fun pipelinedChunksArriveInOrder() = serve { live ->
        live.client().use { client ->
            fun chunk(index: Int) = """{"uploadId":"upload-1","index":$index,"data":"AAAAAAAAAAAAAAAA"}"""
            client.send((0 until 40).map { masked(request("calibration.uploadLUTChunk", chunk(it), "$it")) }.reduce(ByteArray::plus))
            repeat(40) { assertNotNull(client.nextMessage()["result"]) }
            assertEquals((0 until 40).toList(), live.delegate.lutChunkIndexes)
        }
    }

    @Test fun fragmentedRequestCountsOnceTowardTheRateLimit() {
        var now = 0L
        LiveServer(clockMillis = { now }, requestsPerSecond = 60).start().use { live ->
            live.client().use { client ->
                for (id in 1..61) fragments(request("pattern.list", id = "$id"), 20).forEach(client::send)
                val answers = List(61) { client.nextMessage() }
                assertEquals(listOf(61), answers.filter { it.isRateLimited }.map { it.id })
                now += 1_000
                client.request(62, "pattern.list")
                assertNotNull(client.nextMessage()["result"])
            }
        }
    }

    @Test fun slowHostIsBoundedAndBlankStillWorks() = serve(LiveServer(holding)) { live ->
        live.client().use { client ->
            for (id in 1..65) client.color(id)
            val refused = client.nextMessage()
            assertEquals(65, refused.id)
            assertTrue(refused.isRateLimited)
            assertEquals(ClientConnection.MAX_UNANSWERED, holding.admitted.size)

            for (method in listOf("output.blank", "output.resume", "pattern.clear")) {
                client.request(99, method)
                assertNotNull(client.nextMessage()["result"])
            }
            holding.releaseAll()
            assertEquals((1..64).toSet(), List(64) { client.nextMessage().id }.toSet())
            client.color(100)
            assertNotNull(client.nextMessage()["result"])
        }
    }

    @Test fun closeFrameRepliesNormalClosureBeforeSocketCloses() = serve { live ->
        live.client().use { client ->
            client.send(masked(byteArrayOf(0x03, 0xE9.toByte()), Opcode.CLOSE)) // 1001
            assertEquals(1000, client.closeCode())
        }
        await("the connection is forgotten") { live.server.openConnections.isEmpty() }
    }

    // Clients

    @Test fun replacementClientGetsOneOrderedHandover() = serve { live ->
        live.client().use { first ->
            live.client().use { second ->
                val (a, b) = live.clientEvents.filter { it.first == "connected" }.map { it.second }
                assertNotEquals(a, b)
                assertEquals(listOf("connected" to a, "EVICTED" to a, "connected" to b), live.clientEvents)
                await("the first client is closed") { first.isClosedByServer() }

                second.request(1, "pattern.clear")
                second.nextMessage()
                assertEquals(listOf(OutputRequestContext(b)), live.delegate.contexts("clear"))
                live.server.stop()
                assertEquals("SERVER_STOPPED" to b, live.clientEvents.last())
                await("no connection is left") { live.server.openConnections.isEmpty() }
                assertEquals(4, live.clientEvents.size)
            }
        }
    }

    @Test fun peerCloseReportsExactlyOnce() = serve { live ->
        live.client().close()
        await("the client is reported") { live.clientEvents.size == 2 }
        assertEquals("CLOSED", live.clientEvents.last().first)
        live.server.stop()
        assertEquals(2, live.clientEvents.size)
    }

    @Test fun evictedClientsBufferedRequestsAreDropped() = serve(LiveServer(holding)) { live ->
        live.client().use { old ->
            old.color(1)
            holding.awaitAdmitted(1)
            val record = live.server.onClientDisconnected
            live.server.onClientDisconnected = { id, reason ->
                old.color(2)
                Thread.sleep(100) // the server reads the request while the old socket is still open
                record?.invoke(id, reason)
            }
            live.client().use { new ->
                holding.releaseAll()
                new.color(3)
                assertEquals(3, new.nextMessage().id)
            }
            assertEquals(listOf(1, 3), holding.admitted)
            live.server.onClientDisconnected = null
        }
    }

    @Test fun stopFromAnEvictionCallbackKeepsTheReplacementOut() = serve { live ->
        live.client().use {
            live.server.onClientDisconnected = { _, _ -> live.server.stop() }
            RawClient(live.port).use { second ->
                second.send(RawClient.upgradeRequest(TOKEN))
                await("the second client is closed") { second.isClosedByServer(ignoringData = true) }
            }
            assertEquals(1, live.clientEvents.count { it.first == "connected" })
        }
    }

    @Test fun socketAcceptedAfterStopIsClosed() = serve { live ->
        live.server.stop()
        ServerSocket(0).use { listener ->
            Socket("127.0.0.1", listener.localPort).use { peer ->
                live.server.accept(listener.accept())
                assertEquals(-1, peer.getInputStream().read())
            }
        }
        assertTrue(live.server.openConnections.isEmpty())
    }

    // Sending

    @Test fun connectionReadyComesBeforeEveryEvent() {
        lateinit var live: LiveServer
        val event = PatternSpaceEvent.PatternChanged("a", "json")
        live = LiveServer(connectionReady = { authenticated ->
            live.server.broadcast(event)
            readyParams(authenticated)
        }).start()
        live.use {
            live.client().use { client -> // checks that connectionReady is the first message
                live.server.broadcast(PatternSpaceEvent.PatternChanged(null, "local"))
                assertEquals("a", client.nextMessage()["params"]["patternId"]?.stringValue)
                val second = client.nextMessage()
                assertEquals("local", second["params"]["source"]?.stringValue)
                assertFalse("patternId" in second["params"]!!.objectValue!!)
            }
        }
    }

    private val largeEvent = PatternSpaceEvent.PatternChanged("x".repeat(400_000), "json")

    @Test fun clientThatStopsReadingIsClosedAndFreed() = serve { live ->
        live.client().use {
            val connection = live.server.openConnections.single()
            // The system buffers some of it, so keep sending until the server gives up.
            await("the slow client is closed") {
                live.server.broadcast(largeEvent)
                assertTrue(connection.queuedBytes <= SocketWriter.MAX_WAITING_BYTES)
                live.server.openConnections.isEmpty()
            }
            assertEquals(0, connection.queuedBytes)
            assertEquals("CLOSED", live.clientEvents.last().first)
        }
    }

    @Test fun oneWriteThatTakesTooLongClosesTheClient() {
        val timer = ManualTimer()
        LiveServer(timer = timer).start().use { live ->
            live.client().use {
                val connection = live.server.openConnections.single()
                live.server.broadcast(PatternSpaceEvent.PatternChanged("x".repeat(6 * 1_048_576), "json"))
                Thread.sleep(200)
                assertTrue(connection.queuedBytes > 0)
                timer.advance(SocketWriter.WRITE_DEADLINE_MILLIS)
                await("the client is closed") { live.server.openConnections.isEmpty() }
            }
        }
    }
}
