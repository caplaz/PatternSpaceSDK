package com.patternspace.sdk.server.websocket

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSocketFrameCodecTest {
    @Test fun encodesShortTextFrame() {
        val encoded = WebSocketFrameCodec.encode(WebSocketFrame(WebSocketFrame.Opcode.TEXT, "hi".encodeToByteArray()))
        assertEquals(0x81, encoded[0].toInt() and 0xff)
        assertEquals(0x02, encoded[1].toInt() and 0xff)
        assertArrayEquals("hi".encodeToByteArray(), encoded.copyOfRange(2, 4))
    }

    @Test fun decodesMaskedClientFrame() {
        val payload = "test".encodeToByteArray()
        val mask = byteArrayOf(0x37, 0xfa.toByte(), 0x21, 0x3d)
        val masked = payload.mapIndexed { i, b -> (b.toInt() xor mask[i % 4].toInt()).toByte() }.toByteArray()
        val raw = byteArrayOf(0x81.toByte(), 0x84.toByte()) + mask + masked

        val result = WebSocketFrameCodec.decode(raw)

        assertTrue(result is FrameDecodeResult.Frame)
        assertArrayEquals(payload, (result as FrameDecodeResult.Frame).frame.payload)
    }

    @Test fun rejectsUnmaskedClientFrame() {
        assertEquals(
            FrameDecodeResult.ProtocolError,
            WebSocketFrameCodec.decode(WebSocketFrameCodec.encode(WebSocketFrame(WebSocketFrame.Opcode.TEXT, "hi".encodeToByteArray()))),
        )
    }

    @Test fun returnsIncompleteForPartialData() {
        assertEquals(FrameDecodeResult.Incomplete, WebSocketFrameCodec.decode(byteArrayOf(0x81.toByte())))
    }

    @Test fun rejectsOversizedPayload() {
        val size = 65_537
        val raw = mutableListOf<Byte>(0x82.toByte(), 0xff.toByte())
        for (shift in 56 downTo 0 step 8) raw.add(((size.toLong() shr shift) and 0xff).toByte())
        assertEquals(FrameDecodeResult.Oversized, WebSocketFrameCodec.decode(raw.toByteArray()))
    }
}
