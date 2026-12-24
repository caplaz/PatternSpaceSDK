package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.ContractFixture
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.jsonBool
import com.patternspace.sdk.core.json.jsonDouble
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Every message the Swift SDK writes is read and written back without a difference. */
class ContractModelsTest {
    private val types: Map<String, (JSONValue) -> JSONValue> = mapOf(
        "begin-lut-upload-params" to rewrite<BeginLUTUploadParams>(),
        "begin-lut-upload-result" to rewrite<BeginLUTUploadResult>(),
        "calibration-lut-status-result" to rewrite<CalibrationLUTStatusResult>(),
        "capabilities" to rewrite<CapabilitiesResult>(),
        "commit-lut-upload-params" to rewrite<CommitLUTUploadParams>(),
        "connection-ready" to rewrite<ConnectionReadyParams>(),
        "device-info" to rewrite<DeviceInfo>(),
        "device-snapshot" to rewrite<DeviceSnapshot>(),
        "device-status" to rewrite<DeviceStatus>(),
        "display-entry" to rewrite<DisplayEntry>(),
        "display-list" to rewrite<DisplayListResult>(),
        "get-output-color-preset-params" to rewrite<GetOutputColorPresetParams>(),
        "get-output-color-preset-result" to rewrite<GetOutputColorPresetResult>(),
        "health" to rewrite<PatternSpaceHealth>(),
        "output-color-preset-list" to rewrite<OutputColorPresetList>(),
        "output-status" to rewrite<OutputStatus>(),
        "patch-params" to rewrite<PatchParams>(),
        "pattern-info" to rewrite<PatternInfo>(),
        "range-scaling-result" to rewrite<RangeScalingResult>(),
        "set-measurement-range-params" to rewrite<SetMeasurementRangeParams>(),
        "set-measurement-range-result" to rewrite<SetMeasurementRangeResult>(),
        "set-output-color-preset-params" to rewrite<SetOutputColorPresetParams>(),
        "set-output-color-preset-result" to rewrite<SetOutputColorPresetResult>(),
        "set-peak-white-params" to rewrite<SetPeakWhiteParams>(),
        "signal-field" to rewrite<SignalFieldEvidence>(),
        "signal-probe-params" to rewrite<SignalProbeParams>(),
        "signal-sample" to rewrite<SignalSampleEvidence>(),
        "signal-snapshot" to rewrite<SignalSnapshotResponse>(),
        "signal-stage" to rewrite<SignalStageEvidence>(),
        "upload-lut-chunk-params" to rewrite<UploadLUTChunkParams>(),
        "upload-lut-chunk-result" to rewrite<UploadLUTChunkResult>(),
    )

    /** Files that hold a table of rules. Other tests read them by name. */
    private val tables = setOf(
        "error-codes", "health-platforms", "health-versions", "json-values", "lut-limits",
        "output-enums", "probe-guards", "versions",
    )

    private inline fun <reified T> rewrite(): (JSONValue) -> JSONValue = { JSONValue.encode(it.decodeAs<T>()) }

    private val messages = java.io.File(javaClass.getResource("/versions.json")!!.toURI()).parentFile
        .listFiles { file -> file.extension == "json" }!!
        .map { it.nameWithoutExtension }.filter { it !in tables }.sorted()

    @Test fun everyMessageIsWrittenBackUnchanged() {
        assertEquals(types.keys, messages.map { it.substringBefore('.') }.toSet())
        for (name in messages) {
            val rewritten = types.getValue(name.substringBefore('.'))(ContractFixture.load(name))
            ContractFixture.assertSame(name, JSONValue.parse(JSONValue.stringify(rewritten)))
        }
    }

    /** A field that Swift needs must not get a silent default here. */
    @Test fun fieldsInTheSmallestMessageAreRequiredUnlessListed() {
        val optional = mapOf(
            "display-entry.minimal" to setOf("supportedOutputColorPresetIds"),
            "output-color-preset-list.minimal" to setOf("catalogRevision"),
            "get-output-color-preset-result.minimal" to setOf("catalogRevision"),
            "output-status.minimal" to setOf("blankRequester", "blanked", "failure", "idleBlankSeconds"),
        )
        for (name in messages.filter { it.endsWith(".minimal") || '.' !in it }) {
            val rewrite = types.getValue(name.substringBefore('.'))
            val members = ContractFixture.load(name).objectValue!!
            for (member in members.keys) {
                val without = JSONValue.ObjectValue(members - member)
                val accepted = runCatching { rewrite(without) }.isSuccess
                assertEquals("$name without $member", member in optional[name].orEmpty(), accepted)
            }
        }
    }

    @Test fun missingMemberIsNotTheSameAsNull() {
        assertThrows(AssertionError::class.java) {
            ContractFixture.assertSame("output-status.minimal", JSONValue.parse("""{"owner":"none"}"""))
        }
    }

    @Test fun fixturesComeFromTheSupportedSdk() {
        val versions = ContractFixture.load("versions").objectValue!!
        assertEquals(PatternSpaceProtocolMetadata.sdkVersion, versions["sdkVersion"]?.stringValue)
        assertEquals(PatternSpaceProtocolMetadata.protocolVersion, versions["protocolVersion"]?.stringValue)
    }

    @Test fun healthRulesEqualSwifts() {
        val health = PatternSpaceHealth(platform = "Android", authRequired = true)
        for ((version, accepted) in ContractFixture.cases("health-versions")) {
            assertEquals("'$version'", accepted, health.copy(protocolVersion = version).isCompatible)
        }
        for ((platform, accepted) in ContractFixture.cases("health-platforms")) {
            assertEquals("'$platform'", accepted, health.copy(platform = platform).isCompatible)
        }
    }

    @Test fun probeGuardRulesEqualSwifts() {
        for ((guard, accepted) in ContractFixture.cases("probe-guards")) {
            assertEquals("'$guard'", accepted, SignalProbeParams.isValidGuard(guard))
        }
    }

    @Test fun lutLimitsEqualSwifts() {
        val sizes = ContractFixture.load("lut-limits").arrayValue!!.map { it.objectValue!! }
        assertEquals(CalibrationLUTLimits.SIZES, sizes.map { it["size"]?.intValue })
        for (limits in sizes) {
            val size = limits.getValue("size").intValue!!
            assertEquals(limits["totalBytes"]?.intValue, CalibrationLUTLimits.totalBytes(size))
            assertEquals(limits["chunkCount"]?.intValue, CalibrationLUTLimits.chunkCount(size))
            assertEquals(limits["chunkBytes"]?.intValue, CalibrationLUTLimits.CHUNK_BYTES)
        }
    }

    @Test fun outputEnumsEqualSwifts() {
        val enums = ContractFixture.load("output-enums").objectValue!!
        fun names(key: String) = enums.getValue(key).arrayValue!!.map { it.stringValue }
        assertEquals(names("owners"), PSOutputOwner.entries.map { it.rawValue })
        assertEquals(names("blankReasons"), PSOutputBlankReason.entries.map { it.rawValue })
        assertEquals(names("failures"), PSOutputFailure.entries.map { it.rawValue })
    }

    @Test fun signalConstructorsNormalizeLikeSwift() {
        val token = SignalToken.appReported
        val field = ContractFixture.load("signal-field.non-finite").decodeAs<SignalFieldEvidence>()
        assertEquals(field, SignalFieldEvidence(field.name, field.provenance, number = Double.POSITIVE_INFINITY))
        val bad = SignalComponents(Double.NaN, 0.0, 0.0)
        val sample = SignalSampleEvidence(token, 0, receivedValues = bad, effectiveRendererInput = bad)
        assertEquals(listOf(null, null, SignalToken.nonFinite), listOf(sample.receivedValues, sample.effectiveRendererInput, sample.reason))
        val stage = SignalStageEvidence(submittedAt = Double.NaN, presentedAt = Double.NEGATIVE_INFINITY)
        assertEquals(SignalStageEvidence(), stage)
    }

    @Test fun rawValuesEqualTheWireNames() {
        fun <T> wire(encoded: JSONValue, raw: T) = assertEquals(raw, encoded.stringValue)
        PSOutputOwner.entries.forEach { wire(JSONValue.encode(it), it.rawValue) }
        PSOutputBlankReason.entries.forEach { wire(JSONValue.encode(it), it.rawValue) }
        PSOutputFailure.entries.forEach { wire(JSONValue.encode(it), it.rawValue) }
        RangeScaling.entries.forEach { wire(JSONValue.encode(it), it.rawValue) }
    }

    @Test fun unknownEnumValueIsAnErrorAndNotIgnored() {
        val patch = ContractFixture.load("patch-params.full").objectValue!!
        for (wrong in listOf(true.jsonBool(), 1.5.jsonDouble(), JSONValue.StringValue("OUTPUT"), JSONValue.StringValue("legal"))) {
            assertThrows(IllegalArgumentException::class.java) {
                JSONValue.ObjectValue(patch + ("rangeScaling" to wrong)).decodeAs<PatchParams>()
            }
        }
    }

    @Test fun nullMeansMissingForFieldsWithADefault() {
        val entry = ContractFixture.load("display-entry.minimal").objectValue!!
        val withNull = JSONValue.ObjectValue(entry + ("supportedOutputColorPresetIds" to JSONValue.Null))
        assertEquals(emptyList<OutputColorPresetId>(), withNull.decodeAs<DisplayEntry>().supportedOutputColorPresetIds)
        val list = ContractFixture.load("output-color-preset-list.minimal").objectValue!!
        assertEquals("", JSONValue.ObjectValue(list + ("catalogRevision" to JSONValue.Null)).decodeAs<OutputColorPresetList>().catalogRevision)
    }

    @Test fun shortUUIDIsRefused() {
        val health = ContractFixture.load("health").objectValue!!
        assertThrows(IllegalArgumentException::class.java) {
            JSONValue.ObjectValue(health + ("instanceID" to JSONValue.StringValue("1-1-1-1-1"))).decodeAs<PatternSpaceHealth>()
        }
    }
}
