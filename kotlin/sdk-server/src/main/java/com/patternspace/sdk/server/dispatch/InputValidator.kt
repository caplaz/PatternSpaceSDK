package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.CalibrationLUTLimits
import com.patternspace.sdk.core.models.NormalizedRectangle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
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

    fun lutSize(value: Int): Int {
        if (value !in CalibrationLUTLimits.SIZES) throw lutError("badSize", "size must be one of ${CalibrationLUTLimits.SIZES}")
        return value
    }

    /** Capitals are refused, because the protocol carries lowercase only. */
    fun lowercaseSHA256(value: String): String {
        if (value.length != 64 || !value.all { it in '0'..'9' || it in 'a'..'f' }) {
            throw lutError("badHash", "sha256 must be 64 lowercase hex characters")
        }
        return value
    }

    /** Whole RGB samples, each a finite number from 0 to 1. */
    fun lutChunk(base64: String): ByteArray {
        val data = try {
            Base64.getDecoder().decode(base64)
        } catch (_: IllegalArgumentException) {
            ByteArray(0)
        }
        if (data.isEmpty()) throw lutError("badChunk", "data must be base64")
        if (data.size % 12 != 0) throw lutError("badChunk", "data must hold whole RGB samples")
        if (data.size > CalibrationLUTLimits.CHUNK_BYTES) {
            throw lutError("badChunk", "data must not exceed ${CalibrationLUTLimits.CHUNK_BYTES} bytes")
        }
        val samples = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        while (samples.hasRemaining()) {
            val sample = samples.get()
            // False for NaN as well.
            if (!(sample >= 0f && sample <= 1f)) throw lutError("badChunk", "samples must be finite numbers in 0...1")
        }
        return data
    }

    private fun lutError(reason: String, message: String) =
        PSDispatchError(PSErrorCode.INVALID_PARAMS, message, jsonObjectOf("reason" to reason.jsonString()))
}
