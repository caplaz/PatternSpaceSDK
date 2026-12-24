package com.patternspace.sdk.server

import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.BeginLUTUploadParams
import com.patternspace.sdk.core.models.BeginLUTUploadResult
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.CalibrationLUTStatusResult
import com.patternspace.sdk.core.models.CapabilitiesResult
import com.patternspace.sdk.core.models.ColorManagementScope
import com.patternspace.sdk.core.models.CommitLUTUploadParams
import com.patternspace.sdk.core.models.DeviceInfo
import com.patternspace.sdk.core.models.DeviceStatus
import com.patternspace.sdk.core.models.DisplayEntry
import com.patternspace.sdk.core.models.DisplayListResult
import com.patternspace.sdk.core.models.GetOutputColorPresetParams
import com.patternspace.sdk.core.models.GetOutputColorPresetResult
import com.patternspace.sdk.core.models.OutputColorPresetList
import com.patternspace.sdk.core.models.OutputStatus
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatternInfo
import com.patternspace.sdk.core.models.RangeScaling
import com.patternspace.sdk.core.models.SetMeasurementRangeParams
import com.patternspace.sdk.core.models.SetMeasurementRangeResult
import com.patternspace.sdk.core.models.SetOutputColorPresetParams
import com.patternspace.sdk.core.models.SetOutputColorPresetResult
import com.patternspace.sdk.core.models.SetPeakWhiteParams
import com.patternspace.sdk.core.models.SignalProbeParams
import com.patternspace.sdk.core.models.SignalSnapshotResponse
import com.patternspace.sdk.core.models.UploadLUTChunkParams
import com.patternspace.sdk.core.models.UploadLUTChunkResult

/**
 * The host app behind a [PatternSpaceServer]. It receives requests that were already validated.
 *
 * Requests of one connection start in the order they were sent, and the next one starts when this
 * one suspends or returns. So take your place in the queue before you suspend for the first time,
 * and do not block: only waiting for the outcome runs side by side with other requests.
 *
 * Throw [PSDispatchError] to answer with an error. Any other exception becomes `INTERNAL_ERROR`.
 */
public interface PatternSpaceServerDelegate {
    /** Whether PatternSpace JSON is the selected source. */
    public val isSourceActive: Boolean

    // Output. Called only while isSourceActive is true. See OutputRequestContext.

    public suspend fun displayPattern(id: String, context: OutputRequestContext)

    /** Fills the output with one color. */
    public suspend fun displayColor(color: PSColor, bitDepth: BitDepth, context: OutputRequestContext)

    public suspend fun displayPatch(params: PatchParams, context: OutputRequestContext)

    /** Clears the pattern a client showed. */
    public suspend fun clearDisplay(context: OutputRequestContext)

    /**
     * Blanks the output (`output.blank`). Return when the blank is confirmed, or with the current
     * status when something replaced it. Throw `OUTPUT_NOT_CONFIRMED` when it failed or the state of
     * the output is unknown. A host that cannot blank throws `METHOD_NOT_FOUND` and leaves
     * [CapabilitiesResult.outputBlank] out.
     */
    public suspend fun blankOutput(context: OutputRequestContext): OutputStatus

    /** Ends a pending or active blank (`output.resume`). Errors are those of [blankOutput]. */
    public suspend fun resumeOutput(context: OutputRequestContext): OutputStatus

    // Reads. Always called.

    public suspend fun listPatterns(category: String?, subcategory: String?): List<PatternInfo>
    public suspend fun getPattern(id: String): PatternInfo
    public suspend fun deviceInfo(): DeviceInfo
    public suspend fun deviceStatus(): DeviceStatus

    /** What this host can do. [PatternSpaceServer.routeManifest] lists the methods the SDK routes. */
    public suspend fun capabilities(): CapabilitiesResult
    public suspend fun listDisplays(): DisplayListResult

    // Display settings. Called whether or not the source is active.

    /** Returns the display after the change. */
    public suspend fun setPeakWhite(params: SetPeakWhiteParams): DisplayEntry

    public suspend fun listOutputColorPresets(displayId: String): OutputColorPresetList =
        OutputColorPresetList(displayId, scope = ColorManagementScope.host, catalogRevision = "unsupported", presets = emptyList())

    /**
     * Returns the configuration of any preset the host knows, also when the display does not support
     * it. Throw `OUTPUT_COLOR_PRESET_UNSUPPORTED` only for an ID the host does not know.
     */
    public suspend fun getOutputColorPreset(params: GetOutputColorPresetParams): GetOutputColorPresetResult =
        throw presetUnsupported("requestedPresetId", params.presetId.rawValue, "supportedPresetIds", "unknownPreset")

    public suspend fun setOutputColorPreset(params: SetOutputColorPresetParams): SetOutputColorPresetResult =
        throw presetUnsupported("requestedPresetId", params.presetId.rawValue, "supportedPresetIds", "unsupportedPlatform")

    public suspend fun setMeasurementRange(params: SetMeasurementRangeParams): SetMeasurementRangeResult =
        throw presetUnsupported(
            "requestedMeasurementRange", params.measurementRange.rawValue, "supportedMeasurementRanges", "unsupportedPlatform",
        )

    // Range scaling

    /**
     * Whether the host honors `rangeScaling: "none"` on every output it can select. If so, apply
     * [PatchParams.rangeScaling] in [displayPatch] and [displayProbe], and override the
     * [displayColor] that takes it.
     */
    public val supportsRangeScalingControl: Boolean get() = false

    /** A host without range scaling refuses an unscaled request here too, so it never scales silently. */
    public suspend fun displayColor(
        color: PSColor,
        bitDepth: BitDepth,
        rangeScaling: RangeScaling?,
        context: OutputRequestContext,
    ) {
        if (rangeScaling == RangeScaling.UNSCALED) throw rangeScalingUnsupported()
        displayColor(color, bitDepth, context)
    }

    // Calibration LUT upload. Needs no active source. The host keeps one upload per context.clientID.

    /** Answers `cached = true` when the host already holds the payload with that hash. */
    public suspend fun beginLUTUpload(params: BeginLUTUploadParams, context: OutputRequestContext): BeginLUTUploadResult =
        throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)

    public suspend fun uploadLUTChunk(params: UploadLUTChunkParams, context: OutputRequestContext): UploadLUTChunkResult =
        throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)

    public suspend fun commitLUTUpload(params: CommitLUTUploadParams, context: OutputRequestContext): CalibrationLUTStatusResult =
        throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)

    /** Removes the active calibration LUT. */
    public suspend fun clearLUT(context: OutputRequestContext): CalibrationLUTStatusResult =
        throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)

    // Signal evidence

    public val supportsSignalSnapshot: Boolean get() = false
    public val supportsSignalProbe: Boolean get() = false

    /** Evidence, with an authorization for this connection when it may probe. Changes nothing. */
    public suspend fun signalSnapshot(context: OutputRequestContext): SignalSnapshotResponse =
        throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)

    /**
     * Shows a patch only if the connection, guard and host state still match, checked in one step
     * with accepting the output. Throw `DISPLAY_ERROR` for an outdated state and `NOT_AUTHORIZED`
     * for another connection. Never fall back to [displayPatch] before that check.
     */
    public suspend fun displayProbe(params: SignalProbeParams, context: OutputRequestContext): Unit =
        throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)
}

internal fun rangeScalingUnsupported() = PSDispatchError(
    PSErrorCode.INVALID_PARAMS,
    "this host cannot show unscaled values",
    jsonObjectOf("reason" to "rangeScalingUnsupported".jsonString()),
)

private fun presetUnsupported(requestedKey: String, requested: String, supportedKey: String, reason: String) = PSDispatchError(
    PSErrorCode.OUTPUT_COLOR_PRESET_UNSUPPORTED,
    data = jsonObjectOf(
        requestedKey to requested.jsonString(),
        supportedKey to JSONValue.ArrayValue(emptyList()),
        "scope" to ColorManagementScope.host.name.jsonString(),
        "reason" to reason.jsonString(),
    ),
)
