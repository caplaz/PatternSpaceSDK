package com.patternspace.sdk.server

import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.AppMetadata
import com.patternspace.sdk.core.models.CapabilitiesResult
import com.patternspace.sdk.core.models.CapabilityFeatures
import com.patternspace.sdk.core.models.ColorManagementModeList
import com.patternspace.sdk.core.models.ColorManagementScope
import com.patternspace.sdk.core.models.DeviceInfo
import com.patternspace.sdk.core.models.DeviceStatus
import com.patternspace.sdk.core.models.DisplayEntry
import com.patternspace.sdk.core.models.DisplayListResult
import com.patternspace.sdk.core.models.OutputColorPresetList
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatternInfo
import com.patternspace.sdk.core.models.PatternSpaceProtocolMetadata
import com.patternspace.sdk.core.models.PlatformName
import com.patternspace.sdk.core.models.SetColorManagementModeParams
import com.patternspace.sdk.core.models.SetColorManagementModeResult
import com.patternspace.sdk.core.models.SetOutputColorPresetParams
import com.patternspace.sdk.core.models.SetOutputColorPresetResult
import com.patternspace.sdk.core.models.SetPeakWhiteParams

public interface PatternSpaceServerDelegate {
    public suspend fun displayPattern(id: String)
    public suspend fun displayColor(color: PSColor, bitDepth: BitDepth)
    public suspend fun displayPatch(params: PatchParams)
    public suspend fun clearDisplay()
    public suspend fun listPatterns(category: String?, subcategory: String?): List<PatternInfo>
    public suspend fun getPattern(id: String): PatternInfo
    public suspend fun deviceInfo(): DeviceInfo
    public suspend fun deviceStatus(): DeviceStatus
    public suspend fun listDisplays(): DisplayListResult
    public suspend fun setPeakWhite(params: SetPeakWhiteParams): DisplayEntry
    public suspend fun capabilities(): CapabilitiesResult = CapabilitiesResult(
        protocolVersion = PatternSpaceProtocolMetadata.protocolVersion,
        app = AppMetadata(name = "PatternSpace", version = "unknown", build = "unknown"),
        sdkVersion = PatternSpaceProtocolMetadata.sdkVersion,
        platform = PlatformName.IOS,
        authRequired = true,
        namespaces = mapOf(
            "capabilities" to listOf("list"),
            "device" to listOf("info", "status"),
            "display" to listOf(
                "list",
                "setPeakWhite",
                "listColorManagementModes",
                "setColorManagementMode",
                "listOutputColorPresets",
                "setOutputColorPreset",
            ),
            "pattern" to listOf("display", "displayColor", "displayPatch", "clear", "list", "get"),
        ),
        features = CapabilityFeatures(
            events = true,
            displayInventory = true,
            peakWhiteControl = true,
            colorManagementModes = false,
            outputColorPresets = false,
            measurementRange = false,
            catalogPatterns = true,
            customICCBuilder = false,
            httpBridge = false,
        ),
    )

    public suspend fun listColorManagementModes(displayId: String): ColorManagementModeList =
        ColorManagementModeList(displayId = displayId, selectedMode = null, scope = ColorManagementScope.host, modes = emptyList())

    public suspend fun setColorManagementMode(params: SetColorManagementModeParams): SetColorManagementModeResult {
        throw PSDispatchError(
            PSErrorCode.COLOR_MANAGEMENT_MODE_UNSUPPORTED,
            data = jsonObjectOf(
                "requestedMode" to params.mode.name.jsonString(),
                "supportedModes" to JSONValue.ArrayValue(emptyList()),
                "scope" to ColorManagementScope.host.name.jsonString(),
            ),
        )
    }

    public suspend fun listOutputColorPresets(displayId: String): OutputColorPresetList =
        OutputColorPresetList(displayId = displayId, selectedPresetId = null, scope = ColorManagementScope.host, presets = emptyList())

    public suspend fun setOutputColorPreset(params: SetOutputColorPresetParams): SetOutputColorPresetResult {
        throw PSDispatchError(
            PSErrorCode.OUTPUT_COLOR_PRESET_UNSUPPORTED,
            data = jsonObjectOf(
                "requestedPresetId" to params.presetId.rawValue.jsonString(),
                "supportedPresetIds" to JSONValue.ArrayValue(emptyList()),
                "scope" to ColorManagementScope.host.name.jsonString(),
                "reason" to "unsupportedPlatform".jsonString(),
            ),
        )
    }

    public val isSourceActive: Boolean
}
