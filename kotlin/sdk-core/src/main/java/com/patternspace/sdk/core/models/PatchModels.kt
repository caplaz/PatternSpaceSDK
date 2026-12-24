@file:UseSerializers(StrictInt::class, StrictLong::class, StrictULong::class, StrictDouble::class, StrictBoolean::class)

package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.StrictBoolean
import com.patternspace.sdk.core.json.StrictDouble
import com.patternspace.sdk.core.json.StrictInt
import com.patternspace.sdk.core.json.StrictLong
import com.patternspace.sdk.core.json.StrictULong
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** A normalized RGB color. Servers refuse components that are not finite or are outside `0.0..1.0`. */
@Serializable
public data class PSColor(val r: Double, val g: Double, val b: Double)

/** Bit depths for patterns and patches. */
@Serializable(with = BitDepthSerializer::class)
public enum class BitDepth(public val rawValue: Int) {
    EIGHT(8),
    TEN(10),
    TWELVE(12),
    SIXTEEN(16),
    ;

    public companion object {
        public fun fromRawValue(value: Int): BitDepth? = entries.firstOrNull { it.rawValue == value }
    }
}

public object BitDepthSerializer : KSerializer<BitDepth> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("BitDepth", PrimitiveKind.INT)
    override fun serialize(encoder: Encoder, value: BitDepth): Unit = encoder.encodeInt(value.rawValue)
    override fun deserialize(decoder: Decoder): BitDepth {
        val value = StrictInt.deserialize(decoder)
        return BitDepth.fromRawValue(value) ?: throw SerializationException("Unsupported bit depth: $value")
    }
}

/**
 * A rectangle in fractions of the display area, measured from the top left.
 * A centered patch that covers 10% of the area has sides of `sqrt(0.10)`.
 */
@Serializable
public data class NormalizedRectangle(val x: Double, val y: Double, val width: Double, val height: Double)

/** A colored rectangle of `pattern.displayPatch`, in fractions of the display area. */
@Serializable
public data class PatchRectangle(val color: PSColor, val x: Double, val y: Double, val width: Double, val height: Double) {
    public constructor(color: PSColor, rectangle: NormalizedRectangle) :
        this(color, rectangle.x, rectangle.y, rectangle.width, rectangle.height)
}

/**
 * Whether the host scales a patch's values to the range of its output.
 * The field is optional and applies to that request only.
 */
@Serializable
public enum class RangeScaling(public val rawValue: String) {
    /** The host scales the values to the range of its current output. The default. */
    @SerialName("output")
    OUTPUT("output"),

    /**
     * The host does no range scaling: `value × (2^bitDepth − 1)` is the code it hands to the output,
     * clamped to the codes that output can carry.
     */
    @SerialName("none")
    UNSCALED("none"),
    ;

    public companion object {
        public fun fromRawValue(value: String): RangeScaling? = entries.firstOrNull { it.rawValue == value }
    }
}

/** Result of a pattern call that carried `rangeScaling`: the scaling the host applied. */
@Serializable
public data class RangeScalingResult(val rangeScaling: RangeScaling)

/** Parameters of `pattern.displayPatch`: one background color with rectangles on top. */
@Serializable
public data class PatchParams(
    val background: PSColor,
    val rectangles: List<PatchRectangle>,
    val bitDepth: BitDepth,
    /** Null means [RangeScaling.OUTPUT]. */
    val rangeScaling: RangeScaling? = null,
)

/** A pattern in the host's catalog. */
@Serializable
public data class PatternInfo(val id: String, val name: String, val category: String, val subcategory: String)
