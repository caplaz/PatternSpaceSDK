@file:UseSerializers(StrictInt::class, StrictLong::class, StrictULong::class, StrictDouble::class, StrictBoolean::class)

package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.StrictBoolean
import com.patternspace.sdk.core.json.StrictDouble
import com.patternspace.sdk.core.json.StrictInt
import com.patternspace.sdk.core.json.StrictLong
import com.patternspace.sdk.core.json.StrictULong
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * An open machine-readable word. Unknown words are kept and never mean success: show them as
 * unknown or unavailable.
 */
@Serializable
@JvmInline
public value class SignalToken(public val rawValue: String) {
    public companion object {
        public val current: SignalToken = SignalToken("current")
        public val historical: SignalToken = SignalToken("historical")
        public val collecting: SignalToken = SignalToken("collecting")
        public val available: SignalToken = SignalToken("available")
        public val unknown: SignalToken = SignalToken("unknown")
        public val notApplicable: SignalToken = SignalToken("notApplicable")
        public val received: SignalToken = SignalToken("received")
        public val calculated: SignalToken = SignalToken("calculated")
        public val appReported: SignalToken = SignalToken("appReported")
        public val packed: SignalToken = SignalToken("packed")
        public val confirmed: SignalToken = SignalToken("confirmed")
        public val pending: SignalToken = SignalToken("pending")
        public val failed: SignalToken = SignalToken("failed")
        public val superseded: SignalToken = SignalToken("superseded")
        public val readerBusy: SignalToken = SignalToken("readerBusy")
        public val timedOut: SignalToken = SignalToken("timedOut")
        public val nonFinite: SignalToken = SignalToken("nonFinite")
        public val payloadLimit: SignalToken = SignalToken("payloadLimit")
        public val rectangleLimit: SignalToken = SignalToken("rectangleLimit")
        public val background: SignalToken = SignalToken("background")
        public val rectangle: SignalToken = SignalToken("rectangle")
        public val receivedInteger: SignalToken = SignalToken("receivedInteger")
        public val receivedNormalized: SignalToken = SignalToken("receivedNormalized")
        public val receivedCodeValue: SignalToken = SignalToken("receivedCodeValue")
    }
}

/**
 * When something was captured, in Unix seconds. Stages are captured one by one; this does not claim
 * that they or the system settings belong to a single instant.
 */
@Serializable
public data class SignalCaptureInterval(val startedAt: Double, val completedAt: Double) {
    internal val isValid: Boolean get() = startedAt.isFinite() && completedAt.isFinite() && completedAt >= startedAt
}

/** One observed value. [name] and all tokens are stable keys, not text for users. */
@Serializable
@ConsistentCopyVisibility
public data class SignalFieldEvidence private constructor(
    val name: String,
    val provenance: SignalToken,
    val number: Double? = null,
    val integer: Long? = null,
    val token: SignalToken? = null,
    val flag: Boolean? = null,
    val text: String? = null,
    val units: SignalToken? = null,
    val reason: SignalToken? = null,
    val capture: SignalCaptureInterval? = null,
) {
    public companion object {
        /** A [number] that is not finite is left out, with the reason `nonFinite`. */
        public operator fun invoke(
            name: String,
            provenance: SignalToken,
            number: Double? = null,
            integer: Long? = null,
            token: SignalToken? = null,
            flag: Boolean? = null,
            text: String? = null,
            units: SignalToken? = null,
            reason: SignalToken? = null,
            capture: SignalCaptureInterval? = null,
        ): SignalFieldEvidence {
            val finite = number?.takeIf { it.isFinite() }
            return SignalFieldEvidence(
                name, provenance, finite, integer, token, flag, text, units,
                if (number != null && finite == null) SignalToken.nonFinite else reason, capture,
            )
        }
    }
}

/** RGB or Y/Cb/Cr. The observation that contains it says which, and in what units. */
@Serializable
public data class SignalComponents(val first: Double, val second: Double, val third: Double) {
    public val isFinite: Boolean get() = first.isFinite() && second.isFinite() && third.isFinite()
}

@Serializable
public data class SignalIntegerComponents(val first: Long, val second: Long, val third: Long)

/** Values as received and values calculated from them are separate. Never work received codes out again. */
@Serializable
@ConsistentCopyVisibility
public data class SignalSampleEvidence private constructor(
    val role: SignalToken,
    val ordinal: Int,
    val representation: SignalToken? = null,
    val declaredBitDepth: Int? = null,
    val receivedIntegers: SignalIntegerComponents? = null,
    val receivedValues: SignalComponents? = null,
    val effectiveRendererInput: SignalComponents? = null,
    val calculatedCodes: SignalIntegerComponents? = null,
    val geometry: NormalizedRectangle? = null,
    @Required val fields: List<SignalFieldEvidence> = emptyList(),
    val reason: SignalToken? = null,
) {
    public companion object {
        /** Components that are not finite are left out, with the reason `nonFinite`. */
        public operator fun invoke(
            role: SignalToken,
            ordinal: Int,
            representation: SignalToken? = null,
            declaredBitDepth: Int? = null,
            receivedIntegers: SignalIntegerComponents? = null,
            receivedValues: SignalComponents? = null,
            effectiveRendererInput: SignalComponents? = null,
            calculatedCodes: SignalIntegerComponents? = null,
            geometry: NormalizedRectangle? = null,
            fields: List<SignalFieldEvidence> = emptyList(),
            reason: SignalToken? = null,
        ): SignalSampleEvidence {
            val nonFinite = receivedValues?.isFinite == false || effectiveRendererInput?.isFinite == false
            return SignalSampleEvidence(
                role, ordinal, representation, declaredBitDepth, receivedIntegers,
                receivedValues?.takeIf { it.isFinite }, effectiveRendererInput?.takeIf { it.isFinite },
                calculatedCodes, geometry, fields, if (nonFinite) SignalToken.nonFinite else reason,
            )
        }
    }
}

/**
 * One stage of the signal: source, app mapping, SDI frame or physical signal. Each keeps the
 * identities it was captured with. [fields] can describe layout, range, rounding, headroom and more.
 */
@Serializable
@ConsistentCopyVisibility
public data class SignalStageEvidence private constructor(
    val status: SignalToken,
    val provenance: SignalToken? = null,
    val reason: SignalToken? = null,
    val contentID: String? = null,
    val configurationIdentity: String? = null,
    val mappingIdentity: String? = null,
    val presentationIdentity: String? = null,
    val targetLifetime: String? = null,
    val drawSequence: ULong? = null,
    val submittedAt: Double? = null,
    val presentedAt: Double? = null,
    val capture: SignalCaptureInterval? = null,
    val fields: List<SignalFieldEvidence>,
    val samples: List<SignalSampleEvidence>,
    val totalSampleCount: Int,
    val omittedSampleCount: Int,
) {
    internal fun omittingDetails(): SignalStageEvidence = copy(
        reason = if (fields.isEmpty() && samples.isEmpty()) reason else SignalToken.payloadLimit,
        fields = emptyList(),
        samples = emptyList(),
        omittedSampleCount = totalSampleCount,
    )

    public companion object {
        public const val MAXIMUM_SAMPLES: Int = 64

        /** Keeps the first [MAXIMUM_SAMPLES] samples and counts the rest as omitted. */
        public operator fun invoke(
            status: SignalToken = SignalToken.unknown,
            provenance: SignalToken? = null,
            reason: SignalToken? = null,
            contentID: String? = null,
            configurationIdentity: String? = null,
            mappingIdentity: String? = null,
            presentationIdentity: String? = null,
            targetLifetime: String? = null,
            drawSequence: ULong? = null,
            submittedAt: Double? = null,
            presentedAt: Double? = null,
            capture: SignalCaptureInterval? = null,
            fields: List<SignalFieldEvidence> = emptyList(),
            samples: List<SignalSampleEvidence> = emptyList(),
            totalSampleCount: Int? = null,
        ): SignalStageEvidence {
            val kept = samples.take(MAXIMUM_SAMPLES)
            val total = maxOf(totalSampleCount ?: samples.size, samples.size)
            return SignalStageEvidence(
                status, provenance, reason, contentID, configurationIdentity, mappingIdentity,
                presentationIdentity, targetLifetime, drawSequence, submittedAt?.takeIf { it.isFinite() },
                presentedAt?.takeIf { it.isFinite() }, capture, fields, kept, total, total - kept.size,
            )
        }
    }
}
