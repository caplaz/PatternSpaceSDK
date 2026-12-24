package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.SignalSnapshotResponse
import com.patternspace.sdk.server.MinimalDelegate
import com.patternspace.sdk.server.MockDelegate
import com.patternspace.sdk.server.PatternSpaceServer
import com.patternspace.sdk.server.dispatch
import com.patternspace.sdk.server.errorCode
import com.patternspace.sdk.server.get
import com.patternspace.sdk.server.request
import com.patternspace.sdk.server.snapshot
import com.patternspace.sdk.server.testContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalDispatchTest {
    private val patch = """"background":{"r":0,"g":0,"b":0},"rectangles":[{"color":{"r":1,"g":0,"b":0},"x":0,"y":0,"width":1,"height":1}],"bitDepth":10"""
    private val signalMethods = listOf("device.signalSnapshot", "pattern.displayProbe")
    private val host = MockDelegate().also {
        it.supportsSignalSnapshot = true
        it.supportsSignalProbe = true
    }

    private fun probe(guard: String, body: String = patch) =
        dispatch(host, "pattern.displayProbe", """{$body,"expectedContextGuard":${JSONValue.stringify(guard.jsonString())}}""")

    @Test fun snapshotReadsWhileInactiveAndForwardsContext() {
        host.isSourceActive = false
        for (params in listOf("{}", "[]")) {
            host.signalReadContext = null
            assertNotNull(dispatch(host, "device.signalSnapshot", params)["result"]["evidence"])
            assertEquals(testContext, host.signalReadContext)
        }
        assertTrue(host.contexts("patch").isEmpty())
    }

    @Test fun snapshotRejectsNonEmptyParams() {
        for (params in listOf("null", "[1]", """{"extra":1}""", "true")) {
            assertEquals(params, -32602, dispatch(host, "device.signalSnapshot", params).errorCode)
        }
        assertNull(host.signalReadContext)
    }

    @Test fun unsupportedRoutesRemainMethodNotFoundAndOmitted() {
        val old = MockDelegate()
        old.capabilitiesResult = old.capabilitiesResult.copy(
            namespaces = PatternSpaceServer.routeManifest,
            features = old.capabilitiesResult.features.copy(signalSnapshot = true, signalProbe = true),
        )
        for (method in signalMethods) assertEquals(-32601, dispatch(old, method).errorCode)

        val result = dispatch(old, "capabilities.list")["result"]
        fun methods(namespace: String) = result["namespaces"][namespace]!!.arrayValue!!.map { it.stringValue }
        assertFalse("signalSnapshot" in methods("device"))
        assertFalse("displayProbe" in methods("pattern"))
        assertTrue("info" in methods("device"))
        assertNull(result["features"]["signalSnapshot"])
        assertNull(result["features"]["signalProbe"])
    }

    @Test fun probeForwardsValidatedPatchAndGuardWithoutFallback() {
        assertNotNull(probe("opaque-guard")["result"])
        assertEquals(testContext, host.signalProbeContext)
        assertEquals(BitDepth.TEN, host.signalProbeParams?.patch?.bitDepth)
        assertEquals("opaque-guard", host.signalProbeParams?.expectedContextGuard)
        assertTrue(host.contexts("patch").isEmpty())
    }

    @Test fun malformedGuardsRejectedBeforeDelegate() {
        for (guard in listOf("", "white space", "\n", "a".repeat(513))) assertEquals(-32602, probe(guard).errorCode)
        assertNull(host.signalProbeParams)
    }

    @Test fun probeRequiresSourceAndPreservesHostGuardErrors() {
        host.isSourceActive = false
        assertEquals(-32005, probe("guard").errorCode)
        assertNull(host.signalProbeParams)
        host.isSourceActive = true
        for (code in listOf(PSErrorCode.DISPLAY_ERROR, PSErrorCode.NOT_AUTHORIZED)) {
            host.signalError = PSDispatchError(code)
            assertEquals(code.rawValue, probe("guard").errorCode)
        }
    }

    @Test fun probeAndPatchShareValidation() {
        val invalid = patch.replace("\"width\":1", "\"width\":2")
        val code = dispatch(host, "pattern.displayPatch", "{$invalid}").errorCode
        assertNotNull(code)
        assertEquals(code, probe("guard", invalid).errorCode)
        assertNull(host.signalProbeParams)
        assertTrue(host.contexts("patch").isEmpty())
    }

    @Test fun snapshotAcceptsAbsentParamsAndBoundsCompleteRPCResponse() {
        assertNotNull(dispatch(host, "device.signalSnapshot", null)["result"])

        host.signalSnapshotResponse = snapshot("e".repeat(250_000))
        val message = request("device.signalSnapshot", null, id = "\"${"i".repeat(20_000)}\"")
        val answer = runBlocking { JSONRPCDispatcher(host).dispatch(message, testContext) }
        assertTrue(answer.size <= SignalSnapshotResponse.MAXIMUM_PAYLOAD_BYTES)
        assertEquals(-32603, JSONValue.parse(answer).errorCode)
    }

    @Test fun unchangedOldDelegateUsesDefaultUnsupportedHooks() {
        val old = MinimalDelegate()
        assertFalse(old.supportsSignalSnapshot || old.supportsSignalProbe)
        for (method in signalMethods) assertEquals(-32601, dispatch(old, method).errorCode)
    }
}
