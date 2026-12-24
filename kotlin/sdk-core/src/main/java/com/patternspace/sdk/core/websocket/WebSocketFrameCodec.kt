package com.patternspace.sdk.core.websocket

import com.patternspace.sdk.core.InternalPatternSpaceApi

@InternalPatternSpaceApi
public class WebSocketFrame(
    public val opcode: Opcode,
    public val payload: ByteArray,
    /** Whether this frame ends its message. */
    public val fin: Boolean = true,
) {
    public enum class Opcode(public val rawValue: Int) {
        CONTINUATION(0x0),
        TEXT(0x1),
        BINARY(0x2),
        CLOSE(0x8),
        PING(0x9),
        PONG(0xa),
        ;

        public companion object {
            public fun fromRawValue(value: Int): Opcode? = entries.firstOrNull { it.rawValue == value }
        }
    }

    public companion object {
        public fun text(payload: ByteArray): WebSocketFrame = WebSocketFrame(Opcode.TEXT, payload)
        public fun close(code: Int): WebSocketFrame =
            WebSocketFrame(Opcode.CLOSE, byteArrayOf((code shr 8).toByte(), code.toByte()))
    }
}

@InternalPatternSpaceApi
public sealed class FrameDecodeResult {
    /** A whole frame, and how many bytes it took. */
    public class Frame(public val frame: WebSocketFrame, public val consumed: Int) : FrameDecodeResult()
    public data object Incomplete : FrameDecodeResult()
    public data object Oversized : FrameDecodeResult()
    public data object ProtocolError : FrameDecodeResult()
}

@InternalPatternSpaceApi
public object WebSocketFrameCodec {
    /** Limit for one frame, and for one message made of several. */
    public const val MAX_PAYLOAD_BYTES: Int = 65_536

    /** @param mask four random bytes for a client's frame, or null for a server's. */
    public fun encode(frame: WebSocketFrame, mask: ByteArray? = null): ByteArray {
        val payload = frame.payload
        val lengthBytes = when {
            payload.size < 126 -> 0
            payload.size <= 0xffff -> 2
            else -> 8
        }
        val out = ByteArray(2 + lengthBytes + (mask?.size ?: 0) + payload.size)
        out[0] = ((if (frame.fin) 0x80 else 0) or frame.opcode.rawValue).toByte()
        val shortLength = when (lengthBytes) { 0 -> payload.size; 2 -> 126; else -> 127 }
        out[1] = ((if (mask != null) 0x80 else 0) or shortLength).toByte()
        for (i in 0 until lengthBytes) {
            out[2 + i] = (payload.size.toLong() shr (8 * (lengthBytes - 1 - i))).toByte()
        }
        val start = out.size - payload.size
        payload.copyInto(out, start)
        if (mask != null) {
            require(mask.size == 4) { "A mask has four bytes" }
            mask.copyInto(out, start - 4)
            applyMask(out, start, payload.size, mask)
        }
        return out
    }

    /**
     * Reads one frame at [offset]. Clients must mask their frames and servers must not, so
     * [expectMasked] is true on a server.
     */
    public fun decode(
        buffer: ByteArray,
        offset: Int = 0,
        end: Int = buffer.size,
        expectMasked: Boolean = true,
        maxPayloadBytes: Int = MAX_PAYLOAD_BYTES,
    ): FrameDecodeResult {
        val available = end - offset
        if (available < 2) return FrameDecodeResult.Incomplete
        fun byte(index: Int) = buffer[offset + index].toInt() and 0xff

        val fin = byte(0) and 0x80 != 0
        val opcode = WebSocketFrame.Opcode.fromRawValue(byte(0) and 0x0f)
        if (byte(0) and 0x70 != 0 || opcode == null) return FrameDecodeResult.ProtocolError
        if ((byte(1) and 0x80 != 0) != expectMasked) return FrameDecodeResult.ProtocolError

        val shortLength = byte(1) and 0x7f
        val isControl = opcode.rawValue >= 0x8
        if (isControl && (!fin || shortLength > 125)) return FrameDecodeResult.ProtocolError
        if (opcode == WebSocketFrame.Opcode.CLOSE && shortLength == 1) return FrameDecodeResult.ProtocolError

        val lengthBytes = when (shortLength) { 126 -> 2; 127 -> 8; else -> 0 }
        if (available < 2 + lengthBytes) return FrameDecodeResult.Incomplete
        val length = if (lengthBytes == 0) shortLength.toLong() else (0 until lengthBytes).fold(0L) { sum, i -> (sum shl 8) or byte(2 + i).toLong() }
        // A length must use the shortest form, and the longest form must not set its top bit.
        if (lengthBytes == 2 && length < 126 || lengthBytes == 8 && length <= 0xffff) return FrameDecodeResult.ProtocolError
        if (length > maxPayloadBytes) return FrameDecodeResult.Oversized

        val start = 2 + lengthBytes + if (expectMasked) 4 else 0
        val total = start + length.toInt()
        if (available < total) return FrameDecodeResult.Incomplete
        val payload = buffer.copyOfRange(offset + start, offset + total)
        if (expectMasked) {
            applyMask(payload, 0, payload.size, buffer.copyOfRange(offset + start - 4, offset + start))
        }
        return FrameDecodeResult.Frame(WebSocketFrame(opcode, payload, fin), total)
    }

    private fun applyMask(bytes: ByteArray, start: Int, count: Int, mask: ByteArray) {
        for (i in 0 until count) bytes[start + i] = (bytes[start + i].toInt() xor mask[i % 4].toInt()).toByte()
    }
}

/** Bytes received from one connection that do not make a whole frame yet. Not thread-safe. */
@InternalPatternSpaceApi
public class WebSocketFrameBuffer(
    private val expectMasked: Boolean,
    private val maxPayloadBytes: Int = WebSocketFrameCodec.MAX_PAYLOAD_BYTES,
) {
    private var bytes = ByteArray(4_096)
    private var start = 0
    private var end = 0

    public fun append(chunk: ByteArray, count: Int = chunk.size) {
        if (end + count > bytes.size) {
            val pending = end - start
            val target = if (pending + count > bytes.size) ByteArray(maxOf(bytes.size * 2, pending + count)) else bytes
            bytes.copyInto(target, 0, start, end)
            bytes = target
            start = 0
            end = pending
        }
        chunk.copyInto(bytes, end, 0, count)
        end += count
    }

    /** Takes the next whole frame out of the buffer. */
    public fun next(): FrameDecodeResult {
        val result = WebSocketFrameCodec.decode(bytes, start, end, expectMasked, maxPayloadBytes)
        if (result is FrameDecodeResult.Frame) start += result.consumed
        return result
    }
}
