package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.decode
import com.patternspace.sdk.core.encode
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.roundTrip
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class DisplaySchemasTest {
    private val entry = """"id":"69734272","name":"Studio Display","selected":true,"connection":"wired",
        "resolution":{"width":5120,"height":2880},"refreshRate":60,"colorSpaceName":"Display P3",
        "cgColorSpaceName":"kCGColorSpaceDisplayP3","maximumPotentialEDR":4.0,"maximumCurrentEDR":2.0,
        "peakWhite":4.0,"effectivePeakWhite":2.0,"peakWhiteRange":{"minimum":0.25,"maximum":4.0},
        "supportsPeakWhiteControl":true"""
    private val deviceNative = """"id":"deviceNative","label":"Device Native","group":"device","family":"device",
        "supported":true,"requiresPro":false,"implementationStatus":"native""""

    private val gamma24 = OutputColorPresetConfig(
        id = OutputColorPresetId.sdrReferenceBT709Gamma24, label = "Reference - BT.709 (gamma 2.4)", group = "hdtv",
        family = OutputColorPresetFamily.sdrReference, gamut = OutputColorPresetGamut.bt709,
        whitePoint = OutputColorPresetWhitePoint.d65, transfer = OutputColorPresetTransfer.gamma24,
        dynamicRange = OutputColorPresetDynamicRange.sdr, toneMapping = OutputColorPresetToneMapping.none,
        inputEncoding = OutputColorPresetInputEncoding.gamma24,
        implementationStatus = OutputColorPresetImplementationStatus.native, supported = true, requiresPro = true,
    )
    private val summary = OutputColorPresetSummary(
        gamma24.id, gamma24.label, gamma24.group, gamma24.family, supported = true, requiresPro = true,
        implementationStatus = gamma24.implementationStatus,
    )

    private fun list(revision: String) =
        OutputColorPresetList("69734272", gamma24.id, ColorManagementScope.host, revision, listOf(summary))

    @Test fun displayEntryDecodesStoredAndEffectivePeakWhite() {
        val decoded = decode<DisplayEntry>("{$entry}")
        assertEquals("69734272", decoded.id)
        assertEquals(DisplayConnectionKind.WIRED, decoded.connection)
        assertEquals(4.0, decoded.peakWhite, 0.0)
        assertEquals(2.0, decoded.effectivePeakWhite, 0.0)
        assertEquals(PeakWhiteRange(maximum = 4.0), decoded.peakWhiteRange)
    }

    @Test fun displayEntryIgnoresLegacyColorManagementFieldsAndUnknownKeys() {
        val decoded = decode<DisplayEntry>(
            """{$entry,"colorManagementMode":"deviceNative","supportedColorManagementModes":["deviceNative","managedSRGB"],
            "colorManagementImplementationStatus":"native","colorManagementScope":"host",
            "displayProfileResolved":true,"futureField":"ignored"}""",
        )
        assertEquals(decode<DisplayEntry>("{$entry}").copy(displayProfileResolved = true), decoded)
    }

    @Test fun outputColorPresetIDPreservesUnknownRawValue() {
        val id = decode<OutputColorPresetId>("\"vendor.customPQ\"")
        assertEquals("vendor.customPQ", id.rawValue)
        assertEquals(JSONValue.StringValue("vendor.customPQ"), JSONValue.encode(id))
    }

    @Test fun outputPresetVocabularyIncludesPlanBSdrConstants() {
        assertEquals("sdrReferenceP3D65Gamma22", OutputColorPresetId.sdrReferenceP3D65Gamma22.rawValue)
        assertEquals("sdrReferenceP3D65Gamma26", OutputColorPresetId.sdrReferenceP3D65Gamma26.rawValue)
        assertEquals("proPhotoROMM", OutputColorPresetTransfer.proPhotoROMM.rawValue)
        assertEquals("proPhotoROMM", OutputColorPresetInputEncoding.proPhotoROMM.rawValue)
    }

    @Test fun outputPresetListUsesLightweightSummariesAndCatalogRevision() {
        val encoded = encode(list("2026-06-16.1"))
        assertEquals("2026-06-16.1", encoded["catalogRevision"]?.stringValue)
        val first = encoded.getValue("presets").arrayValue!!.first().objectValue!!
        assertEquals("sdrReferenceBT709Gamma24", first["id"]?.stringValue)
        assertEquals("sdrReference", first["family"]?.stringValue)
        for (detail in listOf("gamut", "transfer", "inputEncoding")) assertFalse(detail, detail in first)
    }

    @Test fun outputPresetConfigIsSelfDescribingAndOpenStringTyped() {
        val encoded = encode(gamma24)
        val expected = mapOf(
            "family" to "sdrReference", "gamut" to "bt709", "whitePoint" to "d65", "transfer" to "gamma2.4",
            "dynamicRange" to "sdr", "toneMapping" to "none", "inputEncoding" to "gamma2.4",
            "implementationStatus" to "native",
        )
        assertEquals(expected, expected.keys.associateWith { encoded[it]?.stringValue })
        assertFalse("measurementRange" in encoded)
        assertEquals(true, encoded["supported"]?.boolValue)
        assertEquals(true, encoded["requiresPro"]?.boolValue)
    }

    @Test fun getOutputPresetResultWrapsFullConfig() {
        val encoded = encode(GetOutputColorPresetResult("69734272", "2026-06-16.1", gamma24))
        assertEquals("69734272", encoded["displayId"]?.stringValue)
        assertEquals("2026-06-16.1", encoded["catalogRevision"]?.stringValue)
        assertEquals(JSONValue.encode(gamma24), encoded["preset"])
    }

    @Test fun catalogRevisionIsOpaqueAndStableAcrossListAndGetShapes() {
        val list = roundTrip(list("opaque-catalog-token"))
        val get = roundTrip(GetOutputColorPresetResult("69734272", "opaque-catalog-token", gamma24))
        assertEquals("opaque-catalog-token", list.catalogRevision)
        assertEquals(list.catalogRevision, get.catalogRevision)
    }

    @Test fun outputPresetListDefaultsMissingCatalogRevisionToEmptyString() {
        val decoded = decode<OutputColorPresetList>(
            """{"displayId":"69734272","selectedPresetId":"deviceNative","scope":"host","presets":[{$deviceNative}]}""",
        )
        assertEquals("", decoded.catalogRevision)
        assertEquals(OutputColorPresetId.deviceNative, decoded.presets.first().id)
    }

    @Test fun getOutputPresetResultDefaultsMissingCatalogRevisionToEmptyString() {
        val decoded = decode<GetOutputColorPresetResult>(
            """{"displayId":"69734272","preset":{$deviceNative,"gamut":"displayNative","whitePoint":"displayNative",
            "transfer":"displayNative","dynamicRange":"sdr","toneMapping":"none","measurementRange":"full","inputEncoding":"displayCode"}}""",
        )
        assertEquals("", decoded.catalogRevision)
        assertEquals(OutputColorPresetId.deviceNative, decoded.preset.id)
    }

    @Test fun outputColorPresetConfigDecodesHDRDiagnosticsAndUnknownFields() {
        val decoded = decode<OutputColorPresetConfig>(
            """{"id":"hdrBT2020PQ","label":"BT.2020 PQ","group":"hdr","family":"hdrReference","dynamicRange":"hdr",
            "gamut":"bt2020","whitePoint":"d65","transfer":"pqSt2084","measurementRange":"full","toneMapping":"none",
            "inputEncoding":"pqSt2084","implementationStatus":"native","supported":true,"requiresPro":true,
            "edrHeadroomRequired":2.0,"edrHeadroomPotential":4.0,"edrHeadroomCurrent":2.0,"edrHeadroomReference":1.0,
            "referenceWhiteNits":100.0,"referenceWhiteNitsSource":"defaultCalibration100","peakLuminanceNits":200.0,
            "clipOnsetNits":200.0,"clipOnsetPQSignal":0.579,"futureField":"ignored"}""",
        )
        assertEquals(OutputColorPresetId.hdrBT2020PQ, decoded.id)
        assertEquals(OutputColorPresetImplementationStatus.native, decoded.implementationStatus)
        assertEquals(200.0, decoded.clipOnsetNits!!, 0.0)
        assertEquals(0.579, decoded.clipOnsetPQSignal!!, 0.0)
    }

    @Test fun displayEntryDecodesOutputPresetFieldsAndIgnoresLegacyModeFields() {
        val decoded = decode<DisplayEntry>(
            """{$entry,"supportedColorManagementModes":["deviceNative","managedSRGB"],"outputColorPresetId":"hdrBT2020PQ",
            "selectedMeasurementRange":"legal","supportedOutputColorPresetIds":["deviceNative","hdrBT2020PQ"],
            "outputColorPresetImplementationStatus":"native"}""",
        )
        assertEquals(OutputColorPresetId.hdrBT2020PQ, decoded.outputColorPresetId)
        assertEquals(OutputColorPresetMeasurementRange.legal, decoded.selectedMeasurementRange)
        assertEquals(listOf(OutputColorPresetId.deviceNative, OutputColorPresetId.hdrBT2020PQ), decoded.supportedOutputColorPresetIds)
        assertEquals("native", decoded.outputColorPresetImplementationStatus)
    }

    @Test fun displayListResultEncodesPlatformAtTopLevel() {
        val display = decode<DisplayEntry>("{$entry}")
        val encoded = encode(DisplayListResult(PlatformName.IOS, "ios-output", listOf(display)))
        assertEquals("iOS", encoded["platform"]?.stringValue)
        assertEquals("ios-output", encoded["selectedDisplayId"]?.stringValue)
        assertEquals(1, encoded["displays"]?.arrayValue?.size)
    }

    @Test fun absoluteMinimumIsProtocolValue() = assertEquals(0.25, PeakWhiteRange.ABSOLUTE_MINIMUM, 0.0)

    @Test fun platformNameRoundTripsTVOS() {
        assertEquals(JSONValue.StringValue("tvOS"), JSONValue.encode(PlatformName.TV_OS))
        assertEquals(PlatformName.TV_OS, decode<PlatformName>("\"tvOS\""))
    }

    @Test fun displayErrorCodesAreStable() {
        assertEquals(-32007, PSErrorCode.DISPLAY_NOT_FOUND.rawValue)
        assertEquals(-32008, PSErrorCode.PEAK_WHITE_OUT_OF_RANGE.rawValue)
        assertEquals(-32009, PSErrorCode.NOT_AUTHORIZED.rawValue)
        assertEquals(-32011, PSErrorCode.DISPLAY_SELECTION_MISMATCH.rawValue)
        assertEquals(-32012, PSErrorCode.OUTPUT_COLOR_PRESET_UNSUPPORTED.rawValue)
    }

    @Test fun knownPlatformsKeepTheirWireForm() {
        val names = listOf(PlatformName.MAC_OS, PlatformName.IOS, PlatformName.TV_OS, PlatformName.ANDROID)
        assertEquals("""["macOS","iOS","tvOS","Android"]""", JSONValue.stringify(JSONValue.encode(names)))
    }

    @Test fun unknownPlatformDecodes() {
        val json = """{"platform":"visionOS","selectedDisplayId":null,"displays":[]}"""
        assertEquals("visionOS", decode<DisplayListResult>(json).platform.rawValue)
        assertThrows(SerializationException::class.java) { decode<List<PlatformName>>("[1]") }
    }
}
