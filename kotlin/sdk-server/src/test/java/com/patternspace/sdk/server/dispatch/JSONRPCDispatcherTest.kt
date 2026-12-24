package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.AppMetadata
import com.patternspace.sdk.core.models.CapabilitiesResult
import com.patternspace.sdk.core.models.CapabilityFeatures
import com.patternspace.sdk.core.models.ColorInputEncoding
import com.patternspace.sdk.core.models.ColorManagementImplementationStatus
import com.patternspace.sdk.core.models.ColorManagementMode
import com.patternspace.sdk.core.models.ColorManagementModeEntry
import com.patternspace.sdk.core.models.ColorManagementModeList
import com.patternspace.sdk.core.models.ColorManagementScope
import com.patternspace.sdk.core.models.DeviceInfo
import com.patternspace.sdk.core.models.DeviceStatus
import com.patternspace.sdk.core.models.DisplayConnectionKind
import com.patternspace.sdk.core.models.DisplayEntry
import com.patternspace.sdk.core.models.DisplayListResult
import com.patternspace.sdk.core.models.OutputColorPreset
import com.patternspace.sdk.core.models.OutputColorPresetId
import com.patternspace.sdk.core.models.OutputColorPresetList
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatternInfo
import com.patternspace.sdk.core.models.PeakWhiteRange
import com.patternspace.sdk.core.models.PlatformName
import com.patternspace.sdk.core.models.Resolution
import com.patternspace.sdk.core.models.SetColorManagementModeParams
import com.patternspace.sdk.core.models.SetColorManagementModeResult
import com.patternspace.sdk.core.models.SetOutputColorPresetParams
import com.patternspace.sdk.core.models.SetOutputColorPresetResult
import com.patternspace.sdk.core.models.SetPeakWhiteParams
import com.patternspace.sdk.server.PatternSpaceServerDelegate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class JSONRPCDispatcherTest {
    private fun request(method: String, params: String = "{}"): ByteArray =
        """{"jsonrpc":"2.0","id":"1","method":"$method","params":$params}""".encodeToByteArray()

    private fun response(bytes: ByteArray): Map<String, JSONValue> = JSONValue.parse(bytes).objectValue!!

    @Test fun patternDisplayCallsDelegate() = runTest {
        val mock = MockDelegate()
        val obj = response(JSONRPCDispatcher(mock).dispatch(request("pattern.display", """{"patternId":"Color-One-Red"}""")))
        assertNotNull(obj["result"])
        assertEquals("Color-One-Red", mock.displayedPatternId)
    }

    @Test fun patternDisplayReturnsErrorWhenSourceInactive() = runTest {
        val mock = MockDelegate().also { it.active = false }
        val obj = response(JSONRPCDispatcher(mock).dispatch(request("pattern.display", """{"patternId":"Color-One-Red"}""")))
        assertEquals(-32005, obj["error"]?.objectValue?.get("code")?.intValue)
    }

    @Test fun displayColorWithSizeMapsToCenteredPatch() = runTest {
        val mock = MockDelegate()
        val obj = response(
            JSONRPCDispatcher(mock).dispatch(
                request("pattern.displayColor", """{"r":1.0,"g":0.0,"b":0.0,"bitDepth":10,"size":10}"""),
            ),
        )

        assertNotNull(obj["result"])
        val patch = mock.displayedPatch!!
        assertEquals(PSColor(0.0, 0.0, 0.0), patch.background)
        assertEquals(1, patch.rectangles.size)
        assertEquals(0.341886, patch.rectangles[0].x, 0.0001)
        assertEquals(BitDepth.TEN, patch.bitDepth)
    }

    @Test fun displayRectangleIsNoLongerSupported() = runTest {
        val obj = response(JSONRPCDispatcher(MockDelegate()).dispatch(request("pattern.displayRectangle")))
        assertEquals(-32601, obj["error"]?.objectValue?.get("code")?.intValue)
    }

    @Test fun invalidJsonReturnsParseErrorWithNullId() = runTest {
        val obj = response(JSONRPCDispatcher(MockDelegate()).dispatch("not json".encodeToByteArray()))
        assertEquals(-32700, obj["error"]?.objectValue?.get("code")?.intValue)
        assertEquals(JSONValue.Null, obj["id"])
    }

    @Test fun batchRequestReturnsInvalidRequestWithNullId() = runTest {
        val obj = response(JSONRPCDispatcher(MockDelegate()).dispatch("[{}]".encodeToByteArray()))
        assertEquals(-32600, obj["error"]?.objectValue?.get("code")?.intValue)
        assertEquals(JSONValue.Null, obj["id"])
    }

    @Test fun patternListAlwaysSucceedsWithInactiveSource() = runTest {
        val mock = MockDelegate().also { it.active = false }
        val obj = response(JSONRPCDispatcher(mock).dispatch(request("pattern.list")))
        assertNotNull(obj["result"])
    }

    @Test fun peakWhiteDelegateErrorCarriesStructuredData() = runTest {
        val mock = MockDelegate().also { it.peakWhiteError = true }
        val obj = response(
            JSONRPCDispatcher(mock).dispatch(
                request("display.setPeakWhite", """{"displayId":"x","peakWhite":10.0}"""),
            ),
        )
        assertEquals(-32008, obj["error"]?.objectValue?.get("code")?.intValue)
        assertEquals("x", obj["error"]?.objectValue?.get("data")?.objectValue?.get("displayId")?.stringValue)
    }

    @Test fun capabilitiesListDispatchesManifest() = runTest {
        val obj = response(JSONRPCDispatcher(MockDelegate()).dispatch(request("capabilities.list")))
        val result = obj["result"]?.objectValue!!

        assertEquals("1.1", result["protocolVersion"]?.stringValue)
        assertEquals(true, result["features"]?.objectValue?.get("colorManagementModes")?.boolValue)
        assertEquals("list", result["namespaces"]?.objectValue?.get("capabilities")?.arrayValue?.first()?.stringValue)
    }

    @Test fun displayListColorManagementModesDispatches() = runTest {
        val obj = response(
            JSONRPCDispatcher(MockDelegate()).dispatch(
                request("display.listColorManagementModes", """{"displayId":"display-1"}"""),
            ),
        )
        val result = obj["result"]?.objectValue!!

        assertEquals("display-1", result["displayId"]?.stringValue)
        assertEquals("deviceNative", result["selectedMode"]?.stringValue)
        assertEquals("host", result["scope"]?.stringValue)
        assertEquals("deviceNative", result["modes"]?.arrayValue?.first()?.objectValue?.get("id")?.stringValue)
    }

    @Test fun displaySetColorManagementModeDispatches() = runTest {
        val mock = MockDelegate()
        val obj = response(
            JSONRPCDispatcher(mock).dispatch(
                request("display.setColorManagementMode", """{"displayId":"display-1","mode":"managedDisplayP3"}"""),
            ),
        )
        val result = obj["result"]?.objectValue!!

        assertEquals(SetColorManagementModeParams("display-1", ColorManagementMode.managedDisplayP3), mock.colorManagementParams)
        assertEquals("host", result["scope"]?.stringValue)
        assertEquals("display-1", result["selectedDisplayId"]?.stringValue)
        assertEquals("managedDisplayP3", result["display"]?.objectValue?.get("colorManagementMode")?.stringValue)
    }

    @Test fun displaySetColorManagementRejectsUnknownModeAsInvalidParams() = runTest {
        val obj = response(
            JSONRPCDispatcher(MockDelegate()).dispatch(
                request("display.setColorManagementMode", """{"displayId":"display-1","mode":"bt709BT1886"}"""),
            ),
        )

        assertEquals(-32602, obj["error"]?.objectValue?.get("code")?.intValue)
    }

    @Test fun displayListOutputColorPresetsDispatches() = runTest {
        val obj = response(
            JSONRPCDispatcher(MockDelegate()).dispatch(
                request("display.listOutputColorPresets", """{"displayId":"display-1"}"""),
            ),
        )
        val result = obj["result"]?.objectValue!!

        assertEquals("display-1", result["displayId"]?.stringValue)
        assertEquals("deviceNative", result["selectedPresetId"]?.stringValue)
        assertEquals("host", result["scope"]?.stringValue)
        assertEquals("hdrP3D65PQ", result["presets"]?.arrayValue?.first()?.objectValue?.get("id")?.stringValue)
    }

    @Test fun displaySetOutputColorPresetDispatchesOpenPresetId() = runTest {
        val mock = MockDelegate()
        val obj = response(
            JSONRPCDispatcher(mock).dispatch(
                request("display.setOutputColorPreset", """{"displayId":"display-1","presetId":"vendor.futurePQ"}"""),
            ),
        )
        val result = obj["result"]?.objectValue!!

        assertEquals(SetOutputColorPresetParams("display-1", OutputColorPresetId("vendor.futurePQ")), mock.outputPresetParams)
        assertEquals("host", result["scope"]?.stringValue)
        assertEquals("display-1", result["selectedDisplayId"]?.stringValue)
        assertEquals("vendor.futurePQ", result["display"]?.objectValue?.get("outputColorPresetId")?.stringValue)
        assertEquals(JSONValue.Null, result["display"]?.objectValue?.get("colorManagementMode"))
    }

    private class MockDelegate : PatternSpaceServerDelegate {
        var active = true
        var displayedPatternId: String? = null
        var displayedPatch: PatchParams? = null
        var peakWhiteError = false
        var colorManagementParams: SetColorManagementModeParams? = null
        var outputPresetParams: SetOutputColorPresetParams? = null

        override suspend fun displayPattern(id: String) {
            displayedPatternId = id
        }

        override suspend fun displayColor(color: PSColor, bitDepth: BitDepth) = Unit

        override suspend fun displayPatch(params: PatchParams) {
            displayedPatch = params
        }

        override suspend fun clearDisplay() = Unit

        override suspend fun listPatterns(category: String?, subcategory: String?): List<PatternInfo> =
            listOf(PatternInfo("Color-One-Red", "Red", "Color", "Solid"))

        override suspend fun getPattern(id: String): PatternInfo =
            listPatterns(null, null).firstOrNull { it.id == id }
                ?: throw PSDispatchError(PSErrorCode.PATTERN_NOT_FOUND)

        override suspend fun deviceInfo(): DeviceInfo =
            DeviceInfo("PatternSpace", Resolution(1920, 1080), "RGB", 10, "SDR", 60, "Full")

        override suspend fun deviceStatus(): DeviceStatus = DeviceStatus("Color-One-Red", active)

        override suspend fun capabilities(): CapabilitiesResult = CapabilitiesResult(
            protocolVersion = "1.1",
            app = AppMetadata(name = "PatternSpace", version = "1.1.0", build = "1"),
            sdkVersion = "0.4.1",
            platform = PlatformName.MAC_OS,
            authRequired = true,
            namespaces = mapOf(
                "capabilities" to listOf("list"),
                "display" to listOf(
                    "list",
                    "setPeakWhite",
                    "listColorManagementModes",
                    "setColorManagementMode",
                    "listOutputColorPresets",
                    "setOutputColorPreset",
                ),
            ),
            features = CapabilityFeatures(
                events = true,
                displayInventory = true,
                peakWhiteControl = true,
                colorManagementModes = true,
                outputColorPresets = true,
                measurementRange = false,
                catalogPatterns = true,
                customICCBuilder = false,
                httpBridge = false,
            ),
        )

        override suspend fun listDisplays(): DisplayListResult =
            DisplayListResult(PlatformName.MAC_OS, null, emptyList())

        override suspend fun setPeakWhite(params: SetPeakWhiteParams): DisplayEntry {
            if (peakWhiteError) {
                throw PSDispatchError(
                    PSErrorCode.PEAK_WHITE_OUT_OF_RANGE,
                    data = jsonObjectOf(
                        "displayId" to com.patternspace.sdk.core.json.JSONValue.StringValue(params.displayId),
                        "peakWhite" to com.patternspace.sdk.core.json.JSONValue.DoubleValue(params.peakWhite),
                    ),
                )
            }
            return DisplayEntry(
                id = params.displayId,
                name = "Display",
                selected = true,
                connection = DisplayConnectionKind.BUILT_IN,
                resolution = Resolution(1920, 1080),
                refreshRate = null,
                colorSpaceName = null,
                cgColorSpaceName = null,
                maximumPotentialEDR = 1.0,
                maximumCurrentEDR = 1.0,
                peakWhite = params.peakWhite,
                effectivePeakWhite = params.peakWhite,
                peakWhiteRange = PeakWhiteRange(maximum = 4.0),
                supportsPeakWhiteControl = true,
            )
        }

        override suspend fun listColorManagementModes(displayId: String): ColorManagementModeList =
            ColorManagementModeList(
                displayId = displayId,
                selectedMode = ColorManagementMode.deviceNative,
                scope = ColorManagementScope.host,
                modes = listOf(
                    ColorManagementModeEntry(
                        id = ColorManagementMode.deviceNative,
                        label = "Device Native",
                        layerColorSpace = "Device RGB",
                        inputEncoding = ColorInputEncoding.displayCode,
                        implementationStatus = ColorManagementImplementationStatus.native,
                        supported = true,
                        requiresPro = true,
                        displayProfileResolved = true,
                    ),
                ),
            )

        override suspend fun setColorManagementMode(params: SetColorManagementModeParams): SetColorManagementModeResult {
            colorManagementParams = params
            return SetColorManagementModeResult(
                scope = ColorManagementScope.host,
                selectedDisplayId = params.displayId,
                display = DisplayEntry(
                    id = params.displayId,
                    name = "Display",
                    selected = true,
                    connection = DisplayConnectionKind.BUILT_IN,
                    resolution = Resolution(1920, 1080),
                    refreshRate = null,
                    colorSpaceName = null,
                    cgColorSpaceName = null,
                    maximumPotentialEDR = 1.0,
                    maximumCurrentEDR = 1.0,
                    peakWhite = 1.0,
                    effectivePeakWhite = 1.0,
                    peakWhiteRange = PeakWhiteRange(maximum = 4.0),
                    supportsPeakWhiteControl = true,
                    colorManagementMode = params.mode,
                    supportedColorManagementModes = ColorManagementMode.entries,
                    colorManagementImplementationStatus = ColorManagementImplementationStatus.native,
                    colorManagementScope = ColorManagementScope.host,
                    displayProfileResolved = true,
                ),
            )
        }

        override suspend fun listOutputColorPresets(displayId: String): OutputColorPresetList =
            OutputColorPresetList(
                displayId = displayId,
                selectedPresetId = OutputColorPresetId.deviceNative,
                scope = ColorManagementScope.host,
                presets = listOf(
                    OutputColorPreset(
                        id = OutputColorPresetId.hdrP3D65PQ,
                        label = "HDR PQ (P3-D65)",
                        group = "HDR PQ",
                        dynamicRange = "HDR",
                        gamut = "P3-D65",
                        whitePoint = "D65",
                        transferFunction = "ST2084",
                        measurementRange = "Full",
                        toneMapping = "PQ",
                        implementationStatus = "pqST2084",
                        supported = true,
                        requiresPro = true,
                    ),
                ),
            )

        override suspend fun setOutputColorPreset(params: SetOutputColorPresetParams): SetOutputColorPresetResult {
            outputPresetParams = params
            return SetOutputColorPresetResult(
                scope = ColorManagementScope.host,
                selectedPresetId = params.presetId,
                selectedDisplayId = params.displayId,
                display = DisplayEntry(
                    id = params.displayId,
                    name = "Display",
                    selected = true,
                    connection = DisplayConnectionKind.BUILT_IN,
                    resolution = Resolution(1920, 1080),
                    refreshRate = null,
                    colorSpaceName = null,
                    cgColorSpaceName = null,
                    maximumPotentialEDR = 4.0,
                    maximumCurrentEDR = 1.0,
                    peakWhite = 1.0,
                    effectivePeakWhite = 1.0,
                    peakWhiteRange = PeakWhiteRange(maximum = 4.0),
                    supportsPeakWhiteControl = true,
                    outputColorPresetId = params.presetId,
                    supportedOutputColorPresetIds = listOf(OutputColorPresetId.deviceNative, params.presetId),
                    outputColorPresetImplementationStatus = "pqST2084",
                ),
            )
        }

        override val isSourceActive: Boolean get() = active
    }
}
