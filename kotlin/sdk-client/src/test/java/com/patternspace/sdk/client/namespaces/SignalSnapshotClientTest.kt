package com.patternspace.sdk.client.namespaces

import com.patternspace.sdk.client.PatternSpaceClient
import com.patternspace.sdk.client.PatternSpaceClientError
import com.patternspace.sdk.client.failure
import com.patternspace.sdk.client.withHost
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.models.SignalCaptureInterval
import com.patternspace.sdk.core.models.SignalFieldEvidence
import com.patternspace.sdk.core.models.SignalSnapshotEvidence
import com.patternspace.sdk.core.models.SignalSnapshotIdentity
import com.patternspace.sdk.core.models.SignalSnapshotResponse
import com.patternspace.sdk.core.models.SignalSnapshotValidationError
import com.patternspace.sdk.core.models.SignalStageEvidence
import com.patternspace.sdk.core.models.SignalToken
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Swift runs the first two with two system transports. Kotlin has one. */
class SignalSnapshotClientTest {
    private fun snapshot(schemaVersion: Int = 1, appMapping: SignalStageEvidence = SignalStageEvidence()) = SignalSnapshotResponse(
        SignalSnapshotEvidence(
            schemaVersion = schemaVersion, identity = SignalSnapshotIdentity("epoch", 1u),
            capture = SignalCaptureInterval(1.0, 2.0), freshness = SignalToken.current, appMapping = appMapping,
        ),
    )

    private fun host(json: String, body: suspend (PatternSpaceClient) -> Unit) =
        runBlocking { withHost({ """"result":$json""" }) { _, client -> body(client) } }

    @Test fun bothTransportsReceiveSnapshotLargerThan64KiB() {
        val field = SignalFieldEvidence("description", SignalToken.appReported, text = "a".repeat(100_000))
        val response = snapshot(appMapping = SignalStageEvidence(SignalToken.available, fields = listOf(field)))
        val json = JSONValue.stringify(JSONValue.encode(response))
        assertTrue(json.length in 65_537 until SignalSnapshotResponse.MAXIMUM_PAYLOAD_BYTES)
        host(json) { assertEquals(response, it.device.signalSnapshot()) }
    }

    @Test fun actualClientRejectsUnsupportedMajorSchema() = host(JSONValue.stringify(JSONValue.encode(snapshot(2)))) { client ->
        val error = failure<SignalSnapshotValidationError> { client.device.signalSnapshot() }
        assertEquals("Unsupported snapshot schema 2", error.message)
    }

    // Kotlin only

    @Test fun anIncompleteSnapshotIsAnInvalidResponse() = host("""{"evidence":{"schemaVersion":1}}""") { client ->
        failure<PatternSpaceClientError.InvalidResponse> { client.device.signalSnapshot() }
    }
}
