package com.patternspace.sdk.client.namespaces

import com.patternspace.sdk.client.LUTUploadEncoding
import com.patternspace.sdk.client.LUTUploadError
import com.patternspace.sdk.client.PatternSpaceClientError
import com.patternspace.sdk.client.transport.JSONRPCSession
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.models.BeginLUTUploadParams
import com.patternspace.sdk.core.models.BeginLUTUploadResult
import com.patternspace.sdk.core.models.CalibrationLUTLimits
import com.patternspace.sdk.core.models.CalibrationLUTStatus
import com.patternspace.sdk.core.models.CalibrationLUTStatusResult
import com.patternspace.sdk.core.models.CommitLUTUploadParams
import com.patternspace.sdk.core.models.UploadLUTChunkParams
import com.patternspace.sdk.core.models.UploadLUTChunkResult
import kotlinx.coroutines.delay
import java.util.Base64

/**
 * `calibration.*`. On a host without `features.calibrationLUTUpload` every call fails with
 * [PatternSpaceClientError.FeatureUnavailable], and nothing is sent.
 */
public class CalibrationNamespace internal constructor(private val session: JSONRPCSession) {
    /** Reads the host's capabilities once for each connection. */
    public suspend fun isUploadSupported(): Boolean = session.capabilities().features.calibrationLUTUpload == true

    /** Starts an upload. A host that already has the LUT answers `cached`, and needs no chunks. */
    public suspend fun beginLUTUpload(size: Int, sha256: String): BeginLUTUploadResult {
        val begin = request<BeginLUTUploadResult>("calibration.beginLUTUpload", JSONValue.encode(BeginLUTUploadParams(size, sha256)))
        if (!begin.cached && begin.uploadId == null) {
            throw PatternSpaceClientError.InvalidResponse("the host began an upload without an upload id")
        }
        return begin
    }

    /**
     * Sends one chunk.
     *
     * @param index counts from zero
     * @param data whole RGB samples, at most [CalibrationLUTLimits.CHUNK_BYTES]
     * @return how many bytes the host has received so far
     */
    public suspend fun uploadLUTChunk(uploadId: String, index: Int, data: ByteArray): Int {
        requireUploadSupport()
        val problem = when {
            index < 0 -> "a chunk index must not be negative"
            data.size > CalibrationLUTLimits.CHUNK_BYTES -> "a chunk must not exceed ${CalibrationLUTLimits.CHUNK_BYTES} bytes"
            data.isEmpty() -> "a chunk must not be empty"
            data.size % 12 != 0 -> "a chunk must hold whole RGB samples"
            else -> null
        }
        if (problem != null) throw PatternSpaceClientError.InvalidArgument(problem)
        val params = UploadLUTChunkParams(uploadId, index, Base64.getEncoder().encodeToString(data))
        return request<UploadLUTChunkResult>("calibration.uploadLUTChunk", JSONValue.encode(params)).received
    }

    /** Completes an upload. [uploadId] is null when the host already had the LUT. */
    public suspend fun commitLUTUpload(uploadId: String?, sha256: String, name: String?, apply: Boolean): CalibrationLUTStatus {
        val params = CommitLUTUploadParams(uploadId, sha256, name, apply)
        return request<CalibrationLUTStatusResult>("calibration.commitLUTUpload", JSONValue.encode(params)).calibrationLUT
    }

    /** Removes the active LUT. */
    public suspend fun clearLUT(): CalibrationLUTStatus =
        request<CalibrationLUTStatusResult>("calibration.clearLUT", jsonObjectOf()).calibrationLUT

    /**
     * Uploads a LUT, or only selects it when the host already has it. If the connection fails, start
     * again from the beginning: a new connection cannot continue an upload.
     *
     * @param size 17, 33 or 65
     * @param rgb `3 · size³` numbers from 0 to 1 in `.cube` order, red changing fastest
     * @param apply whether the host applies the LUT to patches at once
     * @param requestIntervalMillis pause between chunks
     * @param progress called after each chunk
     * @throws LUTUploadError for samples that cannot be sent, before anything is sent
     */
    public suspend fun uploadLUT(
        size: Int,
        rgb: FloatArray,
        name: String?,
        apply: Boolean,
        requestIntervalMillis: Long = 20,
        progress: ((sent: Int, total: Int) -> Unit)? = null,
    ): CalibrationLUTStatus = uploadLUT(size, rgb, name, apply, requestIntervalMillis, progress, ::delay)

    internal suspend fun uploadLUT(
        size: Int,
        rgb: FloatArray,
        name: String?,
        apply: Boolean,
        requestIntervalMillis: Long,
        progress: ((sent: Int, total: Int) -> Unit)?,
        sleep: suspend (Long) -> Unit,
    ): CalibrationLUTStatus {
        val payload = LUTUploadEncoding.payload(rgb, size)
        val hash = LUTUploadEncoding.sha256Hex(payload)
        val begin = beginLUTUpload(size, hash)
        val uploadId = if (begin.cached) null else begin.uploadId
        if (uploadId != null) {
            val chunks = LUTUploadEncoding.chunks(payload)
            chunks.forEachIndexed { index, chunk ->
                if (index > 0) sleep(requestIntervalMillis)
                uploadLUTChunk(uploadId, index, chunk)
                progress?.invoke(index + 1, chunks.size)
            }
        }
        return commitLUTUpload(uploadId, hash, name, apply)
    }

    private suspend fun requireUploadSupport() {
        if (!isUploadSupported()) throw unsupported()
    }

    private suspend inline fun <reified T> request(method: String, params: JSONValue): T {
        requireUploadSupport()
        try {
            return session.request<T>(method, params)
        } catch (error: PSDispatchError) {
            throw if (error.code == PSErrorCode.METHOD_NOT_FOUND) unsupported() else error
        }
    }

    private fun unsupported() = PatternSpaceClientError.FeatureUnavailable("calibrationLUTUpload")
}
