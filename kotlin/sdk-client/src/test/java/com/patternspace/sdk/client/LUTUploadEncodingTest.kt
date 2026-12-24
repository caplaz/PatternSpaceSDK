package com.patternspace.sdk.client

import com.patternspace.sdk.core.models.CalibrationLUTLimits
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LUTUploadEncodingTest {
    private fun samples(vararg first: Float) = FloatArray(3 * 17 * 17 * 17) { first.getOrElse(it) { 0.5f } }

    private inline fun <reified T : LUTUploadError> assertRejects(message: String, rgb: FloatArray, size: Int = 17) {
        val error = assertThrows(T::class.java) { LUTUploadEncoding.payload(rgb, size) }
        assertEquals(message, error.message)
    }

    @Test fun payloadRejectsWrongCount() = assertRejects<LUTUploadError.InvalidSampleCount>(
        "Expected 14739 LUT samples, got 14738", samples().copyOf(14_738),
    )

    @Test fun payloadRejectsUnsupportedSize() = assertRejects<LUTUploadError.InvalidSize>(
        "Unsupported LUT size 16; expected one of [17, 33, 65]", FloatArray(3), size = 16,
    )

    @Test fun payloadRejectsNaN() {
        for (value in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertRejects<LUTUploadError.NotFinite>("LUT samples must be finite numbers", samples(value))
        }
    }

    @Test fun payloadRejectsAboveOne() =
        assertRejects<LUTUploadError.OutOfRange>("LUT sample 1.0001 is outside 0...1", samples(0f, 1.0001f))

    @Test fun payloadRejectsNegative() =
        assertRejects<LUTUploadError.OutOfRange>("LUT sample -1.0E-4 is outside 0...1", samples(0f, 0f, -0.0001f))

    @Test fun payloadIsLittleEndian() {
        val data = LUTUploadEncoding.payload(samples(1f, 0f, 0.5f), 17)
        assertEquals(CalibrationLUTLimits.totalBytes(17), data.size)
        assertArrayEquals(byteArrayOf(0, 0, 0x80.toByte(), 0x3F, 0, 0, 0, 0, 0, 0, 0, 0x3F), data.copyOf(12))
    }

    @Test fun payloadSizeMatchesTheProtocolLimit() =
        assertEquals(CalibrationLUTLimits.totalBytes(17), LUTUploadEncoding.payload(samples(), 17).size)

    @Test fun sha256MatchesKnownVector() = assertEquals(
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        LUTUploadEncoding.sha256Hex("abc".encodeToByteArray()),
    )

    @Test fun sha256IsLowercaseHex() =
        assertTrue(Regex("[0-9a-f]{64}").matches(LUTUploadEncoding.sha256Hex("abc".encodeToByteArray())))

    @Test fun chunksSplitAt45000() {
        val payload = ByteArray(CalibrationLUTLimits.totalBytes(65)) { (it % 251).toByte() }
        val chunks = LUTUploadEncoding.chunks(payload)
        assertEquals(74, chunks.size)
        assertTrue(chunks.dropLast(1).all { it.size == 45_000 })
        assertEquals(3_295_500 - 73 * 45_000, chunks.last().size)
        assertArrayEquals(payload, chunks.reduce(ByteArray::plus))
    }

    @Test fun chunksOfASmallPayloadKeepTheirOrder() {
        val payload = ByteArray(1_000) { (it % 251).toByte() }
        assertArrayEquals(payload, LUTUploadEncoding.chunks(payload).single())
    }
}
