package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.models.BeginLUTUploadParams
import com.patternspace.sdk.core.models.CalibrationLUTLimits
import com.patternspace.sdk.server.MinimalDelegate
import com.patternspace.sdk.server.MockDelegate
import com.patternspace.sdk.server.OutputRequestContext
import com.patternspace.sdk.server.dispatch
import com.patternspace.sdk.server.errorCode
import com.patternspace.sdk.server.errorReason
import com.patternspace.sdk.server.get
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.UUID

class CalibrationLUTDispatchTest {
    private val mock = MockDelegate()
    private val hash = "a".repeat(64)

    /** 12 bytes: one RGB sample. */
    private val chunk = "AAAAAAAAAAAAAAAA"
    private val calls = listOf(
        "calibration.beginLUTUpload" to """{"size":33,"sha256":"$hash"}""",
        "calibration.uploadLUTChunk" to """{"uploadId":"upload-1","index":0,"data":"$chunk"}""",
        "calibration.commitLUTUpload" to """{"sha256":"$hash"}""",
        "calibration.clearLUT" to "{}",
    )

    private fun begin(size: Int = 17, hash: String = this.hash) =
        dispatch(mock, "calibration.beginLUTUpload", """{"size":$size,"sha256":"$hash"}""")

    private fun upload(data: String, index: Int = 0) =
        dispatch(mock, "calibration.uploadLUTChunk", """{"uploadId":"upload-1","index":$index,"data":"$data"}""")

    private fun commit(params: String) = dispatch(mock, "calibration.commitLUTUpload", params)
    private fun zeros(count: Int) = Base64.getEncoder().encodeToString(ByteArray(count))

    @Test fun unimplementedHostReturnsMethodNotFound() {
        for ((method, params) in calls) assertEquals(method, -32601, dispatch(MinimalDelegate(), method, params).errorCode)
    }

    @Test fun cachedBeginOmitsUploadSessionFields() {
        mock.lutCachedHashes += hash
        val result = begin()["result"]
        assertEquals(true, result["cached"]?.boolValue)
        for (key in listOf("uploadId", "chunkCount", "chunkBytes")) assertNull(key, result[key])
    }

    @Test fun beginRejectsBadSize() {
        for (size in listOf(16, 32, 64, 129)) {
            val answer = begin(size)
            assertEquals(-32602, answer.errorCode)
            assertEquals("badSize", answer.errorReason)
        }
        assertTrue(mock.beginLUTUploadCalls.isEmpty())
    }

    @Test fun beginAcceptsEverySupportedSize() {
        for (size in CalibrationLUTLimits.SIZES) assertNotNull(begin(size)["result"])
        assertEquals(CalibrationLUTLimits.SIZES, mock.beginLUTUploadCalls.map { it.size })
    }

    @Test fun beginRejectsUppercaseOrShortHash() {
        for (bad in listOf("A".repeat(64), "a".repeat(63), "a".repeat(65), "g".repeat(64))) {
            val answer = begin(hash = bad)
            assertEquals(-32602, answer.errorCode)
            assertEquals("badHash", answer.errorReason)
        }
        assertTrue(mock.beginLUTUploadCalls.isEmpty())
    }

    @Test fun commitRejectsBadHash() {
        val answer = commit("""{"sha256":"${hash.uppercase()}"}""")
        assertEquals(-32602, answer.errorCode)
        assertEquals("badHash", answer.errorReason)
        assertTrue(mock.commitLUTUploadCalls.isEmpty())
    }

    @Test fun commitRejectsAMalformedOptionalField() {
        for (field in listOf(""""uploadId":7""", """"name":42""", """"apply":"true"""")) {
            assertEquals(field, -32602, commit("""{"sha256":"$hash",$field}""").errorCode)
        }
        assertTrue(mock.commitLUTUploadCalls.isEmpty())
    }

    @Test fun commitAcceptsAbsentAndNullOptionalFields() {
        assertNotNull(commit("""{"sha256":"$hash"}""")["result"])
        assertNotNull(commit("""{"sha256":"$hash","uploadId":null,"name":null,"apply":null}""")["result"])
        assertEquals(2, mock.commitLUTUploadCalls.size)
    }

    private fun assertBadChunk(data: String) {
        val answer = upload(data)
        assertEquals(-32602, answer.errorCode)
        assertEquals("badChunk", answer.errorReason)
        assertTrue(mock.uploadLUTChunkCalls.isEmpty())
    }

    @Test fun chunkRejectsNonBase64() = assertBadChunk("not base64!!")
    @Test fun chunkRejectsLengthNotMultipleOf12() = assertBadChunk("AAAAAAAAAAAAAAAAAA") // 13 bytes
    @Test fun chunkRejectsOver45000Bytes() = assertBadChunk(zeros(CalibrationLUTLimits.CHUNK_BYTES + 12))

    @Test fun chunkAcceptsExactly45000Bytes() {
        assertNotNull(upload(zeros(CalibrationLUTLimits.CHUNK_BYTES))["result"])
        assertEquals(1, mock.uploadLUTChunkCalls.size)
    }

    @Test fun chunkRejectsNegativeIndex() {
        assertEquals(-32602, upload(chunk, index = -1).errorCode)
        assertTrue(mock.uploadLUTChunkCalls.isEmpty())
    }

    @Test fun validBeginReachesDelegateWithContext() {
        val context = OutputRequestContext(UUID.randomUUID())
        val answer = dispatch(mock, "calibration.beginLUTUpload", """{"size":17,"sha256":"$hash"}""", context)
        assertNotNull(answer["result"])
        assertEquals(listOf(BeginLUTUploadParams(17, hash)), mock.beginLUTUploadCalls)
        assertEquals(listOf(context), mock.contexts("begin"))
    }

    @Test fun newCallsDoNotRequireAnActiveSource() {
        mock.isSourceActive = false
        for ((method, params) in calls) assertNotNull(method, dispatch(mock, method, params)["result"])
    }

    @Test fun clearLUTRejectsParams() {
        assertEquals(-32602, dispatch(mock, "calibration.clearLUT", """{"force":true}""").errorCode)
        assertTrue(mock.contexts("clearLUT").isEmpty())
    }
}
