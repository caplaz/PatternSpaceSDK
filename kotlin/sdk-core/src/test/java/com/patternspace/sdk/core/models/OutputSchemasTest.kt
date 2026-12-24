package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.decode
import com.patternspace.sdk.core.encode
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.jsonBool
import com.patternspace.sdk.core.json.jsonInt
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.roundTrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OutputSchemasTest {
    private val epoch = "6F9619FF-8B86-D011-B42D-00C04FC964FF"
    private val blanked = OutputStatus(
        owner = PSOutputOwner.JSON_CLIENT, ownerConnected = true, blankRequester = PSOutputOwner.JSON_CLIENT,
        blanked = PSOutputBlankReason.MANUAL, blankPending = false, idleBlankSeconds = 120, epoch = epoch, revision = 9uL,
    )
    private val device = """"name":"PS","resolution":{"width":3840,"height":2160},"colorFormat":"RGB","bitDepth":10,
        "hdrMode":"HDR10","refreshRate":60,"outputRange":"full","currentPatternId":null,"sourceActive":false"""
    private val oldFeatures = """{"events":true,"displayInventory":true,"peakWhiteControl":true,"outputColorPresets":true,
        "measurementRange":true,"catalogPatterns":true,"customICCBuilder":false,"httpBridge":false}"""

    private fun capabilities(outputBlank: Boolean?) = CapabilitiesResult(
        protocolVersion = "1.3", app = AppMetadata("PatternSpace", "2.3.0", "1"), sdkVersion = "1.0.0",
        platform = PlatformName.MAC_OS, authRequired = true, namespaces = mapOf("output" to listOf("blank", "resume")),
        features = decode(oldFeatures), outputBlank = outputBlank,
    )

    private inline fun <reified T> assertRoundTrip(value: T) = assertEquals(value, roundTrip(value))

    @Test fun pendingBlankStatusRoundTrips() = assertRoundTrip(
        OutputStatus(
            owner = PSOutputOwner.JSON_CLIENT, ownerConnected = true, blankRequester = PSOutputOwner.LOCAL,
            blankPending = true, idleBlankSeconds = 300, epoch = epoch, revision = 7uL,
        ),
    )

    @Test fun activeBlankStatusRoundTrips() = assertRoundTrip(
        OutputStatus(
            owner = PSOutputOwner.CALMAN, ownerConnected = false, blankRequester = PSOutputOwner.JSON_CLIENT,
            blanked = PSOutputBlankReason.REMOTE, blankPending = false, epoch = epoch, revision = 42uL,
        ),
    )

    @Test fun failureStatusRoundTrips() = PSOutputFailure.entries.forEach {
        assertRoundTrip(
            OutputStatus(
                owner = PSOutputOwner.LOCAL, ownerConnected = false, blankPending = false, failure = it,
                idleBlankSeconds = 60, epoch = epoch, revision = ULong.MAX_VALUE,
            ),
        )
    }

    @Test fun statusEncodesWireNamesAndExplicitNulls() {
        val status = OutputStatus(
            owner = PSOutputOwner.P_GENERATOR, ownerConnected = true, blankPending = false, epoch = epoch, revision = 3uL,
        )
        val expected = mapOf(
            "owner" to "pGenerator".jsonString(), "ownerConnected" to true.jsonBool(), "blankRequester" to JSONValue.Null,
            "blanked" to JSONValue.Null, "blankPending" to false.jsonBool(), "failure" to JSONValue.Null,
            "idleBlankSeconds" to JSONValue.Null, "epoch" to epoch.jsonString(), "revision" to 3.jsonInt(),
        )
        assertEquals(expected, encode(status))
    }

    @Test fun statusDecodesFromWireJSONWithAbsentOptionalKeys() {
        val status = decode<OutputStatus>(
            """{"owner":"colourSpace","ownerConnected":false,"blanked":"idle","blankRequester":"local",
            "blankPending":false,"epoch":"$epoch","revision":12}""",
        )
        assertEquals(PSOutputOwner.COLOUR_SPACE, status.owner)
        assertEquals(PSOutputBlankReason.IDLE, status.blanked)
        assertEquals(PSOutputOwner.LOCAL, status.blankRequester)
        assertNull(status.failure)
        assertNull(status.idleBlankSeconds)
        assertEquals(12uL, status.revision)
    }

    @Test fun wireEnumsUseSpecifiedRawValues() {
        assertEquals(
            listOf("none", "colourSpace", "calman", "pGenerator", "jsonClient", "local"),
            PSOutputOwner.entries.map { it.rawValue },
        )
        assertEquals(listOf("manual", "idle", "remote"), PSOutputBlankReason.entries.map { it.rawValue })
        assertEquals(listOf("notPresented", "outputUnknown"), PSOutputFailure.entries.map { it.rawValue })
    }

    @Test fun oldDeviceStatusDecodesWithNilOutput() =
        assertNull(decode<DeviceStatus>("""{"currentPatternId":"Color-One-Red","sourceActive":true}""").output)

    @Test fun deviceStatusOutputRoundTrips() {
        assertRoundTrip(DeviceStatus(sourceActive = true, selectedSource = "json", authRequired = true, output = blanked))
        assertNull(DeviceStatus(currentPatternId = null, sourceActive = false).output)
    }

    @Test fun oldDeviceSnapshotDecodesWithNilOutput() = assertNull(decode<DeviceSnapshot>("{$device}").output)

    @Test fun deviceSnapshotOutputRoundTrips() =
        assertRoundTrip(decode<DeviceSnapshot>("{$device}").copy(output = blanked))

    @Test fun oldConnectionReadyDecodesWithNilOutput() =
        assertNull(decode<ConnectionReadyParams>("""{$device,"protocolVersion":"1.0","authenticated":true}""").output)

    @Test fun connectionReadyOutputRoundTrips() = assertRoundTrip(
        decode<ConnectionReadyParams>("""{$device,"protocolVersion":"1.3","authenticated":true}""").copy(output = blanked),
    )

    @Test fun capabilitiesOutputBlankRoundTrips() {
        assertRoundTrip(capabilities(outputBlank = true))
        assertEquals(JSONValue.Bool(true), encode(capabilities(outputBlank = true))["outputBlank"])
    }

    @Test fun oldCapabilitiesDecodeWithNilOutputBlank() {
        val old = JSONValue.ObjectValue(encode(capabilities(outputBlank = true)) - "outputBlank")
        assertNull(old.decodeAs<CapabilitiesResult>().outputBlank)
    }

    @Test fun oldFeaturesDecodeWithNewFlagsNil() {
        val features = decode<CapabilityFeatures>(oldFeatures)
        assertNull(features.rangeScalingControl)
        assertNull(features.calibrationLUTUpload)
    }

    @Test fun newFeatureFlagsRoundTrip() {
        val features = decode<CapabilityFeatures>(oldFeatures).copy(rangeScalingControl = true, calibrationLUTUpload = true)
        assertRoundTrip(features)
        assertEquals(JSONValue.Bool(true), encode(features)["calibrationLUTUpload"])
    }
}
