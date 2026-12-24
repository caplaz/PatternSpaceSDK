package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.NormalizedRectangle
import kotlin.math.sqrt

internal object InputValidator {
    const val MAX_PATCH_RECTANGLES = 64

    fun validateColor(r: Double, g: Double, b: Double) {
        if (!r.isFinite() || !g.isFinite() || !b.isFinite()) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "r, g, b must be finite numbers")
        }
        if (r !in 0.0..1.0 || g !in 0.0..1.0 || b !in 0.0..1.0) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "r, g, b must be in [0.0, 1.0]")
        }
    }

    fun validateBitDepth(value: Int) {
        if (BitDepth.fromRawValue(value) == null) throw PSDispatchError(PSErrorCode.INVALID_BIT_DEPTH)
    }

    fun validateRectangle(x: Double, y: Double, width: Double, height: Double) {
        if (!x.isFinite() || !y.isFinite() || !width.isFinite() || !height.isFinite()) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "x, y, width, height must be finite numbers")
        }
        if (width <= 0.0 || height <= 0.0) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "width and height must be > 0")
        }
        if (x < 0.0 || y < 0.0 || x + width > 1.0 || y + height > 1.0) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "rectangle coordinates must fit within normalized display space")
        }
    }

    fun validateRectangleCount(count: Int) {
        if (count <= 0) throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "rectangles must not be empty")
        if (count > MAX_PATCH_RECTANGLES) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "rectangles must contain at most $MAX_PATCH_RECTANGLES items")
        }
    }

    fun rectangleForCenteredPatch(sizePercent: Double?): NormalizedRectangle {
        val size = sizePercent ?: 100.0
        if (!size.isFinite()) throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "size must be a finite number")
        if (size <= 0.0 || size > 100.0) throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "size must be in (0, 100]")
        val side = sqrt(size / 100.0)
        val origin = (1.0 - side) / 2.0
        return NormalizedRectangle(origin, origin, side, side)
    }

    fun validatePatternId(id: String) {
        if (id.isEmpty()) throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "patternId must not be empty")
    }

    fun validatePeakWhite(value: Double) {
        if (!value.isFinite()) throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "peakWhite must be a finite number")
    }
}
