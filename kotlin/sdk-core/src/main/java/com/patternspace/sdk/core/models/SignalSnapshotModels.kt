@file:UseSerializers(StrictInt::class, StrictLong::class, StrictULong::class, StrictDouble::class, StrictBoolean::class)

package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.StrictBoolean
import com.patternspace.sdk.core.json.StrictDouble
import com.patternspace.sdk.core.json.StrictInt
import com.patternspace.sdk.core.json.StrictLong
import com.patternspace.sdk.core.json.StrictULong
import com.patternspace.sdk.core.json.JSONValue
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encodeToString
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Identifies a snapshot and the host state it describes. */
@Serializable
public data class SignalSnapshotIdentity(
    val diagnosticsEpoch: String,
    val revision: ULong,
    val targetLifetime: String? = null,
    @Required val targetRevision: ULong = 0uL,
    @Required val configurationRevision: ULong = 0uL,
    @Required val ownershipRevision: ULong = 0uL,
    val sourceLifetime: String? = null,
    val acceptedContentID: String? = null,
    val acceptedSequence: ULong? = null,
    val publishedContentID: String? = null,
    val publishedSequence: ULong? = null,
)

/** Evidence in schema 1. It never contains an authorization or a packed frame, so it can be shared. */
@Serializable
public data class SignalSnapshotEvidence(
    @Required val schemaVersion: Int = 1,
    val identity: SignalSnapshotIdentity,
    val capture: SignalCaptureInterval,
    val freshness: SignalToken,
    @Required val source: SignalStageEvidence = SignalStageEvidence(),
    @Required val appMapping: SignalStageEvidence = SignalStageEvidence(),
    @Required val sdiFrame: SignalStageEvidence = SignalStageEvidence(),
    @Required val physicalSignal: SignalStageEvidence = SignalStageEvidence(),
    @Required val omissions: List<SignalToken> = emptyList(),
) {
    public val isSupportedSchema: Boolean get() = schemaVersion == 1
    internal val stages: List<SignalStageEvidence> get() = listOf(source, appMapping, sdiFrame, physicalSignal)

    internal fun omittingDetails(): SignalSnapshotEvidence = copy(
        source = source.omittingDetails(),
        appMapping = appMapping.omittingDetails(),
        sdiFrame = sdiFrame.omittingDetails(),
        physicalSignal = physicalSignal.omittingDetails(),
        omissions = if (SignalToken.payloadLimit in omissions) omissions else omissions + SignalToken.payloadLimit,
    )
}

/** Why a snapshot was refused. */
public sealed class SignalSnapshotValidationError(message: String) : Exception(message) {
    public class PayloadTooLarge : SignalSnapshotValidationError("The snapshot is larger than the limit")
    public class TooManySamples : SignalSnapshotValidationError("A stage has too many samples")
    public class InvalidEvidence : SignalSnapshotValidationError("The evidence is invalid")
    public class InvalidAuthorization : SignalSnapshotValidationError("The authorization does not match the evidence")
    public class UnsupportedSchema(public val schemaVersion: Int) :
        SignalSnapshotValidationError("Unsupported snapshot schema $schemaVersion")
}

/** Host state a probe expects. It leaves out the snapshot revision and patch sequence on purpose. */
@Serializable
public data class SignalProbeContext(
    val diagnosticsEpoch: String,
    val targetLifetime: String? = null,
    val targetRevision: ULong,
    val configurationRevision: ULong,
    val ownershipRevision: ULong,
)

/** An opaque guard, valid for one authenticated connection and exactly this host state. */
@Serializable
public data class SignalProbeAuthorization(val expectedContextGuard: String, val context: SignalProbeContext)

/** Result of `signal.snapshot`, for one connection. Share or export only [evidence], never all of it. */
@Serializable
public data class SignalSnapshotResponse(
    val evidence: SignalSnapshotEvidence,
    val probeAuthorization: SignalProbeAuthorization? = null,
) {
    /**
     * Encodes the response within [MAXIMUM_PAYLOAD_BYTES], leaving out optional details if needed and
     * saying so in `omissions`. Fails when the identity alone is too large, rather than cutting it.
     *
     * @throws SignalSnapshotValidationError
     */
    public fun validatedData(): ByteArray {
        validate()
        val data = encoded()
        if (data.size <= MAXIMUM_PAYLOAD_BYTES) return data
        val reduced = copy(evidence = evidence.omittingDetails()).encoded()
        if (reduced.size > MAXIMUM_PAYLOAD_BYTES) throw SignalSnapshotValidationError.PayloadTooLarge()
        return reduced
    }

    private fun encoded(): ByteArray = JSONValue.json.encodeToString(this).encodeToByteArray()

    /** @throws SignalSnapshotValidationError */
    public fun validate() {
        if (!evidence.isSupportedSchema) throw SignalSnapshotValidationError.UnsupportedSchema(evidence.schemaVersion)
        requireEvidence(evidence.identity.diagnosticsEpoch.isNotEmpty() && evidence.capture.isValid)
        evidence.stages.forEach(::validateStage)
        probeAuthorization?.let(::validateAuthorization)
    }

    private fun validateStage(stage: SignalStageEvidence) {
        if (stage.samples.size > SignalStageEvidence.MAXIMUM_SAMPLES) throw SignalSnapshotValidationError.TooManySamples()
        requireEvidence(
            stage.totalSampleCount >= stage.samples.size &&
                stage.omittedSampleCount == stage.totalSampleCount - stage.samples.size &&
                stage.capture?.isValid != false &&
                stage.submittedAt?.isFinite() != false && stage.presentedAt?.isFinite() != false,
        )
        stage.fields.forEach(::validateField)
        for (sample in stage.samples) {
            val geometry = sample.geometry
            requireEvidence(
                sample.ordinal >= 0 && sample.receivedValues?.isFinite != false &&
                    sample.effectiveRendererInput?.isFinite != false &&
                    (geometry == null || listOf(geometry.x, geometry.y, geometry.width, geometry.height).all { it.isFinite() }),
            )
            sample.fields.forEach(::validateField)
        }
    }

    private fun validateField(field: SignalFieldEvidence) =
        requireEvidence(field.number?.isFinite() != false && field.capture?.isValid != false)

    private fun validateAuthorization(authorization: SignalProbeAuthorization) {
        val identity = evidence.identity
        val expected = SignalProbeContext(
            identity.diagnosticsEpoch, identity.targetLifetime, identity.targetRevision,
            identity.configurationRevision, identity.ownershipRevision,
        )
        if (!SignalProbeParams.isValidGuard(authorization.expectedContextGuard) ||
            authorization.context != expected || evidence.freshness != SignalToken.current
        ) {
            throw SignalSnapshotValidationError.InvalidAuthorization()
        }
    }

    private fun requireEvidence(valid: Boolean) {
        if (!valid) throw SignalSnapshotValidationError.InvalidEvidence()
    }

    public companion object {
        public const val MAXIMUM_PAYLOAD_BYTES: Int = 256 * 1024

        /**
         * Checks the size and schema before it reads any evidence or authorization.
         *
         * @throws SignalSnapshotValidationError when the snapshot breaks a rule
         * @throws IllegalArgumentException when the bytes are not a snapshot
         */
        public fun decodeValidated(data: ByteArray): SignalSnapshotResponse {
            if (data.size > MAXIMUM_PAYLOAD_BYTES) throw SignalSnapshotValidationError.PayloadTooLarge()
            val value = JSONValue.parse(data)
            val schema = value.objectValue?.get("evidence")?.objectValue?.get("schemaVersion")?.intValue
                ?: throw SerializationException("evidence.schemaVersion is missing")
            if (schema != 1) throw SignalSnapshotValidationError.UnsupportedSchema(schema)
            return value.decodeAs<SignalSnapshotResponse>().also { it.validate() }
        }
    }
}

/** Parameters of `pattern.displayProbe`: those of `pattern.displayPatch` plus a guard, in one flat object. */
@Serializable(with = SignalProbeParamsSerializer::class)
public data class SignalProbeParams(val patch: PatchParams, val expectedContextGuard: String) {
    public companion object {
        /** 1 to 512 printable ASCII characters without spaces. The SDK gives the content no meaning. */
        public fun isValidGuard(value: String): Boolean = value.length in 1..512 && value.all { it.code in 33..126 }
    }
}

internal object SignalProbeParamsSerializer : KSerializer<SignalProbeParams> {
    @Serializable
    private class Wire(
        val background: PSColor,
        val rectangles: List<PatchRectangle>,
        val bitDepth: BitDepth,
        val rangeScaling: RangeScaling? = null,
        val expectedContextGuard: String,
    )

    override val descriptor: SerialDescriptor = Wire.serializer().descriptor

    override fun serialize(encoder: Encoder, value: SignalProbeParams) {
        val patch = value.patch
        encoder.encodeSerializableValue(
            Wire.serializer(),
            Wire(patch.background, patch.rectangles, patch.bitDepth, patch.rangeScaling, value.expectedContextGuard),
        )
    }

    override fun deserialize(decoder: Decoder): SignalProbeParams {
        val wire = decoder.decodeSerializableValue(Wire.serializer())
        return SignalProbeParams(
            PatchParams(wire.background, wire.rectangles, wire.bitDepth, wire.rangeScaling),
            wire.expectedContextGuard,
        )
    }
}
