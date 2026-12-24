package com.patternspace.sdk.server.websocket

import com.patternspace.sdk.core.models.PatternSpaceHealth
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSocketUpgradeHandlerTest {
    private val key = "dGhlIHNhbXBsZSBub25jZQ=="
    private val withoutToken = "GET /patternspace HTTP/1.1\r\nHost: localhost:7878\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
        "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n"
    private val withToken = withoutToken.replace("\r\n\r\n", "\r\nAuthorization: Bearer test-token\r\n\r\n")

    private fun handler(token: String?) = WebSocketUpgradeHandler(token, PatternSpaceHealth("Android", token != null))
    private val open = handler(null)
    private val secured = handler("test-token")

    private fun WebSocketUpgradeHandler.accept(request: String): String =
        (handle(request.encodeToByteArray()) as UpgradeResult.Accept).response.decodeToString()

    private fun WebSocketUpgradeHandler.assertRejects(status: Int, request: String) {
        val response = (handle(request.encodeToByteArray()) as UpgradeResult.Reject).response.decodeToString()
        assertTrue(response, response.startsWith("HTTP/1.1 $status"))
    }

    private fun WebSocketUpgradeHandler.health(request: String) = healthResponse(request.encodeToByteArray())

    @Test fun healthOnlyAcceptsExactReadWithoutUpgrade() {
        val request = "GET /patternspace/health HTTP/1.1\r\nHost: localhost\r\n\r\n"
        assertNotNull(open.health(request))
        assertFalse(open.health.authRequired)
        for (other in listOf(
            request.replace("GET", "POST"), request.replace("health", "health?other=1"),
            request.replace("HTTP/1.1", "HTTP/1.0"), request.replace("Host: localhost", "UPGRADE: websocket"),
            request.replace("Host: localhost", "Connection: Upgrade"),
        )) {
            assertNull(other, open.health(other))
        }
    }

    @Test fun upgradesOnHealthPathStillRequireAuthentication() {
        val request = withoutToken.replace("/patternspace", "/patternspace/health")
        assertNull(secured.health(request))
        secured.assertRejects(401, request)
    }

    @Test fun acceptsValidRequest() {
        val response = secured.accept(withToken)
        assertTrue(response.startsWith("HTTP/1.1 101"))
        assertTrue(response.contains("Sec-WebSocket-Accept:"))
    }

    @Test fun acceptKeyIsCorrectForWellKnownInput() = assertTrue(open.accept(withoutToken).contains("s3pPLMBiTxaQ9kYGzzhZRbK+xOo="))
    @Test fun rejectsMissingTokenWhenAuthRequired() = secured.assertRejects(401, withoutToken)
    @Test fun rejectsBadToken() = secured.assertRejects(401, withToken.replace("test-token", "wrong-token"))
    @Test fun acceptsInInsecureMode() { open.accept(withoutToken) }
    @Test fun rejectsPostMethod() = open.assertRejects(400, withoutToken.replace("GET ", "POST "))
    @Test fun acceptsRootPath() { open.accept(withoutToken.replace("GET /patternspace ", "GET / ")) }
    @Test fun acceptsArbitraryPath() { open.accept(withoutToken.replace("/patternspace", "/other")) }

    @Test fun rejectsMalformedRequestLine() =
        open.assertRejects(400, withoutToken.replace("GET /patternspace HTTP/1.1", "GET /patternspace"))

    @Test fun rejectsMissingConnectionUpgrade() = open.assertRejects(400, withoutToken.replace("Connection: Upgrade\r\n", ""))
    @Test fun rejectsWrongWebSocketVersion() = open.assertRejects(400, withoutToken.replace("Version: 13", "Version: 8"))
    @Test fun rejectsInvalidBase64Key() = open.assertRejects(400, withoutToken.replace(key, "not-valid-base64!!!"))
    @Test fun rejectsKeyWithWrongDecodedLength() = open.assertRejects(400, withoutToken.replace(key, "dGVzdA=="))

    // Kotlin only

    @Test fun rejectsKeyWithoutPadding() = open.assertRejects(400, withoutToken.replace(key, key.trimEnd('=')))
    @Test fun tokenInTheUrlIsRefused() =
        secured.assertRejects(401, withoutToken.replace("/patternspace ", "/patternspace?token=test-token "))
}
