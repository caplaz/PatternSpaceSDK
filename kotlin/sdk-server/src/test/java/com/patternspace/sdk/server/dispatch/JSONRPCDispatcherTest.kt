package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.GetOutputColorPresetParams
import com.patternspace.sdk.core.models.OutputColorPresetId
import com.patternspace.sdk.core.models.OutputColorPresetImplementationStatus
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.SetPeakWhiteParams
import com.patternspace.sdk.server.MinimalDelegate
import com.patternspace.sdk.server.MockDelegate
import com.patternspace.sdk.server.PatternSpaceServer
import com.patternspace.sdk.server.dispatch
import com.patternspace.sdk.server.errorCode
import com.patternspace.sdk.server.errorReason
import com.patternspace.sdk.server.get
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JSONRPCDispatcherTest {
    private val mock = MockDelegate()
    private val inactive = MockDelegate().also { it.isSourceActive = false }

    private fun assertSucceeds(answer: JSONValue) = assertNotNull(answer.toString(), answer["result"])

    @Test fun patternDisplayCallsDelegate() {
        assertSucceeds(dispatch(mock, "pattern.display", """{"patternId":"Color-One-Red"}"""))
        assertEquals("Color-One-Red", mock.displayedPatternId)
    }

    @Test fun patternDisplayReturnsErrorWhenSourceInactive() =
        assertEquals(-32005, dispatch(inactive, "pattern.display", """{"patternId":"Color-One-Red"}""").errorCode)

    @Test fun displayColorValidatesRange() =
        assertEquals(-32602, dispatch(mock, "pattern.displayColor", """{"r":2.0,"g":0.0,"b":0.0,"bitDepth":10}""").errorCode)

    @Test fun displayColorWithSizeMapsToCenteredPatch() {
        assertSucceeds(dispatch(mock, "pattern.displayColor", """{"r":1.0,"g":0.0,"b":0.0,"bitDepth":10,"size":10}"""))
        val patch = mock.displayedPatch!!
        assertEquals(PSColor(0.0, 0.0, 0.0), patch.background)
        val rectangle = patch.rectangles.single()
        assertEquals(PSColor(1.0, 0.0, 0.0), rectangle.color)
        assertEquals(0.341886, rectangle.x, 0.0001)
        assertEquals(0.316227, rectangle.width, 0.0001)
        assertEquals(BitDepth.TEN, patch.bitDepth)
    }

    @Test fun displayPatchCallsDelegateWithMultipleRectangles() {
        val rectangles = """[{"color":{"r":1.0,"g":0.0,"b":0.0},"x":0.0,"y":0.0,"width":0.5,"height":0.5},
            {"color":{"r":0.0,"g":1.0,"b":0.0},"x":0.5,"y":0.5,"width":0.5,"height":0.5}]"""
        assertSucceeds(
            dispatch(mock, "pattern.displayPatch", """{"background":{"r":0.0,"g":0.0,"b":0.0},"rectangles":$rectangles,"bitDepth":10}"""),
        )
        val patch = mock.displayedPatch!!
        assertEquals(2, patch.rectangles.size)
        assertEquals(PSColor(0.0, 1.0, 0.0), patch.rectangles[1].color)
        assertEquals(0.5, patch.rectangles[1].x, 0.0)
    }

    @Test fun displayPatchRejectsEmptyRectangleList() = assertEquals(
        -32602,
        dispatch(mock, "pattern.displayPatch", """{"background":{"r":0.0,"g":0.0,"b":0.0},"rectangles":[],"bitDepth":10}""").errorCode,
    )

    @Test fun displayRectangleIsNoLongerSupported() = assertEquals(-32601, dispatch(mock, "pattern.displayRectangle").errorCode)
    @Test fun unknownMethodReturnsMethodNotFound() = assertEquals(-32601, dispatch(mock, "nonexistent.method").errorCode)
    @Test fun rpcNamespaceReturnsMethodNotFound() = assertEquals(-32601, dispatch(mock, "rpc.discover").errorCode)

    private fun assertRefused(code: Int, id: JSONValue, message: String) {
        val answer = dispatch(mock, message.encodeToByteArray())
        assertEquals(code, answer.errorCode)
        assertEquals(id, answer["id"])
    }

    @Test fun invalidJSONReturnsParseError() = assertRefused(-32700, JSONValue.Null, "not json")
    @Test fun batchRequestReturnsInvalidRequest() = assertRefused(-32600, JSONValue.Null, "[{}]")

    @Test fun missingIdReturnsInvalidRequest() =
        assertRefused(-32600, JSONValue.Null, """{"jsonrpc":"2.0","method":"pattern.clear","params":{}}""")

    @Test fun nullIdReturnsInvalidRequest() =
        assertRefused(-32600, JSONValue.Null, """{"jsonrpc":"2.0","id":null,"method":"pattern.clear","params":{}}""")

    @Test fun wrongJsonrpcVersionReturnsInvalidRequest() =
        assertRefused(-32600, JSONValue.StringValue("1"), """{"jsonrpc":"1.0","id":"1","method":"device.info","params":{}}""")

    @Test fun patternListAlwaysSucceedsWithInactiveSource() = assertSucceeds(dispatch(inactive, "pattern.list"))

    @Test fun deviceInfoAlwaysSucceeds() =
        assertEquals("Test", dispatch(inactive, "device.info")["result"]["name"]?.stringValue)

    @Test fun clearCallsDelegate() {
        assertSucceeds(dispatch(mock, "pattern.clear"))
        assertEquals(1, mock.contexts("clear").size)
    }

    @Test fun patternGetReturnsNotFoundError() =
        assertEquals(-32002, dispatch(mock, "pattern.get", """{"patternId":"unknown"}""").errorCode)

    // Displays

    @Test fun displayListAlwaysSucceedsWithInactiveSource() {
        val result = dispatch(inactive, "display.list")["result"]
        assertEquals("macOS", result["platform"]?.stringValue)
        assertEquals("69734272", result["selectedDisplayId"]?.stringValue)
    }

    @Test fun displaySetPeakWhiteDoesNotRequireActiveSource() {
        val result = dispatch(inactive, "display.setPeakWhite", """{"displayId":"69734272","peakWhite":3.0}""")["result"]
        assertEquals("69734272", result["id"]?.stringValue)
        assertEquals(3.0, result["peakWhite"]?.numberValue)
        assertEquals(listOf(SetPeakWhiteParams("69734272", 3.0)), inactive.setPeakWhiteCalls)
    }

    @Test fun displaySetPeakWhiteRejectsMissingDisplayId() =
        assertEquals(-32602, dispatch(mock, "display.setPeakWhite", """{"peakWhite":3.0}""").errorCode)

    @Test fun displaySetPeakWhiteRejectsNonFiniteValue() =
        assertEquals(-32602, dispatch(mock, "display.setPeakWhite", """{"displayId":"69734272","peakWhite":"NaN"}""").errorCode)

    @Test fun displaySetPeakWhiteReturnsRangeErrorData() {
        val answer = dispatch(mock, "display.setPeakWhite", """{"displayId":"69734272","peakWhite":12.0}""")
        assertEquals(-32008, answer.errorCode)
        val data = answer["error"]["data"]
        assertEquals("69734272", data["displayId"]?.stringValue)
        assertEquals(listOf(12.0, 0.25, 4.0), listOf("peakWhite", "minimum", "maximum").map { data[it]?.numberValue })
    }

    @Test fun capabilitiesListReturnsManifestPreAuthDiscovery() {
        val result = dispatch(mock, "capabilities.list")["result"]
        assertEquals(true, result["authRequired"]?.boolValue)
        assertEquals(listOf(JSONValue.StringValue("list")), result["namespaces"]["capabilities"]?.arrayValue)
    }

    @Test fun displayListColorManagementModesIsRemoved() =
        assertEquals(-32601, dispatch(inactive, "display.listColorManagementModes", """{"displayId":"69734272"}""").errorCode)

    @Test fun displaySetColorManagementModeIsRemoved() = assertEquals(
        -32601,
        dispatch(inactive, "display.setColorManagementMode", """{"displayId":"69734272","mode":"managedDisplayP3"}""").errorCode,
    )

    @Test fun routeManifestIncludesOutputColorPresetRoutes() {
        val display = PatternSpaceServer.routeManifest.getValue("display")
        assertTrue(display.containsAll(listOf("listOutputColorPresets", "getOutputColorPreset", "setOutputColorPreset")))
        assertFalse("listColorManagementModes" in display || "setColorManagementMode" in display)
    }

    @Test fun routeManifestListsNewMethods() = assertEquals(
        listOf("beginLUTUpload", "clearLUT", "commitLUTUpload", "uploadLUTChunk"),
        PatternSpaceServer.routeManifest["calibration"]?.sorted(),
    )

    @Test fun displayListOutputColorPresetsDispatchesOpenStringIDs() {
        val result = dispatch(mock, "display.listOutputColorPresets", """{"displayId":"69734272"}""")["result"]
        assertEquals("hdrBT2020PQ", result["selectedPresetId"]?.stringValue)
        assertEquals("test-catalog", result["catalogRevision"]?.stringValue)
        val preset = result["presets"]?.arrayValue?.first()
        assertEquals("hdrBT2020PQ", preset["id"]?.stringValue)
        assertNull(preset["gamut"])
    }

    private fun getPreset(id: String) =
        dispatch(mock, "display.getOutputColorPreset", """{"displayId":"69734272","presetId":"$id"}""")

    @Test fun displayGetOutputColorPresetReturnsFullKnownPresetConfig() {
        val result = getPreset("hdrBT2020PQ")["result"]
        assertEquals("69734272", result["displayId"]?.stringValue)
        assertEquals("test-catalog", result["catalogRevision"]?.stringValue)
        val preset = result["preset"]
        assertEquals(listOf("hdrBT2020PQ", "bt2020", "pqSt2084"), listOf("id", "gamut", "inputEncoding").map { preset[it]?.stringValue })
        assertEquals(listOf(GetOutputColorPresetParams("69734272", OutputColorPresetId.hdrBT2020PQ)), mock.getOutputColorPresetCalls)
    }

    @Test fun displayGetOutputColorPresetReturnsKnownUnsupportedPresetConfig() {
        mock.outputPresetConfig = com.patternspace.sdk.server.presetConfig(
            supported = false, OutputColorPresetImplementationStatus("insufficientHeadroom"), "insufficientHeadroom",
        )
        val preset = getPreset("hdrBT2020PQ")["result"]["preset"]
        assertEquals("hdrBT2020PQ", preset["id"]?.stringValue)
        assertEquals(false, preset["supported"]?.boolValue)
        assertEquals("insufficientHeadroom", preset["implementationStatus"]?.stringValue)
        assertEquals("insufficientHeadroom", preset["unsupportedReason"]?.stringValue)
    }

    @Test fun displayGetOutputColorPresetRejectsUnknownPresetOnly() {
        mock.unknownOutputPresetIds += OutputColorPresetId("vendor.unknown")
        val answer = getPreset("vendor.unknown")
        assertEquals(PSErrorCode.OUTPUT_COLOR_PRESET_UNSUPPORTED.rawValue, answer.errorCode)
        assertEquals("vendor.unknown", answer["error"]["data"]["requestedPresetId"]?.stringValue)
        assertEquals("unknownPreset", answer.errorReason)
    }

    @Test fun displaySetOutputColorPresetDispatchesUnknownStringToDelegate() {
        assertSucceeds(dispatch(mock, "display.setOutputColorPreset", """{"displayId":"69734272","presetId":"vendor.future"}"""))
        assertEquals("vendor.future", mock.setOutputColorPresetCalls.single().presetId.rawValue)
    }

    @Test fun displaySetMeasurementRangeDispatchesOpenStringToDelegate() {
        val answer = dispatch(mock, "display.setMeasurementRange", """{"displayId":"69734272","measurementRange":"vendor.future"}""")
        assertEquals("vendor.future", answer["result"]["selectedMeasurementRange"]?.stringValue)
        assertEquals("vendor.future", mock.setMeasurementRangeCalls.single().measurementRange.rawValue)
    }

    @Test fun displaySetMeasurementRangeRequiresNonEmptyFields() {
        for (params in listOf("""{"measurementRange":"legal"}""", """{"displayId":"69734272"}""")) {
            assertEquals(-32602, dispatch(mock, "display.setMeasurementRange", params).errorCode)
        }
    }

    @Test fun routeManifestMethodsDispatchWithoutMethodNotFound() {
        val optional = setOf(JSONRPCRoute.DEVICE_SIGNAL_SNAPSHOT, JSONRPCRoute.PATTERN_DISPLAY_PROBE)
        for (route in JSONRPCRoute.entries - optional) {
            assertNotEquals(route.method, -32601, dispatch(MockDelegate(), route.method, paramsFor(route)).errorCode)
        }
    }

    private fun paramsFor(route: JSONRPCRoute): String {
        val hash = "a".repeat(64)
        return when (route) {
            JSONRPCRoute.PATTERN_DISPLAY, JSONRPCRoute.PATTERN_GET -> """{"patternId":"Color-One-Red"}"""
            JSONRPCRoute.PATTERN_DISPLAY_COLOR -> """{"r":1.0,"g":0.0,"b":0.0,"bitDepth":10}"""
            JSONRPCRoute.PATTERN_DISPLAY_PATCH -> """{"background":{"r":0.0,"g":0.0,"b":0.0},"rectangles":
                [{"color":{"r":1.0,"g":0.0,"b":0.0},"x":0.0,"y":0.0,"width":1.0,"height":1.0}],"bitDepth":10}"""
            JSONRPCRoute.DISPLAY_SET_PEAK_WHITE -> """{"displayId":"69734272","peakWhite":3.0}"""
            JSONRPCRoute.DISPLAY_LIST_OUTPUT_COLOR_PRESETS -> """{"displayId":"69734272"}"""
            JSONRPCRoute.DISPLAY_GET_OUTPUT_COLOR_PRESET, JSONRPCRoute.DISPLAY_SET_OUTPUT_COLOR_PRESET ->
                """{"displayId":"69734272","presetId":"hdrBT2020PQ"}"""
            JSONRPCRoute.DISPLAY_SET_MEASUREMENT_RANGE -> """{"displayId":"69734272","measurementRange":"legal"}"""
            JSONRPCRoute.CALIBRATION_BEGIN_LUT_UPLOAD -> """{"size":17,"sha256":"$hash"}"""
            JSONRPCRoute.CALIBRATION_UPLOAD_LUT_CHUNK -> """{"uploadId":"upload-1","index":0,"data":"AAAAAAAA"}"""
            JSONRPCRoute.CALIBRATION_COMMIT_LUT_UPLOAD -> """{"uploadId":"upload-1","sha256":"$hash","name":"a.cube","apply":true}"""
            else -> "{}"
        }
    }

    // Kotlin only

    @Test fun displayListErrorOfTheHostIsNotHidden() {
        val host = object : MockDelegate() {
            override suspend fun listDisplays() = error("no display service")
        }
        assertEquals(-32603, dispatch(host, "display.list").errorCode)
    }

    @Test fun defaultRangeRefusalNamesTheReason() {
        val answer = dispatch(MinimalDelegate(), "display.setMeasurementRange", """{"displayId":"1","measurementRange":"full"}""")
        assertEquals(-32012, answer.errorCode)
        assertEquals("unsupportedPlatform", answer.errorReason)
    }
}
