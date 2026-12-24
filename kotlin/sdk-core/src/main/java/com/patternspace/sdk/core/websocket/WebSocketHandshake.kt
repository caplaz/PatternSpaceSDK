package com.patternspace.sdk.core.websocket

import com.patternspace.sdk.core.InternalPatternSpaceApi
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64

/** The parts of the HTTP upgrade that both sides need. */
@InternalPatternSpaceApi
public object WebSocketHandshake {
    /** Includes the empty line at the end. */
    public const val MAX_HEADER_BYTES: Int = 16_384
    private const val TERMINATOR = "\r\n\r\n"

    /**
     * Reads up to the empty line and nothing after it. Null when the peer closed the connection or
     * the header is too long.
     *
     * @param input must be buffered, because this reads single bytes
     */
    public fun readHeader(input: InputStream): ByteArray? {
        val header = ByteArrayOutputStream()
        var matched = 0
        while (header.size() < MAX_HEADER_BYTES) {
            val next = input.read()
            if (next < 0) return null
            header.write(next)
            matched = when (next) {
                TERMINATOR[matched].code -> matched + 1
                TERMINATOR[0].code -> 1
                else -> 0
            }
            if (matched == TERMINATOR.length) return header.toByteArray()
        }
        return null
    }

    /** Header fields by lowercase name. [lines] starts with the request or status line. */
    public fun parseHeaders(lines: List<String>): Map<String, String> = lines.drop(1).mapNotNull { line ->
        val colon = line.indexOf(':')
        if (colon < 0) null else line.take(colon).lowercase().trim(' ', '\t') to line.drop(colon + 1).trim(' ', '\t')
    }.toMap()

    /** The `Sec-WebSocket-Accept` that proves the peer understood [key]. */
    public fun acceptKey(key: String): String = Base64.getEncoder().encodeToString(
        MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encodeToByteArray()),
    )
}
