package com.patternspace.sdk.client

import com.patternspace.sdk.core.models.CalibrationLUTLimits
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Turns a calibration LUT into the bytes that are uploaded. The host hashes exactly these bytes. */
public object LUTUploadEncoding {
    /**
     * @param rgb `3 · size³` numbers from 0 to 1 in `.cube` order, red changing fastest
     * @throws LUTUploadError
     */
    public fun payload(rgb: FloatArray, size: Int): ByteArray {
        if (size !in CalibrationLUTLimits.SIZES) throw LUTUploadError.InvalidSize(size)
        val expected = 3 * size * size * size
        if (rgb.size != expected) throw LUTUploadError.InvalidSampleCount(expected, rgb.size)
        for (value in rgb) {
            if (!value.isFinite()) throw LUTUploadError.NotFinite()
            if (value < 0 || value > 1) throw LUTUploadError.OutOfRange(value)
        }
        val bytes = ByteBuffer.allocate(expected * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asFloatBuffer().put(rgb)
        return bytes.array()
    }

    /** In lowercase. */
    public fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    /** All chunks but the last have [CalibrationLUTLimits.CHUNK_BYTES]. */
    public fun chunks(payload: ByteArray): List<ByteArray> =
        payload.indices.step(CalibrationLUTLimits.CHUNK_BYTES).map { start ->
            payload.copyOfRange(start, minOf(start + CalibrationLUTLimits.CHUNK_BYTES, payload.size))
        }
}

/** Why a LUT cannot be uploaded. */
public sealed class LUTUploadError(override val message: String) : Exception(message) {
    public class InvalidSize(public val size: Int) :
        LUTUploadError("Unsupported LUT size $size; expected one of ${CalibrationLUTLimits.SIZES}")

    public class InvalidSampleCount(public val expected: Int, public val actual: Int) :
        LUTUploadError("Expected $expected LUT samples, got $actual")

    public class NotFinite : LUTUploadError("LUT samples must be finite numbers")
    public class OutOfRange(public val value: Float) : LUTUploadError("LUT sample $value is outside 0...1")
}
