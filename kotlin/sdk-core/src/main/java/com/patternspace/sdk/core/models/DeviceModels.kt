@file:UseSerializers(StrictInt::class, StrictLong::class, StrictULong::class, StrictDouble::class, StrictBoolean::class)

package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.StrictBoolean
import com.patternspace.sdk.core.json.StrictDouble
import com.patternspace.sdk.core.json.StrictInt
import com.patternspace.sdk.core.json.StrictLong
import com.patternspace.sdk.core.json.StrictULong
import com.patternspace.sdk.core.models.OutputColorPresetMeasurementRange as MeasurementRange
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** Result of `device.info`. */
@Serializable
public data class DeviceInfo(
    val name: String,
    val resolution: Resolution,
    val colorFormat: String,
    val bitDepth: Int,
    val hdrMode: String,
    /** In hertz. */
    val refreshRate: Int,
    val outputRange: String,
)

/**
 * The host paused live output because the panel showing it changed: a folded screen, the other panel
 * of a dual-screen device, or a reconfigured display. Reported until a new patch arrives.
 * Both names are open strings.
 */
@Serializable
public data class PanelChangeNotice(val from: String, val to: String)

/** Result of `device.status`. Optional fields are null when the host does not report them. */
@Serializable
public data class DeviceStatus(
    val currentPatternId: String? = null,
    /** Whether PatternSpace JSON is the active source. */
    val sourceActive: Boolean,
    val selectedSource: String? = null,
    val selectedDisplayId: String? = null,
    val displayProfileResolved: Boolean? = null,
    val authRequired: Boolean? = null,
    val connectedClientCount: Int? = null,
    val appVersion: String? = null,
    val buildNumber: String? = null,
    val sdkVersion: String? = null,
    val protocolVersion: String? = null,
    val outputColorPresetId: OutputColorPresetId? = null,
    val selectedMeasurementRange: MeasurementRange? = null,
    val outputColorPresetImplementationStatus: String? = null,
    val edrHeadroomPotential: Double? = null,
    val edrHeadroomCurrent: Double? = null,
    val edrHeadroomReference: Double? = null,
    /** Assumed luminance of EDR 1.0, in nits. */
    val referenceWhiteNits: Double? = null,
    val referenceWhiteNitsSource: String? = null,
    /** Luminance at which the output clips right now, in nits. */
    val clipOnsetNits: Double? = null,
    /** The same point as a normalized PQ signal value. */
    val clipOnsetPQSignal: Double? = null,
    val output: OutputStatus? = null,
    val calibrationLUT: CalibrationLUTStatus? = null,
    /** Null when no panel change is pending. */
    val panelChange: PanelChangeNotice? = null,
)

/** Full device state in `device.statusChanged`. */
@Serializable
public data class DeviceSnapshot(
    val name: String,
    val resolution: Resolution,
    val colorFormat: String,
    val bitDepth: Int,
    val hdrMode: String,
    val refreshRate: Int,
    val outputRange: String,
    val currentPatternId: String? = null,
    val sourceActive: Boolean,
    val output: OutputStatus? = null,
    val calibrationLUT: CalibrationLUTStatus? = null,
    val panelChange: PanelChangeNotice? = null,
)

/** Parameters of `connectionReady`, the first message a client receives. */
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
    val currentPatternId: String? = null,
    val sourceActive: Boolean,
    val authenticated: Boolean,
    val output: OutputStatus? = null,
)
