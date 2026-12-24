package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.encode
import com.patternspace.sdk.core.roundTrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RangeScalingSchemasTest {
    private val patch = PatchParams(PSColor(0.0, 0.0, 0.0), emptyList(), BitDepth.TEN)
    private val unscaled = patch.copy(rangeScaling = RangeScaling.UNSCALED)

    @Test fun wireValuesAreOutputAndNone() =
        assertEquals(listOf("output", "none"), RangeScaling.entries.map { it.rawValue })

    @Test fun patchParamsOmitTheFieldUnlessSet() = assertFalse("rangeScaling" in encode(patch))

    @Test fun patchParamsRoundTripTheField() {
        assertEquals(unscaled, roundTrip(unscaled))
        assertEquals("none", encode(unscaled)["rangeScaling"]?.stringValue)
    }

    @Test fun signalProbeParamsCarryTheField() =
        assertEquals(RangeScaling.UNSCALED, roundTrip(SignalProbeParams(unscaled, "guard")).patch.rangeScaling)
}
