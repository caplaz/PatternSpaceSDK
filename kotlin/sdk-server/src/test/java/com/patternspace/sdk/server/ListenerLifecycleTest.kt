package com.patternspace.sdk.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.BindException
import java.net.ServerSocket
import java.net.Socket

class ListenerLifecycleTest {
    private fun connects(port: Int) = try {
        Socket("127.0.0.1", port).close()
        true
    } catch (_: IOException) {
        false
    }

    /** Stopping a server and starting another on the same port must not leave the port unbound. */
    @Test fun restartOnSamePortBecomesReady() {
        val port = freePort()
        val first = LiveServer().start(port)
        first.client() // leaves a connection behind that still occupies the port
        first.close()
        LiveServer().start(port).use { assertTrue(connects(port)) }
    }

    @Test fun portHeldElsewhereReportsFailure() = ServerSocket(0).use { blocker ->
        LiveServer().use { live ->
            live.server.bindRetryPolicy = BindRetryPolicy(maxRetries = 2, delayMillis = 10)
            live.server.start(blocker.localPort)
            val event = live.nextListenerEvent() as PatternSpaceServerListenerEvent.Failed
            assertTrue(event.error is BindException)
            assertEquals(0, live.port)
        }
    }

    @Test fun stopDuringBindRetryReportsNothing() {
        val blocker = ServerSocket(0)
        LiveServer().use { live ->
            live.server.bindRetryPolicy = BindRetryPolicy(maxRetries = 50, delayMillis = 20)
            live.server.start(blocker.localPort)
            Thread.sleep(100)
            live.server.stop()
            blocker.close()
            Thread.sleep(200)
            assertTrue(live.listenerEvents.isEmpty())
            assertFalse(connects(blocker.localPort))
        }
    }

    // Kotlin only

    @Test fun busyPortIsRetriedUntilFree() {
        val blocker = ServerSocket(0)
        LiveServer().use { live ->
            live.server.start(blocker.localPort)
            Thread.sleep(150)
            assertTrue(live.listenerEvents.isEmpty())
            blocker.close()
            assertEquals(PatternSpaceServerListenerEvent.Ready(blocker.localPort), live.nextListenerEvent())
        }
    }

    @Test fun stopFromTheReadyCallbackLeavesNothingBound() = LiveServer().use { live ->
        val port = freePort()
        live.server.onListenerEvent = { event ->
            live.server.stop()
            live.listenerEvents += event
        }
        live.server.start(port)
        live.nextListenerEvent()
        assertEquals(0, live.port)
        assertFalse(connects(port))
    }
}
