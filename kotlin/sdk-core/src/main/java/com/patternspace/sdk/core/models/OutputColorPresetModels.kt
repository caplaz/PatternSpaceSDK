@file:UseSerializers(StrictInt::class, StrictLong::class, StrictULong::class, StrictDouble::class, StrictBoolean::class)

package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.StrictBoolean
import com.patternspace.sdk.core.json.StrictDouble
import com.patternspace.sdk.core.json.StrictInt
import com.patternspace.sdk.core.json.StrictLong
import com.patternspace.sdk.core.json.StrictULong
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder

/** What an output color preset change applies to. */
@Serializable
public enum class ColorManagementScope {
    host,
}

/** A preset in `display.listOutputColorPresets`. */
@Serializable
public data class OutputColorPresetSummary(
    val id: OutputColorPresetId,
    val label: String,
    val group: String,
    val family: OutputColorPresetFamily,
    val supported: Boolean,
    val requiresPro: Boolean,
    val implementationStatus: OutputColorPresetImplementationStatus,
    val unsupportedReason: String? = null,
)

/** Full color configuration of a preset. */
@Serializable
public data class OutputColorPresetConfig(
    val id: OutputColorPresetId,
    val label: String,
    val group: String,
    val family: OutputColorPresetFamily,
    val gamut: OutputColorPresetGamut,
    val whitePoint: OutputColorPresetWhitePoint,
    val transfer: OutputColorPresetTransfer,
    val dynamicRange: OutputColorPresetDynamicRange,
    val toneMapping: OutputColorPresetToneMapping,
    val inputEncoding: OutputColorPresetInputEncoding,
    val implementationStatus: OutputColorPresetImplementationStatus,
    val supported: Boolean,
    val requiresPro: Boolean,
    val unsupportedReason: String? = null,
    val layerColorSpace: String? = null,
    val edrHeadroomRequired: Double? = null,
    val edrHeadroomPotential: Double? = null,
    val edrHeadroomCurrent: Double? = null,
    val edrHeadroomReference: Double? = null,
    val referenceWhiteNits: Double? = null,
    val referenceWhiteNitsSource: String? = null,
    val peakLuminanceNits: Double? = null,
    val clipOnsetNits: Double? = null,
    val clipOnsetPQSignal: Double? = null,
)

/** Result of `display.listOutputColorPresets`. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class OutputColorPresetList(
    val displayId: String,
    val selectedPresetId: OutputColorPresetId? = null,
    val scope: ColorManagementScope,
    /** Opaque. Equal in list and get, and changes whenever any preset changes. Empty on older hosts. */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    @Serializable(with = StringOrEmpty::class)
    val catalogRevision: String = "",
    val presets: List<OutputColorPresetSummary>,
)

/** Parameters of `display.getOutputColorPreset`. */
@Serializable
public data class GetOutputColorPresetParams(val displayId: String, val presetId: OutputColorPresetId)

/** Result of `display.getOutputColorPreset`. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class GetOutputColorPresetResult(
    val displayId: String,
    /** See [OutputColorPresetList.catalogRevision]. */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    @Serializable(with = StringOrEmpty::class)
    val catalogRevision: String = "",
    val preset: OutputColorPresetConfig,
)

/** Parameters of `display.setOutputColorPreset`. */
@Serializable
public data class SetOutputColorPresetParams(val displayId: String, val presetId: OutputColorPresetId)

/** Result of `display.setOutputColorPreset`. */
@Serializable
public data class SetOutputColorPresetResult(
    val scope: ColorManagementScope,
    val selectedPresetId: OutputColorPresetId,
    val selectedDisplayId: String? = null,
    val display: DisplayEntry,
)

/** Parameters of `display.setMeasurementRange`. */
@Serializable
public data class SetMeasurementRangeParams(
    val displayId: String,
    val measurementRange: OutputColorPresetMeasurementRange,
)

/** Result of `display.setMeasurementRange`. */
@Serializable
public data class SetMeasurementRangeResult(
    val scope: ColorManagementScope,
    val selectedMeasurementRange: OutputColorPresetMeasurementRange,
    val selectedDisplayId: String? = null,
    val display: DisplayEntry,
)

/** Reads an explicit null like a missing field, as Swift does. */
@OptIn(ExperimentalSerializationApi::class)
internal abstract class NullAsDefault<T>(private val base: KSerializer<T>, private val default: T) :
    KSerializer<T> by base {
    override fun deserialize(decoder: Decoder): T =
        if (decoder.decodeNotNullMark()) base.deserialize(decoder) else default.also { decoder.decodeNull() }
}

internal object StringOrEmpty : NullAsDefault<String>(String.serializer(), "")
internal object PresetIdsOrEmpty :
    NullAsDefault<List<OutputColorPresetId>>(ListSerializer(OutputColorPresetId.serializer()), emptyList())
