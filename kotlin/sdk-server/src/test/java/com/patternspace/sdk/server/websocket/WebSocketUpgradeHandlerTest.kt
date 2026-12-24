package com.patternspace.sdk.server.websocket

import org.junit.Assert.assertTrue
import org.junit.Test

private val validRequest = """
GET /patternspace HTTP/1.1
Host: localhost:7878
Upgrade: websocket
Connection: Upgrade
Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==
Sec-WebSocket-Version: 13
Authorization: Bearer test-token

""".trimIndent().replace("\n", "\r\n").encodeToByteArray()

private val unauthRequest = """
GET /patternspace HTTP/1.1
Host: localhost:7878
Upgrade: websocket
Connection: Upgrade
Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==
Sec-WebSocket-Version: 13

""".trimIndent().replace("\n", "\r\n").encodeToByteArray()

class WebSocketUpgradeHandlerTest {
    @Test fun acceptsValidRequest() {
        val result = WebSocketUpgradeHandler("test-token").handle(validRequest)
        assertTrue(result is UpgradeResult.Accept)
        assertTrue((result as UpgradeResult.Accept).data.decodeToString().startsWith("HTTP/1.1 101"))
    }

    @Test fun acceptKeyIsCorrectForWellKnownInput() {
        val result = WebSocketUpgradeHandler(null).handle(unauthRequest)
        assertTrue(result is UpgradeResult.Accept)
        assertTrue((result as UpgradeResult.Accept).data.decodeToString().contains("s3pPLMBiTxaQ9kYGzzhZRbK+xOo="))
    }

    @Test fun rejectsMissingTokenWhenAuthRequired() {
        val result = WebSocketUpgradeHandler("test-token").handle(unauthRequest)
        assertTrue(result is UpgradeResult.Reject)
        assertTrue((result as UpgradeResult.Reject).data.decodeToString().startsWith("HTTP/1.1 401"))
    }

    @Test fun tokenInTheUrlIsRefused() {
        val request = unauthRequest.decodeToString().replace("/patternspace", "/patternspace?token=test-token")
        val result = WebSocketUpgradeHandler("test-token").handle(request.encodeToByteArray())
        assertTrue((result as UpgradeResult.Reject).data.decodeToString().startsWith("HTTP/1.1 401"))
    }

    @Test fun rejectsWrongPath() {
        val result = WebSocketUpgradeHandler(null).handle(unauthRequest.decodeToString().replace("/patternspace", "/other").encodeToByteArray())
        assertTrue(result is UpgradeResult.Reject)
    }
}
