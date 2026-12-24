@file:UseSerializers(StrictInt::class, StrictLong::class, StrictULong::class, StrictDouble::class, StrictBoolean::class)

package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.StrictBoolean
import com.patternspace.sdk.core.json.StrictDouble
import com.patternspace.sdk.core.json.StrictInt
import com.patternspace.sdk.core.json.StrictLong
import com.patternspace.sdk.core.json.StrictULong
import com.patternspace.sdk.core.models.OutputColorPresetMeasurementRange as MeasurementRange
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Required
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** Platform a host runs on. An open string: clients must accept names they do not know. */
@Serializable
@JvmInline
public value class PlatformName(public val rawValue: String) {
    public companion object {
        public val MAC_OS: PlatformName = PlatformName("macOS")
        public val IOS: PlatformName = PlatformName("iOS")
        public val TV_OS: PlatformName = PlatformName("tvOS")
        public val ANDROID: PlatformName = PlatformName("Android")
    }
}

/** How a display is connected. */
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

/** Size in pixels. */
@Serializable
public data class Resolution(val width: Int, val height: Int)

/** Peak White values a display accepts, relative to EDR 1.0. */
@Serializable
public data class PeakWhiteRange(@Required val minimum: Double = ABSOLUTE_MINIMUM, val maximum: Double) {
    public companion object {
        /** Lowest value the protocol allows. */
        public const val ABSOLUTE_MINIMUM: Double = 0.25
    }
}

/** One display in `display.list`. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class DisplayEntry(
    val id: String,
    val name: String,
    /** Whether patterns are shown on this display. */
    val selected: Boolean,
    val connection: DisplayConnectionKind,
    val resolution: Resolution,
    /** In hertz. */
    val refreshRate: Int? = null,
    val colorSpaceName: String? = null,
    val cgColorSpaceName: String? = null,
    /** Highest EDR headroom the display can reach under ideal conditions. */
    val maximumPotentialEDR: Double,
    /** EDR headroom available right now. */
    val maximumCurrentEDR: Double,
    /** Stored Peak White. */
    val peakWhite: Double,
    /** Peak White in use, which the system may limit. */
    val effectivePeakWhite: Double,
    val peakWhiteRange: PeakWhiteRange,
    val supportsPeakWhiteControl: Boolean,
    /** Whether the display's color profile could be read. */
    val displayProfileResolved: Boolean? = null,
    val outputColorPresetId: OutputColorPresetId? = null,
    val selectedMeasurementRange: MeasurementRange? = null,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    @Serializable(with = PresetIdsOrEmpty::class)
    val supportedOutputColorPresetIds: List<OutputColorPresetId> = emptyList(),
    val outputColorPresetImplementationStatus: String? = null,
)

/** Result of `display.list`. */
@Serializable
public data class DisplayListResult(
    val platform: PlatformName,
    val selectedDisplayId: String? = null,
    val displays: List<DisplayEntry>,
)

/** Parameters of `display.setPeakWhite`. */
@Serializable
public data class SetPeakWhiteParams(val displayId: String, val peakWhite: Double)
