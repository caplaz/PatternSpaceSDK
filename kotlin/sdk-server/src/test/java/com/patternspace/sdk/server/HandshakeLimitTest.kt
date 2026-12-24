package com.patternspace.sdk.server

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Limits on connections that have not finished the WebSocket handshake. */
class HandshakeLimitTest {
    private val timer = ManualTimer()
    private val live = LiveServer(timer = timer).start()

    @After fun tearDown() = live.close()

    private fun open() = RawClient(live.port)
    private fun awaitPending(count: Int) = await("$count pending handshakes") { live.server.pendingHandshakes == count }

    /** A connection counts as pending just before its deadline is scheduled. */
    private fun awaitDeadlines(count: Int) = await("$count deadlines") { timer.scheduledCount == count }

    @Test fun idleSocketsDoNotBlockARealClient() {
        val idle = List(100) { open() }
        await("the limit is reached") { idle.count { it.isClosedByServer() } == 84 }
        assertEquals(16, live.server.pendingHandshakes)

        awaitDeadlines(16)
        timer.advance(5_000)
        awaitPending(0)
        live.client()
    }

    @Test fun slowHeaderIsClosedAfter5SecondsInTotal() {
        val client = open()
        awaitPending(1)
        awaitDeadlines(1)
        repeat(4) {
            client.send("G")
            timer.advance(1_000)
        }
        assertFalse(client.isClosedByServer())
        client.send("G")
        timer.advance(1_000)
        await("the slow connection closes") { client.isClosedByServer() }
        awaitPending(0)
    }

    @Test fun resetsDuringTheHandshakeFreeTheirPlace() {
        repeat(50) {
            val client = open()
            client.send("G")
            client.socket.setSoLinger(true, 0) // close with a TCP reset
            client.close()
        }
        awaitPending(0)
        live.client()
    }

    @Test fun stopClosesUnfinishedHandshakes() {
        val idle = List(3) { open() }
        awaitPending(3)
        live.server.stop()
        await("all connections close") { idle.all { it.isClosedByServer() } }
        awaitPending(0)
    }

    @Test fun finishedHandshakeIsNotClosedByTheDeadline() {
        val client = live.client()
        awaitPending(0)
        // The client can read the greeting before the server has cancelled that write's own deadline.
        awaitDeadlines(0)
        timer.advance(60_000)
        assertFalse(client.isClosedByServer())
    }
}
