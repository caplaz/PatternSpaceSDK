package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatchRectangle
import com.patternspace.sdk.core.models.RangeScaling

/** Reads and checks the parameters of one request. Params that are not an object count as empty. */
internal class RequestParams(private val raw: JSONValue?) {
    private val members = raw?.objectValue.orEmpty()

    operator fun get(name: String): JSONValue? = members[name]

    /** Accepts missing params, `{}` and `[]` only. */
    fun requireNone() {
        val empty = raw == null || raw.objectValue?.isEmpty() == true || raw.arrayValue?.isEmpty() == true
        if (!empty) throw invalid("params must be absent, {} or []")
    }

    fun string(name: String): String = members[name]?.stringValue ?: throw invalid("$name (string) is required")

    fun nonEmptyString(name: String): String =
        members[name]?.stringValue?.takeIf { it.isNotEmpty() } ?: throw invalid("$name (string) is required")

    fun int(name: String): Int = members[name]?.intValue ?: throw invalid("$name (int) is required")
    fun number(name: String): Double = members[name]?.numberValue ?: throw invalid("$name (number) is required")

    // Null counts as missing. A value of the wrong type is an error, so "true" is never an unset flag.

    fun optionalString(name: String): String? =
        optional(name)?.let { it.stringValue ?: throw invalid("$name (string) is required when present") }

    fun optionalBoolean(name: String): Boolean? =
        optional(name)?.let { it.boolValue ?: throw invalid("$name (bool) is required when present") }

    fun rangeScaling(): RangeScaling? = optional("rangeScaling")?.let { value ->
        value.stringValue?.let(RangeScaling::fromRawValue) ?: throw PSDispatchError(
            PSErrorCode.INVALID_PARAMS,
            "rangeScaling must be 'output' or 'none'",
            jsonObjectOf("reason" to "badRangeScaling".jsonString()),
        )
    }

    fun patch(): PatchParams {
        val background = color(members["background"])
        val rectangles = members["rectangles"]?.arrayValue
        val depth = members["bitDepth"]?.intValue
        if (background == null || rectangles == null || depth == null) {
            throw invalid("background, rectangles, and bitDepth are required")
        }
        InputValidator.validateColor(background.r, background.g, background.b)
        val bitDepth = bitDepth(depth)
        InputValidator.validateRectangleCount(rectangles.size)
        return PatchParams(background, rectangles.map(::rectangle), bitDepth, rangeScaling())
    }

    private fun rectangle(value: JSONValue): PatchRectangle {
        val members = value.objectValue.orEmpty()
        val color = color(members["color"])
        val bounds = listOf("x", "y", "width", "height").mapNotNull { members[it]?.numberValue }
        if (color == null || bounds.size < 4) throw invalid("each rectangle requires color, x, y, width, and height")
        val (x, y, width, height) = bounds
        InputValidator.validateColor(color.r, color.g, color.b)
        InputValidator.validateRectangle(x, y, width, height)
        return PatchRectangle(color, x, y, width, height)
    }

    private fun optional(name: String): JSONValue? = members[name]?.takeIf { it != JSONValue.Null }

    companion object {
        fun invalid(message: String) = PSDispatchError(PSErrorCode.INVALID_PARAMS, message)

        fun color(value: JSONValue?): PSColor? {
            val members = value?.objectValue ?: return null
            return PSColor(
                members["r"]?.numberValue ?: return null,
                members["g"]?.numberValue ?: return null,
                members["b"]?.numberValue ?: return null,
            )
        }

        fun bitDepth(value: Int): BitDepth {
            InputValidator.validateBitDepth(value)
            return checkNotNull(BitDepth.fromRawValue(value))
        }
    }
}
