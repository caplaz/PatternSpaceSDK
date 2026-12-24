package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.roundTrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalibrationLUTSchemasTest {
    @Test fun limitsForEachSize() {
        assertEquals(listOf(17, 33, 65), CalibrationLUTLimits.SIZES)
        assertEquals(45_000, CalibrationLUTLimits.CHUNK_BYTES)
        assertEquals(listOf(58_956, 431_244, 3_295_500), CalibrationLUTLimits.SIZES.map(CalibrationLUTLimits::totalBytes))
        assertEquals(listOf(2, 10, 74), CalibrationLUTLimits.SIZES.map(CalibrationLUTLimits::chunkCount))
    }

    @Test fun unsupportedSizeHasNoTransfer() {
        for (size in listOf(0, 16, 32, 64, 129, -17, Int.MAX_VALUE)) {
            assertEquals(0, CalibrationLUTLimits.totalBytes(size))
            assertEquals(0, CalibrationLUTLimits.chunkCount(size))
        }
    }

    @Test fun beginParamsRoundTrip() = assertRoundTrip(BeginLUTUploadParams(17, "a".repeat(64)))

    @Test fun beginResultRoundTrips() {
        assertRoundTrip(BeginLUTUploadResult(cached = false, uploadId = "upload-1", chunkCount = 74, chunkBytes = 45_000))
        assertRoundTrip(BeginLUTUploadResult(cached = true))
    }

    @Test fun chunkParamsRoundTrip() = assertRoundTrip(UploadLUTChunkParams("upload-1", 0, "AAAA"))
    @Test fun chunkResultRoundTrips() = assertRoundTrip(UploadLUTChunkResult(45_000))

    @Test fun commitParamsRoundTrip() =
        assertRoundTrip(CommitLUTUploadParams("upload-1", "b".repeat(64), "a.cube", apply = true))

    @Test fun commitParamsOmitUploadIdForACachedHash() {
        val params = roundTrip(CommitLUTUploadParams(sha256 = "b".repeat(64)))
        assertNull(params.uploadId)
        assertNull(params.apply)
    }

    @Test fun statusResultRoundTrips() =
        assertRoundTrip(CalibrationLUTStatusResult(CalibrationLUTStatus("active", "a.cube", "ab")))

    private inline fun <reified T> assertRoundTrip(value: T) = assertEquals(value, roundTrip(value))
}
