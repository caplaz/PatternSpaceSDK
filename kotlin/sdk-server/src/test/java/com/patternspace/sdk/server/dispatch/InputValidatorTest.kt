package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.models.NormalizedRectangle
import org.junit.Assert.assertEquals
import org.junit.Test

class InputValidatorTest {
    @Test fun validColorPasses() {
        InputValidator.validateColor(0.5, 0.0, 1.0)
    }

    @Test(expected = PSDispatchError::class)
    fun colorAboveOneRejected() {
        InputValidator.validateColor(1.1, 0.0, 0.0)
    }

    @Test(expected = PSDispatchError::class)
    fun invalidBitDepthRejected() {
        InputValidator.validateBitDepth(11)
    }

    @Test(expected = PSDispatchError::class)
    fun normalizedRectangleOutOfBoundsRejected() {
        InputValidator.validateRectangle(0.75, 0.0, 0.5, 0.5)
    }

    @Test fun displayColorSizeUsesCalmanAreaPercentage() {
        val rect = InputValidator.rectangleForCenteredPatch(10.0)
        assertEquals(0.341886, rect.x, 0.0001)
        assertEquals(0.316227, rect.width, 0.0001)
    }

    @Test fun displayColorSizeDefaultsToFullScreenWhenMissing() {
        assertEquals(NormalizedRectangle(0.0, 0.0, 1.0, 1.0), InputValidator.rectangleForCenteredPatch(null))
    }
}
