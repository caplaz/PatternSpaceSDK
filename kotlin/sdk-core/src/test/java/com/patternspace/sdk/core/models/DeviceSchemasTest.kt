package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.decode
import com.patternspace.sdk.core.encode
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.roundTrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSchemasTest {
    private val device = """"name":"PS","resolution":{"width":3840,"height":2160},"colorFormat":"RGB",
        "bitDepth":10,"hdrMode":"HDR10","refreshRate":60,"outputRange":"full""""
    private val status = """"currentPatternId":"Color-One-Red","sourceActive":true"""
    private val snapshot = """$device,"currentPatternId":null,"sourceActive":false"""

    @Test fun deviceInfoDecodes() {
        val info = decode<DeviceInfo>("{$device}")
        assertEquals(3840, info.resolution.width)
        assertEquals("RGB", info.colorFormat)
    }

    @Test fun deviceStatusDecodes() {
        val status = decode<DeviceStatus>("{$status}")
        assertEquals("Color-One-Red", status.currentPatternId)
        assertTrue(status.sourceActive)
    }

    @Test fun deviceStatusDecodesRuntimeMetadataAndIgnoresUnknownKeys() {
        val decoded = decode<DeviceStatus>(
            """{$status,"selectedSource":"json","selectedDisplayId":"69734272",
            "colorManagementMode":"deviceNative","colorManagementImplementationStatus":"native",
            "displayProfileResolved":true,"colorManagementScope":"host","authRequired":true,
            "connectedClientCount":1,"appVersion":"1.1.0","buildNumber":"123","sdkVersion":"0.7.4",
            "protocolVersion":"1.4","outputColorPresetId":"hdrBT2020PQ","selectedMeasurementRange":"legal",
            "outputColorPresetImplementationStatus":"native","edrHeadroomPotential":4.0,
            "edrHeadroomCurrent":2.0,"edrHeadroomReference":1.0,"referenceWhiteNits":100.0,
            "referenceWhiteNitsSource":"defaultCalibration100","clipOnsetNits":200.0,
            "clipOnsetPQSignal":0.579,"futureField":"ignored"}""",
        )
        val expected = DeviceStatus(
            currentPatternId = "Color-One-Red", sourceActive = true, selectedSource = "json",
            selectedDisplayId = "69734272", displayProfileResolved = true, authRequired = true,
            connectedClientCount = 1, appVersion = "1.1.0", buildNumber = "123", sdkVersion = "0.7.4",
            protocolVersion = PatternSpaceProtocolMetadata.protocolVersion,
            outputColorPresetId = OutputColorPresetId.hdrBT2020PQ,
            selectedMeasurementRange = OutputColorPresetMeasurementRange.legal,
            outputColorPresetImplementationStatus = "native", edrHeadroomPotential = 4.0,
            edrHeadroomCurrent = 2.0, edrHeadroomReference = 1.0, referenceWhiteNits = 100.0,
            referenceWhiteNitsSource = "defaultCalibration100", clipOnsetNits = 200.0, clipOnsetPQSignal = 0.579,
        )
        assertEquals(expected, decoded)
    }

    @Test fun deviceStatusEncodingOmitsConnectedClients() {
        val encoded = encode(DeviceStatus(currentPatternId = null, sourceActive = true))
        assertFalse("connectedClients" in encoded)
        assertEquals(JSONValue.Bool(true), encoded["sourceActive"])
    }

    @Test fun deviceSnapshotDecodesNullPatternId() {
        val decoded = decode<DeviceSnapshot>("{$snapshot}")
        assertNull(decoded.currentPatternId)
        assertFalse(decoded.sourceActive)
    }

    @Test fun deviceStatusWithoutCalibrationLUTDecodesAsNil() = assertNull(decode<DeviceStatus>("{$status}").calibrationLUT)

    @Test fun deviceStatusCarriesCalibrationLUT() {
        val decoded = decode<DeviceStatus>(
            """{$status,"calibrationLUT":{"state":"active","name":"a.cube","checksum":"ab","blockedReason":null,"sdiOutput":"confirmed"}}""",
        )
        assertEquals(CalibrationLUTStatus("active", "a.cube", "ab", null, "confirmed"), decoded.calibrationLUT)
    }

    @Test fun deviceSnapshotCarriesCalibrationLUT() {
        val decoded = decode<DeviceSnapshot>(
            """{$snapshot,"calibrationLUT":{"state":"blocked","name":"a.cube","checksum":"ab","blockedReason":"needsPro","sdiOutput":null}}""",
        )
        assertEquals(CalibrationLUTStatus("blocked", "a.cube", "ab", "needsPro"), decoded.calibrationLUT)
    }

    @Test fun calibrationLUTRoundTripKeepsTheValues() {
        val lut = CalibrationLUTStatus("blocked", "a.cube", "ab", "needsPro")
        assertEquals(lut, roundTrip(lut))
    }

    @Test fun connectionReadyParamsDecodes() {
        val ready = decode<ConnectionReadyParams>("""{$snapshot,"protocolVersion":"1.0","authenticated":true}""")
        assertEquals("1.0", ready.protocolVersion)
        assertTrue(ready.authenticated)
    }

    @Test fun connectionReadyEncodingOmitsConnectedClients() {
        val ready = decode<ConnectionReadyParams>("""{$snapshot,"protocolVersion":"1.0","authenticated":true}""")
        val encoded = encode(ready)
        assertFalse("connectedClients" in encoded)
        assertEquals(JSONValue.Bool(true), encoded["authenticated"])
    }

    @Test fun oldStatusJSONDecodesWithoutPanelChange() = assertNull(decode<DeviceStatus>("{$status}").panelChange)

    @Test fun deviceStatusCarriesPanelChange() = assertEquals(
        PanelChangeNotice("builtin", "outer"),
        decode<DeviceStatus>("""{$status,"panelChange":{"from":"builtin","to":"outer"}}""").panelChange,
    )

    @Test fun oldDeviceSnapshotDecodesWithoutPanelChange() = assertNull(decode<DeviceSnapshot>("{$snapshot}").panelChange)

    @Test fun deviceSnapshotCarriesPanelChange() = assertEquals(
        PanelChangeNotice("outer", "builtin"),
        decode<DeviceSnapshot>("""{$snapshot,"panelChange":{"from":"outer","to":"builtin"}}""").panelChange,
    )

    @Test fun panelChangeNoticeRoundTripKeepsTheValues() {
        val notice = PanelChangeNotice("builtin", "outer")
        assertEquals(notice, roundTrip(notice))
    }

    @Test fun unknownLUTStateStillDecodes() =
        assertEquals("warming", decode<CalibrationLUTStatus>("""{"state":"warming"}""").state)
}
