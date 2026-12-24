package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.models.CalibrationLUTLimits
import com.patternspace.sdk.core.models.NormalizedRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class InputValidatorTest {
    private fun assertRejected(check: () -> Unit) {
        assertThrows(PSDispatchError::class.java) { check() }
    }

    @Test fun validColorPasses() = InputValidator.validateColor(0.5, 0.0, 1.0)
    @Test fun colorAboveOneRejected() = assertRejected { InputValidator.validateColor(1.1, 0.0, 0.0) }
    @Test fun colorBelowZeroRejected() = assertRejected { InputValidator.validateColor(0.0, -0.1, 0.0) }
    @Test fun nanColorRejected() = assertRejected { InputValidator.validateColor(Double.NaN, 0.0, 0.0) }
    @Test fun infinityColorRejected() = assertRejected { InputValidator.validateColor(Double.POSITIVE_INFINITY, 0.0, 0.0) }
    @Test fun validBitDepthPasses() = listOf(8, 10, 12, 16).forEach(InputValidator::validateBitDepth)
    @Test fun invalidBitDepthRejected() = assertRejected { InputValidator.validateBitDepth(11) }
    @Test fun validNormalizedRectanglePasses() = InputValidator.validateRectangle(0.25, 0.25, 0.5, 0.5)
    @Test fun normalizedRectangleWidthZeroRejected() = assertRejected { InputValidator.validateRectangle(0.0, 0.0, 0.0, 0.5) }
    @Test fun normalizedRectangleOutOfBoundsRejected() = assertRejected { InputValidator.validateRectangle(0.75, 0.0, 0.5, 0.5) }
    @Test fun normalizedRectangleNaNRejected() = assertRejected { InputValidator.validateRectangle(Double.NaN, 0.0, 0.5, 0.5) }

    @Test fun displayColorSizeUsesCalMANAreaPercentage() {
        val rectangle = InputValidator.rectangleForCenteredPatch(10.0)
        assertEquals(0.341886, rectangle.x, 0.0001)
        assertEquals(0.341886, rectangle.y, 0.0001)
        assertEquals(0.316227, rectangle.width, 0.0001)
        assertEquals(0.316227, rectangle.height, 0.0001)
    }

    @Test fun displayColorSizeDefaultsToFullScreenWhenMissing() =
        assertEquals(NormalizedRectangle(0.0, 0.0, 1.0, 1.0), InputValidator.rectangleForCenteredPatch(null))

    @Test fun displayColorSizeAboveHundredRejected() = assertRejected { InputValidator.rectangleForCenteredPatch(101.0) }
    @Test fun validPatternIdPasses() = InputValidator.validatePatternId("Color-One-Red")
    @Test fun emptyPatternIdRejected() = assertRejected { InputValidator.validatePatternId("") }

    // Calibration LUT upload

    @Test fun supportedLUTSizesPass() = listOf(17, 33, 65).forEach { assertEquals(it, InputValidator.lutSize(it)) }
    @Test fun unsupportedLUTSizeRejected() = listOf(0, 16, 32, 64, 129).forEach { assertRejected { InputValidator.lutSize(it) } }

    @Test fun lowercaseSHA256AcceptsLowercaseHex() {
        val hash = "0123456789abcdef".repeat(4)
        assertEquals(hash, InputValidator.lowercaseSHA256(hash))
    }

    @Test fun uppercaseOrMalformedSHA256Rejected() =
        listOf("A".repeat(64), "a".repeat(63), "a".repeat(65), "z".repeat(64), "").forEach {
            assertRejected { InputValidator.lowercaseSHA256(it) }
        }

    private fun base64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    @Test fun lutChunkDecodesBase64() = assertEquals(12, InputValidator.lutChunk("AAAAAAAAAAAAAAAA").size)

    @Test fun lutChunkAcceptsTheMaximumChunkSize() {
        val largest = CalibrationLUTLimits.CHUNK_BYTES
        assertEquals(largest, InputValidator.lutChunk(base64(ByteArray(largest))).size)
    }

    @Test fun lutChunkRejectsNonBase64EmptyAndMisalignedPayloads() = listOf(
        "not base64!!", "", "AAAAAAAAAAAAAAAAAA", base64(ByteArray(CalibrationLUTLimits.CHUNK_BYTES + 12)),
    ).forEach { assertRejected { InputValidator.lutChunk(it) } }

    @Test fun lutChunkRejectsSamplesThatAreNotFiniteOrOutsideZeroToOne() {
        fun chunk(value: Float) = base64(
            ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putFloat(0f).putFloat(value).putFloat(1f).array(),
        )
        for (value in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -0.001f, 1.001f)) {
            assertRejected { InputValidator.lutChunk(chunk(value)) }
        }
        for (value in listOf(0f, -0f, 0.5f, 1f)) assertEquals(12, InputValidator.lutChunk(chunk(value)).size)
    }
}
