package com.patternspace.sdk.client.namespaces

import com.patternspace.sdk.client.LUTUploadEncoding
import com.patternspace.sdk.client.LUTUploadError
import com.patternspace.sdk.client.PatternSpaceClient
import com.patternspace.sdk.client.PatternSpaceClientError
import com.patternspace.sdk.client.TestWebSocketServer
import com.patternspace.sdk.client.capabilities
import com.patternspace.sdk.client.failure
import com.patternspace.sdk.client.get
import com.patternspace.sdk.client.poll
import com.patternspace.sdk.client.withHost
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.models.CalibrationLUTLimits
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class CalibrationNamespaceTest {
    /** How the scripted host answers. */
    private class Script(
        val features: Map<String, Boolean> = mapOf("calibrationLUTUpload" to true),
        val begin: String = """"result":{"cached":false,"uploadId":"upload-1","chunkCount":2,"chunkBytes":45000}""",
        val failChunkIndex: Int? = null,
        val capabilitiesDelayMillis: Long = 0,
    ) : (JSONValue) -> String? {
        override fun invoke(request: JSONValue): String? = when (request["method"]?.stringValue) {
            "capabilities.list" -> {
                Thread.sleep(capabilitiesDelayMillis)
                capabilities(features)
            }
            "calibration.beginLUTUpload" -> begin
            "calibration.uploadLUTChunk" ->
                if (request["params"]["index"]?.intValue == failChunkIndex) {
                    """"error":{"code":-32603,"message":"chunk rejected"}"""
                } else {
                    """"result":{"received":45000}"""
                }
            "calibration.commitLUTUpload", "calibration.clearLUT" -> """"result":{"calibrationLUT":{"state":"active",""" +
                """"name":"a.cube","checksum":"ab","blockedReason":null,"sdiOutput":null}}"""
            else -> """"error":{"code":-32601,"message":"Method not found"}"""
        }
    }

    private fun host(script: Script = Script(), body: suspend (TestWebSocketServer, PatternSpaceClient) -> Unit) =
        runBlocking { withHost(script, body) }

    private fun ramp(vararg first: Float) = FloatArray(3 * 17 * 17 * 17) { first.getOrElse(it) { _ -> it % 1000 / 1000f } }
    private val hash = "a".repeat(64)

    @Test fun oldHostReportsUploadUnsupported() = host(Script(features = emptyMap())) { server, client ->
        assertFalse(client.calibration.isUploadSupported())
        val error = failure<PatternSpaceClientError> { client.calibration.uploadLUT(17, ramp(), name = null, apply = false) }
        assertEquals(PatternSpaceClientError.FeatureUnavailable("calibrationLUTUpload"), error)
        assertEquals(listOf("capabilities.list"), server.methods())
    }

    @Test fun methodNotFoundMapsToFeatureUnavailable() =
        host(Script(begin = """"error":{"code":-32601,"message":"Method not found"}""")) { _, client ->
            val error = failure<PatternSpaceClientError> { client.calibration.beginLUTUpload(17, hash) }
            assertEquals(PatternSpaceClientError.FeatureUnavailable("calibrationLUTUpload"), error)
        }

    @Test fun capabilitiesAreReadOnce() = host { server, client ->
        assertTrue(client.calibration.isUploadSupported())
        assertTrue(client.calibration.isUploadSupported())
        assertEquals(listOf("capabilities.list"), server.methods())
    }

    @Test fun concurrentFeatureChecksReadCapabilitiesOnce() = host(Script(capabilitiesDelayMillis = 200)) { server, client ->
        val answers = coroutineScope { List(5) { async { client.calibration.isUploadSupported() } }.awaitAll() }
        assertEquals(List(5) { true }, answers)
        assertEquals(listOf("capabilities.list"), server.methods())
    }

    @Test fun capabilitiesAreReadAgainAfterAReconnect() = host { server, client ->
        assertTrue(client.calibration.isUploadSupported())
        // The next host is an older one, without the feature.
        server.responder = Script(features = emptyMap())
        client.connect()
        assertFalse(client.calibration.isUploadSupported())
        assertEquals(listOf("capabilities.list"), server.methods(1))
    }

    @Test fun theHostsFailureReasonReachesTheCaller() {
        val begin = """"error":{"code":-32602,"message":"sha256 must be lowercase hex","data":{"reason":"badHash"}}"""
        host(Script(begin = begin)) { _, client ->
            val error = failure<PSDispatchError> { client.calibration.beginLUTUpload(17, "A".repeat(64)) }
            assertEquals(PSErrorCode.INVALID_PARAMS, error.code)
            assertEquals("badHash", error.reason)
        }
    }

    @Test fun aMalformedBeginAnswerIsNotReportedAsUnsupported() =
        host(Script(begin = """"result":{"cached":false}""")) { _, client ->
            val error = failure<PatternSpaceClientError> { client.calibration.beginLUTUpload(17, hash) }
            assertEquals(PatternSpaceClientError.InvalidResponse("the host began an upload without an upload id"), error)
        }

    private suspend fun assertRefuses(client: PatternSpaceClient, detail: String, index: Int, size: Int) {
        val error = failure<PatternSpaceClientError> { client.calibration.uploadLUTChunk("upload-1", index, ByteArray(size)) }
        assertEquals(PatternSpaceClientError.InvalidArgument(detail), error)
    }

    @Test fun aChunkThatWouldNotFitAFrameIsRefusedBeforeItIsSent() = host { server, client ->
        assertRefuses(client, "a chunk must not exceed 45000 bytes", index = 0, size = CalibrationLUTLimits.CHUNK_BYTES + 12)
        assertEquals(listOf("capabilities.list"), server.methods())
    }

    @Test fun malformedChunksAreRefusedBeforeTheyAreSent() = host { server, client ->
        assertRefuses(client, "a chunk index must not be negative", index = -1, size = 12)
        assertRefuses(client, "a chunk must not be empty", index = 0, size = 0)
        assertRefuses(client, "a chunk must hold whole RGB samples", index = 0, size = 13)
        assertEquals(listOf("capabilities.list"), server.methods())
    }

    @Test fun uploadLUTRejectsBadInputBeforeAnyRequest() = host { server, client ->
        poll("the client is connected") { server.connectionCount == 1 }
        for (input in listOf(ramp().copyOf(14_738), ramp(1.0001f), ramp(-0.0001f), ramp(Float.NaN))) {
            failure<LUTUploadError> { client.calibration.uploadLUT(17, input, name = null, apply = false) }
        }
        assertEquals(emptyList<String>(), server.methods())
    }

    @Test fun cachedBeginSkipsTransfer() = host(Script(begin = """"result":{"cached":true}""")) { server, client ->
        assertEquals("active", client.calibration.uploadLUT(17, ramp(), name = "a.cube", apply = true).state)
        assertEquals(listOf("capabilities.list", "calibration.beginLUTUpload", "calibration.commitLUTUpload"), server.methods())
        val commit = server.requests().last()["params"]
        assertNull(commit["uploadId"])
        assertEquals(true, commit["apply"]?.boolValue)
    }

    @Test fun chunksAreSentInOrderWithPacing() = host { server, client ->
        val pauses = mutableListOf<Long>()
        val progress = mutableListOf<Pair<Int, Int>>()
        client.calibration.uploadLUT(
            17, ramp(), name = null, apply = false, requestIntervalMillis = 20,
            progress = { sent, total -> progress += sent to total }, sleep = { pauses += it },
        )
        assertEquals(listOf(0, 1), chunks(server).map { it["index"]?.intValue })
        assertEquals(listOf(20L), pauses)
        assertEquals(listOf(1 to 2, 2 to 2), progress)
    }

    @Test fun serverErrorStopsUpload() = host(Script(failChunkIndex = 1)) { server, client ->
        failure<PSDispatchError> { client.calibration.uploadLUT(17, ramp(), name = null, apply = false) }
        assertFalse("calibration.commitLUTUpload" in server.methods())
        assertEquals(2, chunks(server).size)
    }

    @Test fun uploadLUTSendsTheWholePayload() = host { server, client ->
        client.calibration.uploadLUT(17, ramp(), name = null, apply = false)
        val sent = chunks(server).map { Base64.getDecoder().decode(it["data"]?.stringValue) }.reduce(ByteArray::plus)
        assertArrayEquals(LUTUploadEncoding.payload(ramp(), 17), sent)
    }

    @Test fun clearLUTReturnsTheHostStatus() = host { _, client ->
        assertEquals("active", client.calibration.clearLUT().state)
    }

    private fun chunks(server: TestWebSocketServer): List<JSONValue?> =
        server.requests().filter { it["method"]?.stringValue == "calibration.uploadLUTChunk" }.map { it["params"] }

    // Kotlin only

    @Test fun dropMidUploadFailsAndDoesNotResume() = runBlocking {
        lateinit var server: TestWebSocketServer
        val script = Script()
        val dropsAtFirstChunk = { request: JSONValue ->
            if (request["method"]?.stringValue == "calibration.uploadLUTChunk" && server.connectionCount == 1) {
                server.closeClient(0)
                null
            } else {
                script(request)
            }
        }
        withHost({ null }) { host, client ->
            server = host
            host.responder = dropsAtFirstChunk
            val error = failure<PatternSpaceClientError> { client.calibration.uploadLUT(17, ramp(), name = null, apply = true) }
            assertEquals(PatternSpaceClientError.Disconnected, error)
            poll("the client is connected again") { host.connectionCount == 2 }
            assertEquals(emptyList<String>(), host.methods(1))
            client.calibration.uploadLUT(17, ramp(), name = null, apply = true)
            assertEquals(1, host.methods(1).count { it == "calibration.commitLUTUpload" })
        }
    }
}
