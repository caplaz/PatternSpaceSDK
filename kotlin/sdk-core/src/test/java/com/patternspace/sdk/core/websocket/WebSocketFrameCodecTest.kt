@file:OptIn(InternalPatternSpaceApi::class)

package com.patternspace.sdk.core.websocket

import com.patternspace.sdk.core.InternalPatternSpaceApi
import com.patternspace.sdk.core.websocket.WebSocketFrame.Opcode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WebSocketFrameCodecTest {
    private val mask = byteArrayOf(0x12, 0x34, 0x56, 0x78)
    private fun text(value: String) = WebSocketFrame.text(value.encodeToByteArray())
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun assertFrame(expected: String, result: FrameDecodeResult): FrameDecodeResult.Frame {
        val frame = result as FrameDecodeResult.Frame
        assertEquals(expected, frame.frame.payload.decodeToString())
        return frame
    }

    @Test fun encodesShortTextFrame() =
        assertArrayEquals(bytes(0x81, 0x02, 'h'.code, 'i'.code), WebSocketFrameCodec.encode(text("hi")))

    @Test fun encodes126BytePayloadWith2ByteLength() {
        val encoded = WebSocketFrameCodec.encode(WebSocketFrame(Opcode.BINARY, ByteArray(126) { 0x41 }))
        assertArrayEquals(bytes(0x82, 126, 0, 126), encoded.copyOf(4))
        assertEquals(130, encoded.size)
    }

    @Test fun decodesMaskedClientFrame() {
        // Written by hand, so an error made in both directions would show.
        val raw = bytes(0x81, 0x84, 0x37, 0xfa, 0x21, 0x3d, 't'.code xor 0x37, 'e'.code xor 0xfa, 's'.code xor 0x21, 't'.code xor 0x3d)
        assertFrame("test", WebSocketFrameCodec.decode(raw))
    }

    @Test fun rejectsUnmaskedClientFrame() =
        assertEquals(FrameDecodeResult.ProtocolError, WebSocketFrameCodec.decode(WebSocketFrameCodec.encode(text("hello"))))

    @Test fun returnsIncompleteForPartialData() =
        assertEquals(FrameDecodeResult.Incomplete, WebSocketFrameCodec.decode(bytes(0x81)))

    @Test fun rejectsOversizedPayload() =
        assertEquals(FrameDecodeResult.Oversized, WebSocketFrameCodec.decode(bytes(0x82, 0xff, 0, 0, 0, 0, 0, 1, 0, 1)))

    @Test fun encodesCloseFrame() =
        assertArrayEquals(bytes(0x88, 0), WebSocketFrameCodec.encode(WebSocketFrame(Opcode.CLOSE, ByteArray(0))))

    @Test fun decodesSecondFrameAfterRemovingFirst() {
        val buffer = WebSocketFrameBuffer(expectMasked = true)
        buffer.append(WebSocketFrameCodec.encode(text("first"), mask) + WebSocketFrameCodec.encode(text("second"), mask))
        assertFrame("first", buffer.next())
        assertFrame("second", buffer.next())
        assertEquals(FrameDecodeResult.Incomplete, buffer.next())
    }

    @Test fun consumedIsRelativeByteCountOnRebasedBuffer() {
        val frame = WebSocketFrameCodec.encode(text("hi"), mask)
        assertEquals(frame.size, assertFrame("hi", WebSocketFrameCodec.decode(ByteArray(3) + frame, offset = 3)).consumed)
    }

    // Kotlin only

    @Test fun bufferJoinsFramesOfEverySizeFromSmallPieces() {
        val messages = listOf(0, 1, 125, 126, 5_000, 65_535, 65_536, 3).map { "x".repeat(it) }
        val stream = messages.fold(ByteArray(0)) { all, message -> all + WebSocketFrameCodec.encode(text(message), mask) }
        for (piece in listOf(1_000, 4_096, 100_000)) {
            val buffer = WebSocketFrameBuffer(expectMasked = true)
            val received = mutableListOf<String>()
            for (start in stream.indices step piece) {
                buffer.append(stream.copyOfRange(start, minOf(start + piece, stream.size)))
                while (true) received += (buffer.next() as? FrameDecodeResult.Frame ?: break).frame.payload.decodeToString()
            }
            assertEquals(messages, received)
        }
    }

    @Test fun clientRefusesAMaskedServerFrame() = assertEquals(
        FrameDecodeResult.ProtocolError,
        WebSocketFrameCodec.decode(WebSocketFrameCodec.encode(text("hi"), mask), expectMasked = false),
    )
}
