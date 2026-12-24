package com.patternspace.sdk.core.models

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

@Serializable
public data class PSColor(val r: Double, val g: Double, val b: Double)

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
    override fun deserialize(decoder: Decoder): BitDepth =
        BitDepth.fromRawValue(decoder.decodeInt()) ?: throw IllegalArgumentException("Invalid bit depth")
}

@Serializable
public data class NormalizedRectangle(val x: Double, val y: Double, val width: Double, val height: Double)

@Serializable
public data class PatchRectangle(val color: PSColor, val x: Double, val y: Double, val width: Double, val height: Double) {
    public constructor(color: PSColor, rectangle: NormalizedRectangle) : this(
        color = color,
        x = rectangle.x,
        y = rectangle.y,
        width = rectangle.width,
        height = rectangle.height,
    )
}

@Serializable
public data class PatchParams(val background: PSColor, val rectangles: List<PatchRectangle>, val bitDepth: BitDepth)

@Serializable
public data class PatternInfo(val id: String, val name: String, val category: String, val subcategory: String)

@Serializable
public enum class PlatformName {
    @SerialName("macOS")
    MAC_OS,

    @SerialName("iOS")
    IOS,
}

@Serializable
public enum class DisplayConnectionKind {
    @SerialName("builtIn")
    BUILT_IN,
    @SerialName("wired")
    WIRED,
    @SerialName("airPlay")
    AIR_PLAY,
    @SerialName("unknown")
    UNKNOWN,
}

@Serializable
public data class Resolution(val width: Int, val height: Int)

@Serializable
public data class PeakWhiteRange(val minimum: Double = ABSOLUTE_MINIMUM, val maximum: Double) {
    public companion object {
        public const val ABSOLUTE_MINIMUM: Double = 0.25
    }
}

public object PatternSpaceProtocolMetadata {
    public const val protocolVersion: String = "1.1"
    public const val sdkVersion: String = "0.4.1"
}

@Serializable
public enum class ColorManagementMode {
    deviceNative,
    managedSRGB,
    managedDisplayP3,
    managedRec2020,
}

@Serializable
public enum class ColorManagementImplementationStatus {
    native,
    profileFallback,
    unsupported,
}

@Serializable
public enum class ColorInputEncoding {
    linearLight,
    displayCode,
}

@Serializable
public enum class ColorManagementScope {
    host,
}

@Serializable(with = OutputColorPresetIdSerializer::class)
public data class OutputColorPresetId(val rawValue: String) {
    public companion object {
        public val deviceNative: OutputColorPresetId = OutputColorPresetId("deviceNative")
        public val managedSRGB: OutputColorPresetId = OutputColorPresetId("managedSRGB")
        public val managedDisplayP3: OutputColorPresetId = OutputColorPresetId("managedDisplayP3")
        public val managedRec2020: OutputColorPresetId = OutputColorPresetId("managedRec2020")
        public val hdrP3D65PQ: OutputColorPresetId = OutputColorPresetId("hdrP3D65PQ")
        public val hdrBT2020PQ: OutputColorPresetId = OutputColorPresetId("hdrBT2020PQ")
    }
}

public object OutputColorPresetIdSerializer : KSerializer<OutputColorPresetId> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("OutputColorPresetId", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: OutputColorPresetId): Unit = encoder.encodeString(value.rawValue)
    override fun deserialize(decoder: Decoder): OutputColorPresetId = OutputColorPresetId(decoder.decodeString())
}

@Serializable
public data class ColorManagementModeEntry(
    val id: ColorManagementMode,
    val label: String,
    val layerColorSpace: String,
    val inputEncoding: ColorInputEncoding,
    val implementationStatus: ColorManagementImplementationStatus,
    val supported: Boolean,
    val requiresPro: Boolean,
    val displayProfileResolved: Boolean?,
)

@Serializable
public data class ColorManagementModeList(
    val displayId: String,
    val selectedMode: ColorManagementMode?,
    val scope: ColorManagementScope,
    val modes: List<ColorManagementModeEntry>,
)

@Serializable
public data class OutputColorPreset(
    val id: OutputColorPresetId,
    val label: String,
    val group: String,
    val dynamicRange: String,
    val gamut: String,
    val whitePoint: String?,
    val transferFunction: String,
    val measurementRange: String,
    val toneMapping: String,
    val implementationStatus: String,
    val supported: Boolean,
    val requiresPro: Boolean,
    val unsupportedReason: String? = null,
    val layerColorSpace: String? = null,
    val inputEncoding: String? = null,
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

@Serializable
public data class OutputColorPresetList(
    val displayId: String,
    val selectedPresetId: OutputColorPresetId?,
    val scope: ColorManagementScope,
    val presets: List<OutputColorPreset>,
)

@Serializable
public data class DisplayEntry(
    val id: String,
    val name: String,
    val selected: Boolean,
    val connection: DisplayConnectionKind,
    val resolution: Resolution,
    val refreshRate: Int?,
    val colorSpaceName: String?,
    val cgColorSpaceName: String?,
    val maximumPotentialEDR: Double,
    val maximumCurrentEDR: Double,
    val peakWhite: Double,
    val effectivePeakWhite: Double,
    val peakWhiteRange: PeakWhiteRange,
    val supportsPeakWhiteControl: Boolean,
    val colorManagementMode: ColorManagementMode? = null,
    val supportedColorManagementModes: List<ColorManagementMode> = emptyList(),
    val colorManagementImplementationStatus: ColorManagementImplementationStatus? = null,
    val colorManagementScope: ColorManagementScope? = null,
    val displayProfileResolved: Boolean? = null,
    val outputColorPresetId: OutputColorPresetId? = null,
    val supportedOutputColorPresetIds: List<OutputColorPresetId> = emptyList(),
    val outputColorPresetImplementationStatus: String? = null,
)

@Serializable
public data class DisplayListResult(
    val platform: PlatformName,
    val selectedDisplayId: String?,
    val displays: List<DisplayEntry>,
)

@Serializable
public data class SetPeakWhiteParams(val displayId: String, val peakWhite: Double)

@Serializable
public data class SetColorManagementModeParams(val displayId: String, val mode: ColorManagementMode)

@Serializable
public data class SetOutputColorPresetParams(val displayId: String, val presetId: OutputColorPresetId)

@Serializable
public data class SetColorManagementModeResult(
    val scope: ColorManagementScope,
    val selectedDisplayId: String?,
    val display: DisplayEntry,
)

@Serializable
public data class SetOutputColorPresetResult(
    val scope: ColorManagementScope,
    val selectedPresetId: OutputColorPresetId,
    val selectedDisplayId: String?,
    val display: DisplayEntry,
)

@Serializable
public data class AppMetadata(val name: String, val version: String, val build: String)

@Serializable
public data class CapabilityFeatures(
    val events: Boolean,
    val displayInventory: Boolean,
    val peakWhiteControl: Boolean,
    val colorManagementModes: Boolean,
    val outputColorPresets: Boolean = false,
    val measurementRange: Boolean,
    val catalogPatterns: Boolean,
    val customICCBuilder: Boolean,
    val httpBridge: Boolean,
)

@Serializable
public data class CapabilitiesResult(
    val protocolVersion: String,
    val app: AppMetadata,
    val sdkVersion: String,
    val platform: PlatformName,
    val authRequired: Boolean,
    val namespaces: Map<String, List<String>>,
    val features: CapabilityFeatures,
)

@Serializable
public data class DeviceInfo(
    val name: String,
    val resolution: Resolution,
    val colorFormat: String,
    val bitDepth: Int,
    val hdrMode: String,
    val refreshRate: Int,
    val outputRange: String,
)

@Serializable
public data class DeviceStatus(
    val currentPatternId: String?,
    val sourceActive: Boolean,
    val selectedSource: String? = null,
    val selectedDisplayId: String? = null,
    val colorManagementMode: ColorManagementMode? = null,
    val colorManagementImplementationStatus: ColorManagementImplementationStatus? = null,
    val displayProfileResolved: Boolean? = null,
    val colorManagementScope: ColorManagementScope? = null,
    val authRequired: Boolean? = null,
    val connectedClientCount: Int? = null,
    val appVersion: String? = null,
    val buildNumber: String? = null,
    val sdkVersion: String? = null,
    val protocolVersion: String? = null,
    val outputColorPresetId: OutputColorPresetId? = null,
    val outputColorPresetImplementationStatus: String? = null,
    val edrHeadroomPotential: Double? = null,
    val edrHeadroomCurrent: Double? = null,
    val edrHeadroomReference: Double? = null,
    val referenceWhiteNits: Double? = null,
    val referenceWhiteNitsSource: String? = null,
    val clipOnsetNits: Double? = null,
    val clipOnsetPQSignal: Double? = null,
)

@Serializable
public data class DeviceSnapshot(
    val name: String,
    val resolution: Resolution,
    val colorFormat: String,
    val bitDepth: Int,
    val hdrMode: String,
    val refreshRate: Int,
    val outputRange: String,
    val currentPatternId: String?,
    val sourceActive: Boolean,
)

@Serializable
public data class ConnectionReadyParams(
    val protocolVersion: String,
    val name: String,
    val resolution: Resolution,
    val colorFormat: String,
    val bitDepth: Int,
    val hdrMode: String,
    val refreshRate: Int,
    val outputRange: String,
    val currentPatternId: String?,
    val sourceActive: Boolean,
    val authenticated: Boolean,
)
