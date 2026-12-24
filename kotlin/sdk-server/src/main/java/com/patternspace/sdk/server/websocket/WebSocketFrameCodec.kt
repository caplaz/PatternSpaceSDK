package com.patternspace.sdk.server.websocket

internal data class WebSocketFrame(
    val opcode: Opcode,
    val payload: ByteArray,
    val fin: Boolean = true,
) {
    enum class Opcode(val rawValue: Int) {
        CONTINUATION(0x0),
        TEXT(0x1),
        BINARY(0x2),
        CLOSE(0x8),
        PING(0x9),
        PONG(0xa),
        ;

        companion object {
            fun fromRawValue(value: Int): Opcode? = entries.firstOrNull { it.rawValue == value }
        }
    }
}

internal sealed class FrameDecodeResult {
    data class Frame(val frame: WebSocketFrame, val consumed: Int) : FrameDecodeResult()
    data object Incomplete : FrameDecodeResult()
    data object Oversized : FrameDecodeResult()
    data object ProtocolError : FrameDecodeResult()
}

internal object WebSocketFrameCodec {
    const val MAX_PAYLOAD_BYTES = 65_536

    fun encode(frame: WebSocketFrame): ByteArray {
        val out = ArrayList<Byte>()
        out.add(((if (frame.fin) 0x80 else 0x00) or frame.opcode.rawValue).toByte())
        val length = frame.payload.size
        when {
            length < 126 -> out.add(length.toByte())
            length <= 0xffff -> {
                out.add(126.toByte())
                out.add(((length shr 8) and 0xff).toByte())
                out.add((length and 0xff).toByte())
            }
            else -> {
                out.add(127.toByte())
                for (shift in 56 downTo 0 step 8) out.add(((length.toLong() shr shift) and 0xff).toByte())
            }
        }
        out.addAll(frame.payload.toList())
        return out.toByteArray()
    }

    fun decode(buffer: ByteArray): FrameDecodeResult {
        if (buffer.size < 2) return FrameDecodeResult.Incomplete
        val first = buffer[0].toInt() and 0xff
        val second = buffer[1].toInt() and 0xff
        val opcode = WebSocketFrame.Opcode.fromRawValue(first and 0x0f) ?: return FrameDecodeResult.ProtocolError
        val fin = (first and 0x80) != 0
        if ((second and 0x80) == 0) return FrameDecodeResult.ProtocolError
        var length = second and 0x7f
        var offset = 2
        if (length == 126) {
            if (buffer.size < offset + 2) return FrameDecodeResult.Incomplete
            length = ((buffer[offset].toInt() and 0xff) shl 8) or (buffer[offset + 1].toInt() and 0xff)
            offset += 2
        } else if (length == 127) {
            if (buffer.size < offset + 8) return FrameDecodeResult.Incomplete
            var longLength = 0L
            for (i in 0 until 8) longLength = (longLength shl 8) or (buffer[offset + i].toLong() and 0xff)
            if (longLength > Int.MAX_VALUE) return FrameDecodeResult.Oversized
            length = longLength.toInt()
            offset += 8
        }
        if (length > MAX_PAYLOAD_BYTES) return FrameDecodeResult.Oversized
        if (buffer.size < offset + 4) return FrameDecodeResult.Incomplete
        val mask = buffer.copyOfRange(offset, offset + 4)
        offset += 4
        if (buffer.size < offset + length) return FrameDecodeResult.Incomplete
        val payload = buffer.copyOfRange(offset, offset + length)
        for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        return FrameDecodeResult.Frame(WebSocketFrame(opcode, payload, fin), offset + length)
    }
}
