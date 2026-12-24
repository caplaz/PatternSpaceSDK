package com.patternspace.sdk.client.namespaces

import com.patternspace.sdk.client.PatternSpaceClientError
import com.patternspace.sdk.client.transport.JSONRPCSession
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.CapabilitiesResult
import com.patternspace.sdk.core.models.DeviceInfo
import com.patternspace.sdk.core.models.DeviceStatus
import com.patternspace.sdk.core.models.DisplayEntry
import com.patternspace.sdk.core.models.DisplayListResult
import com.patternspace.sdk.core.models.GetOutputColorPresetParams
import com.patternspace.sdk.core.models.GetOutputColorPresetResult
import com.patternspace.sdk.core.models.OutputColorPresetId
import com.patternspace.sdk.core.models.OutputColorPresetList
import com.patternspace.sdk.core.models.OutputColorPresetMeasurementRange
import com.patternspace.sdk.core.models.OutputStatus
import com.patternspace.sdk.core.models.SetMeasurementRangeParams
import com.patternspace.sdk.core.models.SetMeasurementRangeResult
import com.patternspace.sdk.core.models.SetOutputColorPresetParams
import com.patternspace.sdk.core.models.SetOutputColorPresetResult
import com.patternspace.sdk.core.models.SetPeakWhiteParams
import com.patternspace.sdk.core.models.SignalSnapshotResponse
import kotlinx.serialization.SerializationException

/** `capabilities.*` */
public class CapabilitiesNamespace internal constructor(private val session: JSONRPCSession) {
    /** What the host can do. */
    public suspend fun list(): CapabilitiesResult = session.request("capabilities.list")
}

/** `device.*` */
public class DeviceNamespace internal constructor(private val session: JSONRPCSession) {
    public suspend fun info(): DeviceInfo = session.request("device.info")
    public suspend fun status(): DeviceStatus = session.request("device.status")

    /**
     * Evidence about the signal. Hosts without it answer `METHOD_NOT_FOUND`. Share only
     * [SignalSnapshotResponse.evidence]; the authorization belongs to this connection.
     *
     * @throws com.patternspace.sdk.core.models.SignalSnapshotValidationError
     */
    public suspend fun signalSnapshot(): SignalSnapshotResponse {
        val result = JSONValue.stringify(session.call("device.signalSnapshot")).encodeToByteArray()
        return try {
            SignalSnapshotResponse.decodeValidated(result)
        } catch (error: SerializationException) {
            throw PatternSpaceClientError.InvalidResponse("device.signalSnapshot: ${error.message}")
        }
    }
}

/** `output.*`. Check [CapabilitiesResult.outputBlank] first; other hosts answer `METHOD_NOT_FOUND`. */
public class OutputNamespace internal constructor(private val session: JSONRPCSession) {
    /**
     * Blanks the output. Returns when the blank is confirmed, or with the current status when
     * something replaced it. Fails with `OUTPUT_NOT_CONFIRMED` when the output is in doubt.
     */
    public suspend fun blank(): OutputStatus = session.request("output.blank")

    /** Ends a pending or active blank. Does nothing when there is none. */
    public suspend fun resume(): OutputStatus = session.request("output.resume")
}

/** `display.*` */
public class DisplayNamespace internal constructor(private val session: JSONRPCSession) {
    public suspend fun list(): DisplayListResult = session.request("display.list")

    /**
     * @param peakWhite EDR value within the display's `peakWhiteRange`
     * @return the display after the change
     */
    public suspend fun setPeakWhite(displayId: String, peakWhite: Double): DisplayEntry =
        session.request("display.setPeakWhite", JSONValue.encode(SetPeakWhiteParams(displayId, peakWhite)))

    public suspend fun listOutputColorPresets(displayId: String): OutputColorPresetList =
        session.request("display.listOutputColorPresets", jsonObjectOf("displayId" to displayId.jsonString()))

    /** The full configuration of a preset. */
    public suspend fun getOutputColorPreset(displayId: String, presetId: OutputColorPresetId): GetOutputColorPresetResult =
        session.request("display.getOutputColorPreset", JSONValue.encode(GetOutputColorPresetParams(displayId, presetId)))

    /** Applies to the whole host. */
    public suspend fun setOutputColorPreset(displayId: String, presetId: OutputColorPresetId): SetOutputColorPresetResult =
        session.request("display.setOutputColorPreset", JSONValue.encode(SetOutputColorPresetParams(displayId, presetId)))

    /** Applies to the whole host. */
    public suspend fun setMeasurementRange(
        displayId: String,
        measurementRange: OutputColorPresetMeasurementRange,
    ): SetMeasurementRangeResult =
        session.request("display.setMeasurementRange", JSONValue.encode(SetMeasurementRangeParams(displayId, measurementRange)))
}
