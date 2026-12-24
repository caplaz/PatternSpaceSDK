package com.patternspace.sdk.server.websocket

import java.security.MessageDigest
import java.util.Base64

internal sealed class UpgradeResult {
    data class Accept(val data: ByteArray) : UpgradeResult()
    data class Reject(val data: ByteArray) : UpgradeResult()
}

internal class WebSocketUpgradeHandler(private val token: String?) {
    fun handle(requestData: ByteArray): UpgradeResult {
        val text = requestData.toString(Charsets.UTF_8)
        val lines = text.split("\r\n")
        val headers = parseHeaders(lines)
        val requestLine = lines.firstOrNull()
        val target = requestLine?.split(" ")?.getOrNull(1)
        if (requestLine?.startsWith("GET ") != true || requestLine.endsWith(" HTTP/1.1").not()) return reject("400 Bad Request")
        if (target?.substringBefore("?") != "/patternspace") return reject("400 Bad Request")
        val key = headers["sec-websocket-key"]
        if (headers["upgrade"]?.lowercase() != "websocket" ||
            headers["connection"]?.lowercase()?.contains("upgrade") != true ||
            headers["sec-websocket-version"] != "13" ||
            key == null
        ) {
            return reject("400 Bad Request")
        }
        val keyBytes = try {
            Base64.getDecoder().decode(key)
        } catch (_: IllegalArgumentException) {
            return reject("400 Bad Request")
        }
        if (keyBytes.size != 16) return reject("400 Bad Request")
        if (token != null && !constantTimeEquals(headers["authorization"], "Bearer $token")) {
            return reject("401 Unauthorized")
        }
        return UpgradeResult.Accept(
            httpResponse(
                "101 Switching Protocols",
                mapOf(
                    "Upgrade" to "websocket",
                    "Connection" to "Upgrade",
                    "Sec-WebSocket-Accept" to acceptKey(key),
                ),
            ),
        )
    }

    private fun parseHeaders(lines: List<String>): Map<String, String> =
        lines.drop(1).mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon < 0) null else line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim()
        }.toMap()

    private fun acceptKey(key: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encodeToByteArray())
        return Base64.getEncoder().encodeToString(digest)
    }

    private fun constantTimeEquals(lhs: String?, rhs: String): Boolean {
        if (lhs == null) return false
        val left = lhs.encodeToByteArray()
        val right = rhs.encodeToByteArray()
        var difference = left.size xor right.size
        for (i in 0 until maxOf(left.size, right.size)) {
            val l = if (i < left.size) left[i].toInt() else 0
            val r = if (i < right.size) right[i].toInt() else 0
            difference = difference or (l xor r)
        }
        return difference == 0
    }

    private fun reject(status: String) = UpgradeResult.Reject(httpResponse(status, emptyMap()))

    private fun httpResponse(status: String, headers: Map<String, String>): ByteArray {
        val builder = StringBuilder("HTTP/1.1 $status\r\n")
        for ((key, value) in headers) builder.append("$key: $value\r\n")
        builder.append("\r\n")
        return builder.toString().encodeToByteArray()
    }
}
