@file:UseSerializers(StrictInt::class, StrictLong::class, StrictULong::class, StrictDouble::class, StrictBoolean::class)

package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.StrictBoolean
import com.patternspace.sdk.core.json.StrictDouble
import com.patternspace.sdk.core.json.StrictInt
import com.patternspace.sdk.core.json.StrictLong
import com.patternspace.sdk.core.json.StrictULong
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * State of the calibration LUT on a host that applies one to patches.
 * Every string is open: accept values you do not know.
 */
@Serializable
public data class CalibrationLUTStatus(
    /** `off`, `active` or `blocked`. */
    val state: String,
    val name: String? = null,
    /**
     * SHA-256 in lowercase hex. For a LUT sent with `calibration.*` it is the hash of the payload,
     * the same one that addresses the upload. For a LUT opened from a file it is the file's hash.
     */
    val checksum: String? = null,
    /** `needsPro`, `needsDeviceNativeOrSDI` or `deviceNativeUnavailable` when blocked. */
    val blockedReason: String? = null,
    /** SDI only: `pending`, `confirmed`, `notConfirmed` or `blanked`. */
    val sdiOutput: String? = null,
)

/**
 * Limits of a calibration LUT upload.
 *
 * A LUT is a cube of `size³` RGB samples of three 32-bit floats. It is sent little-endian in
 * `.cube` order, red changing fastest, so the payload is `12 · size³` bytes.
 */
public object CalibrationLUTLimits {
    public val SIZES: List<Int> = listOf(17, 33, 65)

    /**
     * Bytes per chunk before base64. A multiple of 12, so a chunk holds whole samples, and small
     * enough that the base64 text fits the server's 65,536-byte message limit.
     */
    public const val CHUNK_BYTES: Int = 45_000

    /** Payload size of a cube, or 0 for a size that is not in [SIZES]. */
    public fun totalBytes(size: Int): Int = if (size in SIZES) 12 * size * size * size else 0

    /** Number of chunks of a cube, or 0 for a size that is not in [SIZES]. */
    public fun chunkCount(size: Int): Int = (totalBytes(size) + CHUNK_BYTES - 1) / CHUNK_BYTES
}

/** Parameters of `calibration.beginLUTUpload`. */
@Serializable
public data class BeginLUTUploadParams(
    /** 17, 33 or 65. */
    val size: Int,
    /** SHA-256 of the payload in lowercase hex. */
    val sha256: String,
)

/** Result of `calibration.beginLUTUpload`. The other fields are null when the host has the LUT already. */
@Serializable
public data class BeginLUTUploadResult(
    /** The host already holds this payload, so continue with `calibration.commitLUTUpload`. */
    val cached: Boolean,
    val uploadId: String? = null,
    val chunkCount: Int? = null,
    val chunkBytes: Int? = null,
)

/** Parameters of `calibration.uploadLUTChunk`. */
@Serializable
public data class UploadLUTChunkParams(
    val uploadId: String,
    /** Counts from zero. Chunks are sent in order. */
    val index: Int,
    /** The chunk's bytes in base64. */
    val data: String,
)

/** Result of `calibration.uploadLUTChunk`: bytes received for this upload so far. */
@Serializable
public data class UploadLUTChunkResult(val received: Int)

/** Parameters of `calibration.commitLUTUpload`. */
@Serializable
public data class CommitLUTUploadParams(
    /** Left out for a LUT the host already holds. */
    val uploadId: String? = null,
    val sha256: String,
    val name: String? = null,
    /** Whether to apply the LUT to patches at once. */
    val apply: Boolean? = null,
)

/** Result of `calibration.commitLUTUpload` and `calibration.clearLUT`: the state after the call. */
@Serializable
public data class CalibrationLUTStatusResult(val calibrationLUT: CalibrationLUTStatus)
