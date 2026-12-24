package com.patternspace.sdk.client.namespaces

import com.patternspace.sdk.client.PatternSpaceClient
import com.patternspace.sdk.client.PatternSpaceClientError
import com.patternspace.sdk.client.TestWebSocketServer
import com.patternspace.sdk.client.capabilities
import com.patternspace.sdk.client.failure
import com.patternspace.sdk.client.get
import com.patternspace.sdk.client.withHost
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.RangeScaling
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RangeScalingClientTest {
    private val white = PSColor(1.0, 1.0, 1.0)

    private fun host(supported: Boolean, patchResult: String, body: suspend (TestWebSocketServer, PatternSpaceClient) -> Unit) = runBlocking {
        val features = if (supported) mapOf("rangeScalingControl" to true) else emptyMap()
        withHost({ if (it["method"]?.stringValue == "capabilities.list") capabilities(features) else """"result":$patchResult""" }, body)
    }

    @Test fun unscaledIsRefusedBeforeSendingToAHostWithoutTheFlag() = host(supported = false, "{}") { server, client ->
        val error = failure<PatternSpaceClientError> {
            client.pattern.displayColor(white, BitDepth.TEN, rangeScaling = RangeScaling.UNSCALED)
        }
        assertEquals(PatternSpaceClientError.FeatureUnavailable("rangeScalingControl"), error)
        assertEquals(listOf("capabilities.list"), server.methods())
    }

    @Test fun unscaledIsSentAndConfirmed() = host(supported = true, """{"rangeScaling":"none"}""") { server, client ->
        client.pattern.displayColor(white, BitDepth.TEN, rangeScaling = RangeScaling.UNSCALED)
        client.pattern.displayPatch(white, emptyList(), BitDepth.TEN, RangeScaling.UNSCALED)
        assertEquals(listOf("none", "none"), server.requests().mapNotNull { it["params"]["rangeScaling"]?.stringValue })
    }

    @Test fun aReplyThatDoesNotConfirmUnscaledIsAnError() = host(supported = true, "{}") { _, client ->
        val error = failure<PatternSpaceClientError> {
            client.pattern.displayColor(white, BitDepth.TEN, rangeScaling = RangeScaling.UNSCALED)
        }
        assertEquals(PatternSpaceClientError.InvalidResponse("the host did not confirm unscaled output"), error)
    }

    @Test fun patchesWithoutTheFieldAskForNoCapabilities() = host(supported = false, "{}") { server, client ->
        client.pattern.displayColor(white, BitDepth.TEN)
        assertEquals(listOf("pattern.displayColor"), server.methods())
    }
}
