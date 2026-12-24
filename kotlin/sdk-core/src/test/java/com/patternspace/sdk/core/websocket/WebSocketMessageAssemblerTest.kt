@file:OptIn(InternalPatternSpaceApi::class)

package com.patternspace.sdk.core.websocket

import com.patternspace.sdk.core.InternalPatternSpaceApi
import com.patternspace.sdk.core.websocket.WebSocketFrame.Opcode
import com.patternspace.sdk.core.websocket.WebSocketMessageAssembler.Action
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WebSocketMessageAssemblerTest {
    private val stream = WebSocketMessageAssembler()
    private val empty = ByteArray(0)

    private fun WebSocketMessageAssembler.take(opcode: Opcode, payload: ByteArray, fin: Boolean = true) =
        consume(WebSocketFrame(opcode, payload, fin))

    private fun assertText(expected: ByteArray, action: Action) = assertArrayEquals(expected, (action as Action.Text).bytes)

    @Test fun splitUTF8AndControlFrames() {
        val emoji = "🌈".encodeToByteArray()
        assertEquals(Action.Wait, stream.take(Opcode.TEXT, emoji.copyOf(1), fin = false))
        assertArrayEquals(byteArrayOf(42), (stream.take(Opcode.PING, byteArrayOf(42)) as Action.Pong).bytes)
        assertEquals(Action.Wait, stream.take(Opcode.CONTINUATION, empty, fin = false))
        assertEquals(Action.Wait, stream.take(Opcode.PONG, empty))
        assertText(emoji, stream.take(Opcode.CONTINUATION, emoji.copyOfRange(1, emoji.size)))
        assertText(empty, stream.take(Opcode.TEXT, empty))
    }

    @Test fun boundedPerConnection() {
        val half = ByteArray(32_768) { 97 }
        val other = WebSocketMessageAssembler()
        assertEquals(Action.Wait, stream.take(Opcode.TEXT, half, fin = false))
        assertEquals(Action.Wait, other.take(Opcode.TEXT, empty, fin = false))
        assertText(half + half, stream.take(Opcode.CONTINUATION, half))
        assertEquals(Action.Wait, other.take(Opcode.CONTINUATION, half, fin = false))
        assertEquals(Action.Wait, other.take(Opcode.CONTINUATION, half, fin = false))
        assertEquals(Action.Close(1009), other.take(Opcode.CONTINUATION, byteArrayOf(97)))
    }

    @Test fun standaloneBinaryIsUnsupported() = assertEquals(Action.Close(1003), stream.take(Opcode.BINARY, byteArrayOf(42)))

    @Test fun invalidSequenceAndClose() {
        assertEquals(Action.Close(1002), stream.take(Opcode.CONTINUATION, empty))
        for ((opcode, code) in listOf(Opcode.TEXT to 1002, Opcode.BINARY to 1002, Opcode.CLOSE to 1000)) {
            val pending = WebSocketMessageAssembler()
            assertEquals(Action.Wait, pending.take(Opcode.TEXT, empty, fin = false))
            assertEquals(Action.Close(code), pending.take(opcode, empty))
        }
        val invalid = WebSocketMessageAssembler()
        assertEquals(Action.Wait, invalid.take(Opcode.TEXT, byteArrayOf(0xc3.toByte()), fin = false))
        assertEquals(Action.Close(1007), invalid.take(Opcode.CONTINUATION, byteArrayOf(0x20)))
    }

    @Test fun malformedHeadersAreRejectedBeforePayload() {
        val invalid = listOf(
            listOf(0xc1, 0x80), listOf(0x09, 0x80), listOf(0x0a, 0x80), listOf(0x08, 0x80),
            listOf(0x89, 0xfe), listOf(0x88, 0x81), listOf(0x80, 0x00), listOf(0x81, 0xfe, 0, 125),
            listOf(0x80, 0xff, 0x80, 0, 0, 0, 0, 0, 0, 0), listOf(0x80, 0xff, 0, 0, 0, 0, 0, 0, 0xff, 0xff),
        )
        for (header in invalid) {
            val bytes = header.map { it.toByte() }.toByteArray()
            assertEquals("$header", FrameDecodeResult.ProtocolError, WebSocketFrameCodec.decode(bytes))
        }
    }
}
