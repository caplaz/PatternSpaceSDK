package com.patternspace.sdk.server.websocket

import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.models.PatternSpaceHealth
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import java.util.Base64

/** The HTTP response to an upgrade request. */
internal sealed class UpgradeResult {
    class Accept(val response: ByteArray) : UpgradeResult()
    class Reject(val response: ByteArray) : UpgradeResult()
}

internal class WebSocketUpgradeHandler(private val token: String?, val health: PatternSpaceHealth) {
    /** Answers a plain read of the health path. Null for any other request, including upgrades on that path. */
    fun healthResponse(request: ByteArray): ByteArray? {
        val lines = lines(request) ?: return null
        val headers = parseHeaders(lines)
        if (lines.first() != "GET ${PatternSpaceHealth.PATH} HTTP/1.1" ||
            "upgrade" in headers || headers["connection"].containsUpgrade()
        ) {
            return null
        }
        val body = JSONValue.stringify(JSONValue.encode(health)).encodeToByteArray()
        return httpResponse(
            "200 OK",
            "Content-Type" to "application/json",
            "Content-Length" to body.size.toString(),
            "Connection" to "close",
            "Cache-Control" to "no-store",
        ) + body
    }

    /**
     * Any path is accepted, because some clients cannot send one. The bearer token decides who
     * may connect, and the path does not.
     */
    fun handle(request: ByteArray): UpgradeResult {
        val lines = lines(request) ?: return reject(BAD_REQUEST)
        val requestLine = lines.first().split(" ", limit = 3)
        if (requestLine.size != 3 || requestLine[0] != "GET" || requestLine[2] != "HTTP/1.1") return reject(BAD_REQUEST)

        val headers = parseHeaders(lines)
        val key = headers["sec-websocket-key"]
        if (headers["upgrade"]?.lowercase() != "websocket" ||
            !headers["connection"].containsUpgrade() ||
            headers["sec-websocket-version"] != "13" ||
            key == null || !isValidKey(key)
        ) {
            return reject(BAD_REQUEST)
        }
        if (token != null && !isAuthorized(headers["authorization"], token)) return reject("401 Unauthorized")
        return UpgradeResult.Accept(
            httpResponse(
                "101 Switching Protocols",
                "Upgrade" to "websocket",
                "Connection" to "Upgrade",
                "Sec-WebSocket-Accept" to acceptKey(key),
            ),
        )
    }

    /** Null when the request is not UTF-8. */
    private fun lines(request: ByteArray): List<String>? = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(request)).toString().split("\r\n")
    } catch (_: CharacterCodingException) {
        null
    }

    private fun parseHeaders(lines: List<String>): Map<String, String> = lines.drop(1).mapNotNull { line ->
        val colon = line.indexOf(':')
        if (colon < 0) null else line.take(colon).lowercase().trim(' ', '\t') to line.drop(colon + 1).trim(' ', '\t')
    }.toMap()

    private fun String?.containsUpgrade() = this?.lowercase()?.contains("upgrade") == true

    /** 16 bytes in Base64 with padding. The decoder alone would accept them without it. */
    private fun isValidKey(key: String): Boolean = key.length == 24 && try {
        Base64.getDecoder().decode(key).size == 16
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun isAuthorized(header: String?, token: String): Boolean =
        header != null && MessageDigest.isEqual("Bearer $token".encodeToByteArray(), header.encodeToByteArray())

    private fun acceptKey(key: String): String = Base64.getEncoder().encodeToString(
        MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encodeToByteArray()),
    )

    private fun reject(status: String) = UpgradeResult.Reject(httpResponse(status))

    private fun httpResponse(status: String, vararg headers: Pair<String, String>): ByteArray =
        headers.joinToString("", prefix = "HTTP/1.1 $status\r\n", postfix = "\r\n") { (name, value) -> "$name: $value\r\n" }
            .encodeToByteArray()

    private companion object {
        const val BAD_REQUEST = "400 Bad Request"
    }
}
