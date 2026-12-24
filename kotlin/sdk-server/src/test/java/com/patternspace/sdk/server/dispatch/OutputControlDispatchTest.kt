package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.models.OutputStatus
import com.patternspace.sdk.server.MinimalDelegate
import com.patternspace.sdk.server.MockDelegate
import com.patternspace.sdk.server.OutputRequestContext
import com.patternspace.sdk.server.PatternSpaceServer
import com.patternspace.sdk.server.dispatch
import com.patternspace.sdk.server.errorCode
import com.patternspace.sdk.server.get
import com.patternspace.sdk.server.request
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.util.UUID

class OutputControlDispatchTest {
    private val outputMethods = listOf("output.blank", "output.resume")
    private fun MockDelegate.outputCalls() = contexts("blank").size + contexts("resume").size

    @Test fun routeManifestListsOutputNamespace() =
        assertEquals(listOf("blank", "resume"), PatternSpaceServer.routeManifest["output"]?.sorted())

    @Test fun outputNotConfirmedUsesUnusedCode() {
        assertEquals(-32013, PSErrorCode.OUTPUT_NOT_CONFIRMED.rawValue)
        assertEquals("Output not confirmed", PSErrorCode.OUTPUT_NOT_CONFIRMED.defaultMessage)
    }

    @Test fun outputMethodsAcceptEmptyParams() {
        for (params in listOf(null, "{}", "[]")) for (method in outputMethods) {
            val mock = MockDelegate()
            val result = dispatch(mock, method, params)["result"]
            assertEquals(mock.outputStatus.epoch, result["epoch"]?.stringValue)
            assertEquals(mock.outputStatus.revision.toLong(), result["revision"]?.longValue)
            assertEquals(1, mock.outputCalls())
        }
    }

    @Test fun outputMethodsRejectNonEmptyOrScalarParams() {
        for (params in listOf("""{"force":true}""", "[1]", "null", "1", "\"x\"", "true")) for (method in outputMethods) {
            val mock = MockDelegate()
            assertEquals("$method $params", -32602, dispatch(mock, method, params).errorCode)
            assertEquals(0, mock.outputCalls())
        }
    }

    @Test fun outputMethodsRequireActiveSource() {
        for (method in outputMethods) {
            val mock = MockDelegate().also { it.isSourceActive = false }
            assertEquals(-32005, dispatch(mock, method).errorCode)
            assertEquals(0, mock.outputCalls())
        }
    }

    @Test fun blankEncodesReturnedStatus() {
        val mock = MockDelegate()
        assertEquals(mock.outputStatus, dispatch(mock, "output.blank")["result"]!!.decodeAs<OutputStatus>())
    }

    @Test fun blankFailureMapsToOutputNotConfirmed() {
        val mock = MockDelegate().also { it.outputError = PSDispatchError(PSErrorCode.OUTPUT_NOT_CONFIRMED) }
        for (method in outputMethods) assertEquals(-32013, dispatch(mock, method, null).errorCode)
    }

    @Test fun requestIdentityReachesEveryOutputWrite() {
        val mock = MockDelegate()
        val context = OutputRequestContext(UUID.randomUUID())
        val rectangle = """{"color":{"r":1.0,"g":0.0,"b":0.0},"x":0.0,"y":0.0,"width":1.0,"height":1.0}"""
        val requests = listOf(
            "pattern.display" to """{"patternId":"Color-One-Red"}""",
            "pattern.displayColor" to """{"r":1.0,"g":0.0,"b":0.0,"bitDepth":10}""",
            "pattern.displayColor" to """{"r":1.0,"g":0.0,"b":0.0,"bitDepth":10,"size":10}""",
            "pattern.displayPatch" to """{"background":{"r":0.0,"g":0.0,"b":0.0},"rectangles":[$rectangle],"bitDepth":10}""",
            "pattern.clear" to "{}", "output.blank" to "{}", "output.resume" to "{}",
        )
        for ((method, params) in requests) assertNotNull(method, dispatch(mock, method, params, context)["result"])
        val calls = listOf("pattern", "color", "patch", "clear", "blank", "resume").associateWith { mock.contexts(it) }
        assertEquals(calls.mapValues { (method, _) -> List(if (method == "patch") 2 else 1) { context } }, calls)
    }

    @Test fun distinctClientsKeepDistinctIdentities() {
        val mock = MockDelegate()
        val contexts = List(2) { OutputRequestContext(UUID.randomUUID()) }
        val dispatcher = JSONRPCDispatcher(mock)
        runBlocking(Dispatchers.Default) {
            contexts.map { async { dispatcher.dispatch(request("output.blank", null), it) } }.awaitAll()
        }
        assertEquals(contexts.toSet(), mock.contexts("blank").toSet())
    }

    @Test fun unsupportedHostReturnsMethodNotFound() {
        for (method in outputMethods) assertEquals(-32601, dispatch(MinimalDelegate(), method).errorCode)
    }
}
