package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.JSONValue
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CoreModelsTest {
    @Test fun bitDepthEncodesAsRawInteger() {
        assertEquals("10", JSONValue.json.encodeToString(BitDepth.TEN))
    }

    @Test fun displaySchemasEncodeSwiftFieldNames() {
        val entry = DisplayEntry(
            id = "display-1",
            name = "Studio",
            selected = true,
            connection = DisplayConnectionKind.BUILT_IN,
            resolution = Resolution(1920, 1080),
            refreshRate = null,
            colorSpaceName = "P3",
            cgColorSpaceName = null,
            maximumPotentialEDR = 4.0,
            maximumCurrentEDR = 2.0,
            peakWhite = 1.0,
            effectivePeakWhite = 1.0,
            peakWhiteRange = PeakWhiteRange(maximum = 4.0),
            supportsPeakWhiteControl = true,
        )

        val json = JSONValue.json.encodeToString(entry)

        assertFalse(json.contains("built_in"))
        assertEquals("builtIn", JSONValue.parse(json).objectValue?.get("connection")?.stringValue)
        assertEquals(0.25, entry.peakWhiteRange.minimum, 0.0)
    }

    @Test fun displayEntryDecodesColorManagementFieldsAndIgnoresUnknownKeys() {
        val json = """
            {
              "id":"display-1",
              "name":"Studio",
              "selected":true,
              "connection":"builtIn",
              "resolution":{"width":1920,"height":1080},
              "refreshRate":60,
              "colorSpaceName":"Display P3",
              "cgColorSpaceName":"kCGColorSpaceDisplayP3",
              "maximumPotentialEDR":4.0,
              "maximumCurrentEDR":2.0,
              "peakWhite":1.0,
              "effectivePeakWhite":1.0,
              "peakWhiteRange":{"minimum":0.25,"maximum":4.0},
              "supportsPeakWhiteControl":true,
              "colorManagementMode":"deviceNative",
              "supportedColorManagementModes":["deviceNative","managedDisplayP3"],
              "colorManagementImplementationStatus":"native",
              "colorManagementScope":"host",
              "displayProfileResolved":true,
              "outputColorPresetId":"hdrP3D65PQ",
              "supportedOutputColorPresetIds":["deviceNative","hdrP3D65PQ","vendor.futurePQ"],
              "outputColorPresetImplementationStatus":"pqST2084",
              "futureField":"ignored"
            }
        """.trimIndent()

        val entry = JSONValue.json.decodeFromString<DisplayEntry>(json)

        assertEquals(ColorManagementMode.deviceNative, entry.colorManagementMode)
        assertEquals(listOf(ColorManagementMode.deviceNative, ColorManagementMode.managedDisplayP3), entry.supportedColorManagementModes)
        assertEquals(ColorManagementImplementationStatus.native, entry.colorManagementImplementationStatus)
        assertEquals(ColorManagementScope.host, entry.colorManagementScope)
        assertEquals(true, entry.displayProfileResolved)
        assertEquals(OutputColorPresetId.hdrP3D65PQ, entry.outputColorPresetId)
        assertEquals(
            listOf(
                OutputColorPresetId.deviceNative,
                OutputColorPresetId.hdrP3D65PQ,
                OutputColorPresetId("vendor.futurePQ"),
            ),
            entry.supportedOutputColorPresetIds,
        )
        assertEquals("pqST2084", entry.outputColorPresetImplementationStatus)
    }

    @Test fun outputColorPresetIdPreservesUnknownRawValues() {
        val presetId = OutputColorPresetId("vendor.futurePQ")

        assertEquals("\"vendor.futurePQ\"", JSONValue.json.encodeToString(presetId))
        assertEquals(presetId, JSONValue.json.decodeFromString<OutputColorPresetId>("\"vendor.futurePQ\""))
    }

    @Test fun connectionReadyDoesNotContainConnectedClients() {
        val ready = ConnectionReadyParams(
            protocolVersion = "1.0",
            name = "Android PatternSpace",
            resolution = Resolution(3840, 2160),
            colorFormat = "RGB",
            bitDepth = 10,
            hdrMode = "SDR",
            refreshRate = 60,
            outputRange = "Full",
            currentPatternId = null,
            sourceActive = true,
            authenticated = true,
        )

        assertFalse(JSONValue.json.encodeToString(ready).contains("connectedClients"))
    }
}
