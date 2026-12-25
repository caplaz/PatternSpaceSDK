package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.decode
import com.patternspace.sdk.core.encode
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.jsonInt
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.roundTrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalSnapshotSchemasTest {
    private val evidence = SignalSnapshotEvidence(
        identity = SignalSnapshotIdentity("e", 1uL), capture = SignalCaptureInterval(1.0, 2.0), freshness = SignalToken.current,
    )
    private val authorization = SignalProbeAuthorization("guard", SignalProbeContext("e", null, 0uL, 0uL, 0uL))
    private val longText = "x".repeat(270_000)

    private fun JSONValue.bytes() = JSONValue.stringify(this).toByteArray()
    private fun detail(text: String) =
        SignalStageEvidence(SignalToken.available, fields = listOf(SignalFieldEvidence("detail", SignalToken.received, text = text)))

    private inline fun <reified E : SignalSnapshotValidationError> assertRefused(crossinline block: () -> Unit): E =
        assertThrows(E::class.java) { block() }

    @Test fun minorSDKReleaseRetainsProtocolVersion() {
        assertEquals("2.0.0", PatternSpaceProtocolMetadata.sdkVersion)
        assertEquals("1.4", PatternSpaceProtocolMetadata.protocolVersion)
    }

    @Test fun forwardTokensAndUnknownFieldsRoundTrip() {
        val token = decode<SignalToken>("\"futureToken\"")
        assertEquals("futureToken", token.rawValue)
        assertEquals("\"futureToken\"", JSONValue.stringify(JSONValue.encode(token)))
    }

    @Test fun nonFiniteFieldsAreExplicitlyUnavailable() {
        val field = SignalFieldEvidence("headroom", SignalToken.appReported, number = Double.POSITIVE_INFINITY)
        assertNull(field.number)
        assertEquals(SignalToken.nonFinite, field.reason)
        encode(field)
    }

    @Test fun evidenceBoundsRectanglesAndExcludesGuard() {
        val rectangles = (0 until 65).map { SignalSampleEvidence(SignalToken.rectangle, it) }
        val bounded = evidence.copy(source = SignalStageEvidence(SignalToken.available, samples = rectangles))
        assertEquals(64, bounded.source.samples.size)
        assertEquals(65, bounded.source.totalSampleCount)
        assertEquals(1, bounded.source.omittedSampleCount)
        val response = SignalSnapshotResponse(bounded, authorization.copy(expectedContextGuard = "secret-guard"))
        assertTrue(JSONValue.stringify(JSONValue.encode(response)).contains("secret-guard"))
        assertFalse(JSONValue.stringify(JSONValue.encode(response.evidence)).contains("secret-guard"))
    }

    @Test fun payloadLimitAndUnsupportedSchemaFailSafely() {
        val oversized = evidence.copy(identity = SignalSnapshotIdentity(longText, 1uL))
        assertRefused<SignalSnapshotValidationError.PayloadTooLarge> { SignalSnapshotResponse(oversized).validatedData() }
        assertRefused<SignalSnapshotValidationError.PayloadTooLarge> {
            SignalSnapshotResponse.decodeValidated(JSONValue.encode(SignalSnapshotResponse(oversized)).bytes())
        }
        assertFalse(evidence.copy(schemaVersion = 2).isSupportedSchema)
    }

    @Test fun optionalDetailCanBeOmittedToFitLimit() {
        val response = SignalSnapshotResponse(evidence.copy(appMapping = detail(longText)))
        val decoded = SignalSnapshotResponse.decodeValidated(response.validatedData())
        assertTrue(decoded.evidence.appMapping.fields.isEmpty())
        assertTrue(SignalToken.payloadLimit in decoded.evidence.omissions)
    }

    @Test fun oldCapabilitiesDecodeWithAbsentNewFlags() {
        val features = decode<CapabilityFeatures>(
            """{"events":true,"displayInventory":true,"peakWhiteControl":true,"outputColorPresets":true,
            "measurementRange":true,"catalogPatterns":true,"customICCBuilder":false,"httpBridge":false}""",
        )
        assertNull(features.signalSnapshot)
        assertNull(features.signalProbe)
    }

    @Test fun decodedMalformedCountsAndHistoricalAuthorizationAreRejected() {
        val wire = encode(SignalSnapshotResponse(evidence))
        val sample = JSONValue.encode(SignalSampleEvidence(SignalToken.rectangle, 0))
        fun withSource(vararg changes: Pair<String, JSONValue>): ByteArray {
            val evidence = wire.getValue("evidence").objectValue!!
            val source = evidence.getValue("source").objectValue!! + changes
            return JSONValue.ObjectValue(wire + ("evidence" to JSONValue.ObjectValue(evidence + ("source" to JSONValue.ObjectValue(source))))).bytes()
        }
        assertRefused<SignalSnapshotValidationError.TooManySamples> {
            SignalSnapshotResponse.decodeValidated(
                withSource("samples" to JSONValue.ArrayValue(List(65) { sample }), "totalSampleCount" to 65.jsonInt()),
            )
        }
        assertRefused<SignalSnapshotValidationError.InvalidEvidence> {
            SignalSnapshotResponse.decodeValidated(withSource("omittedSampleCount" to 1.jsonInt()))
        }
        val historical = SignalSnapshotResponse(evidence.copy(freshness = SignalToken.historical), authorization)
        assertRefused<SignalSnapshotValidationError.InvalidAuthorization> { historical.validatedData() }
    }

    @Test fun unknownFieldsDoNotBreakSchemaOneAndProbeWireIsFlat() {
        val base = SignalSnapshotResponse(evidence)
        val extended = JSONValue.ObjectValue(encode(base) + ("futureEnvelopeField" to "ignored".jsonString()))
        assertEquals(base, SignalSnapshotResponse.decodeValidated(extended.bytes()))
        val probe = SignalProbeParams(PatchParams(PSColor(0.0, 0.0, 0.0), emptyList(), BitDepth.TEN), "guard")
        assertEquals(setOf("background", "rectangles", "bitDepth", "expectedContextGuard"), encode(probe).keys)
        assertEquals(probe, roundTrip(probe))
    }

    @Test fun oversizedDetailMarksAffectedStageOmitted() {
        val response = SignalSnapshotResponse(evidence.copy(source = detail(longText)))
        val decoded = SignalSnapshotResponse.decodeValidated(response.validatedData())
        assertEquals(SignalToken.payloadLimit, decoded.evidence.source.reason)
        assertNull(decoded.evidence.sdiFrame.reason)
    }

    @Test fun invalidCaptureInitializerIsRejected() {
        for (time in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            for (interval in listOf(SignalCaptureInterval(time, 2.0), SignalCaptureInterval(1.0, time))) {
                assertRefused<SignalSnapshotValidationError.InvalidEvidence> {
                    SignalSnapshotResponse(evidence.copy(capture = interval)).validate()
                }
            }
        }
    }

    @Test fun unsupportedSchemaCannotCarryAuthorizationOrDecodeAsUsableEvidence() {
        val response = SignalSnapshotResponse(evidence.copy(schemaVersion = 2), authorization)
        val direct = assertRefused<SignalSnapshotValidationError.UnsupportedSchema> { response.validate() }
        assertEquals(2, direct.schemaVersion)
        assertRefused<SignalSnapshotValidationError.UnsupportedSchema> {
            SignalSnapshotResponse.decodeValidated(JSONValue.encode(response).bytes())
        }
    }

    @Test fun incompatibleFutureShapeReportsUnsupportedBeforeFieldDecoding() {
        val future = """{"evidence":{"schemaVersion":9,"newShape":true},"probeAuthorization":{"unsafeFutureField":true}}"""
        val error = assertRefused<SignalSnapshotValidationError.UnsupportedSchema> {
            SignalSnapshotResponse.decodeValidated(future.toByteArray())
        }
        assertEquals(9, error.schemaVersion)
    }

    // Kotlin only: Swift checks these rules in the same function without a test of their own.
    @Test fun everyEvidenceRuleIsChecked() {
        val nan = Double.NaN
        val badInterval = SignalCaptureInterval(2.0, 1.0)
        fun sample(ordinal: Int = 0, geometry: NormalizedRectangle? = null, fields: List<SignalFieldEvidence> = emptyList()) =
            SignalStageEvidence(samples = listOf(SignalSampleEvidence(SignalToken.rectangle, ordinal, geometry = geometry, fields = fields)))
        val badField = listOf(SignalFieldEvidence("f", SignalToken.received, capture = badInterval))
        val bad = listOf(
            evidence.copy(identity = SignalSnapshotIdentity("", 1uL)),
            evidence.copy(capture = badInterval),
            evidence.copy(source = SignalStageEvidence(capture = badInterval)),
            evidence.copy(appMapping = SignalStageEvidence(fields = badField)),
            evidence.copy(sdiFrame = sample(ordinal = -1)),
            evidence.copy(physicalSignal = sample(geometry = NormalizedRectangle(0.0, nan, 1.0, 1.0))),
            evidence.copy(physicalSignal = sample(fields = badField)),
        )
        for (case in bad) {
            assertRefused<SignalSnapshotValidationError.InvalidEvidence> { SignalSnapshotResponse(case).validate() }
        }
        val context = authorization.context
        val wrong = listOf(
            authorization.copy(expectedContextGuard = "with space"),
            authorization.copy(context = context.copy(diagnosticsEpoch = "other")),
            authorization.copy(context = context.copy(targetLifetime = "other")),
            authorization.copy(context = context.copy(targetRevision = 1uL)),
            authorization.copy(context = context.copy(configurationRevision = 1uL)),
            authorization.copy(context = context.copy(ownershipRevision = 1uL)),
        )
        for (case in wrong) {
            assertRefused<SignalSnapshotValidationError.InvalidAuthorization> { SignalSnapshotResponse(evidence, case).validate() }
        }
        SignalSnapshotResponse(evidence, authorization).validate()
    }
}
