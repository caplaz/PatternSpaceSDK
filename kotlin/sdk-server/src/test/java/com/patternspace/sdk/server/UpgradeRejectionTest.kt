package com.patternspace.sdk.server

import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.models.PatternSpaceHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The answer must arrive in full before the connection closes, or the user never learns why. */
class UpgradeRejectionTest {
    private val live = LiveServer().start()

    /** Everything the server writes before it closes. */
    private fun exchange(request: String): String = RawClient(live.port).use {
        it.send(request)
        it.socket.getInputStream().readBytes().decodeToString()
    }

    @Test fun missingOrWrongTokenGets401() = live.use {
        for (token in listOf(null, "0000")) {
            assertEquals("HTTP/1.1 401 Unauthorized\r\n\r\n", exchange(RawClient.upgradeRequest(token)))
        }
        assertTrue(live.clientEvents.isEmpty())
    }

    @Test fun malformedUpgradeGets400() = live.use {
        assertEquals("HTTP/1.1 400 Bad Request\r\n\r\n", exchange("GET / HTTP/1.1\r\nHost: x\r\n\r\n"))
    }

    // Kotlin only

    @Test fun rejectionSurvivesInputThatIsNeverRead() = live.use {
        // Closing with unread input would reset the connection and could discard the answer.
        val request = RawClient.upgradeRequest("0000") + "x".repeat(200_000)
        assertEquals("HTTP/1.1 401 Unauthorized\r\n\r\n", exchange(request))
    }

    @Test fun healthAnswersWithoutDisturbingTheClient() = live.use {
        live.client().use { client ->
            val (header, body) = exchange("GET /patternspace/health HTTP/1.1\r\nHost: x\r\n\r\n").split("\r\n\r\n")
            assertTrue(header, header.startsWith("HTTP/1.1 200 OK\r\n"))
            for (line in listOf("Content-Type: application/json", "Content-Length: ${body.length}", "Connection: close", "Cache-Control: no-store")) {
                assertTrue(line, line in header.split("\r\n"))
            }
            assertEquals(
                PatternSpaceHealth("Android", authRequired = true),
                JSONValue.parse(body).decodeAs<PatternSpaceHealth>(),
            )
            client.request(1, "device.info")
            assertNotNull(client.nextMessage()["result"])
        }
        assertEquals(1, live.clientEvents.count { it.first == "connected" })
    }
}
