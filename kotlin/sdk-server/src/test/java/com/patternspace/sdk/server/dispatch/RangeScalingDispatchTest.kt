package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.models.RangeScaling
import com.patternspace.sdk.server.MockDelegate
import com.patternspace.sdk.server.dispatch
import com.patternspace.sdk.server.errorReason
import com.patternspace.sdk.server.get
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RangeScalingDispatchTest {
    private val color = """"r":1,"g":1,"b":1,"bitDepth":10"""
    private val patch = """"background":{"r":0,"g":0,"b":0},"rectangles":[{"color":{"r":1,"g":1,"b":1},"x":0,"y":0,"width":1,"height":1}],"bitDepth":10"""
    private val unscaled = ""","rangeScaling":"none""""
    private val supporting = MockDelegate().also {
        it.supportsRangeScalingControl = true
        it.supportsSignalProbe = true
    }

    private fun send(host: MockDelegate, method: String, members: String) = dispatch(host, method, "{$members}")
    private val JSONValue.echoed get() = this["result"]["rangeScaling"]?.stringValue

    @Test fun fullFieldColorPassesTheFieldToTheHostAndEchoesIt() {
        assertEquals("none", send(supporting, "pattern.displayColor", color + unscaled).echoed)
        assertEquals(RangeScaling.UNSCALED, supporting.displayedColorScaling)
    }

    @Test fun sizedColorPassesTheFieldInThePatch() {
        assertEquals("none", send(supporting, "pattern.displayColor", """$color,"size":10$unscaled""").echoed)
        assertEquals(RangeScaling.UNSCALED, supporting.displayedPatch?.rangeScaling)
    }

    @Test fun patchPassesTheFieldToTheHostAndEchoesIt() {
        assertEquals("none", send(supporting, "pattern.displayPatch", patch + unscaled).echoed)
        assertEquals(RangeScaling.UNSCALED, supporting.displayedPatch?.rangeScaling)
    }

    @Test fun probePassesTheFieldToTheHostAndEchoesIt() {
        assertEquals("none", send(supporting, "pattern.displayProbe", """$patch$unscaled,"expectedContextGuard":"g"""").echoed)
        assertEquals(RangeScaling.UNSCALED, supporting.signalProbeParams?.patch?.rangeScaling)
    }

    @Test fun requestsWithoutTheFieldKeepTheEmptyResult() {
        assertEquals(jsonObjectOf(), send(supporting, "pattern.displayPatch", patch)["result"])
        assertNull(supporting.displayedPatch!!.rangeScaling)
    }

    @Test fun hostWithoutSupportRejectsUnscaledInsteadOfScalingSilently() {
        val host = MockDelegate()
        for ((method, body) in listOf("pattern.displayColor" to color, "pattern.displayPatch" to patch)) {
            assertEquals("rangeScalingUnsupported", send(host, method, body + unscaled).errorReason)
        }
        assertNull(host.displayedColor)
        assertNull(host.displayedPatch)
    }

    @Test fun hostWithoutSupportStillAcceptsOutputScaling() {
        val host = MockDelegate()
        assertEquals("output", send(host, "pattern.displayColor", """$color,"rangeScaling":"output"""").echoed)
        assertNotNull(host.displayedColor)
    }

    @Test fun malformedFieldIsRejected() {
        for (value in listOf("\"full\"", "1", "true")) {
            assertEquals("badRangeScaling", send(supporting, "pattern.displayColor", """$color,"rangeScaling":$value""").errorReason)
        }
        assertNull(supporting.displayedColor)
    }

    @Test fun nullFieldCountsAsAbsent() =
        assertEquals(jsonObjectOf(), send(supporting, "pattern.displayColor", """$color,"rangeScaling":null""")["result"])

    @Test fun capabilityFlagFollowsTheHost() {
        for (supported in listOf(true, false)) {
            val host = MockDelegate().also { it.supportsRangeScalingControl = supported }
            val capabilities = host.capabilitiesResult
            host.capabilitiesResult = capabilities.copy(features = capabilities.features.copy(rangeScalingControl = true))
            val flag = dispatch(host, "capabilities.list")["result"]["features"]["rangeScalingControl"]
            assertEquals(if (supported) JSONValue.Bool(true) else null, flag)
        }
    }
}
