package com.patternspace.sdk.client.namespaces

import com.patternspace.sdk.client.PatternSpaceClientError
import com.patternspace.sdk.client.transport.JSONRPCSession
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonDouble
import com.patternspace.sdk.core.json.jsonInt
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatchRectangle
import com.patternspace.sdk.core.models.PatternInfo
import com.patternspace.sdk.core.models.RangeScaling
import com.patternspace.sdk.core.models.SignalProbeParams
import kotlinx.serialization.Serializable

/** `pattern.*` */
public class PatternNamespace internal constructor(private val session: JSONRPCSession) {
    /** Shows a pattern from the host's catalog. */
    public suspend fun display(id: String) {
        session.call("pattern.display", jsonObjectOf("patternId" to id.jsonString()))
    }

    /**
     * Shows one color.
     *
     * @param size percentage of the screen area for a centered patch, as in CalMAN; null fills the screen
     * @param rangeScaling [RangeScaling.UNSCALED] uses the values as output codes. The host must
     *   support it (`rangeScalingControl`), or the call fails before anything is sent.
     */
    public suspend fun displayColor(
        color: PSColor,
        bitDepth: BitDepth,
        size: Double? = null,
        rangeScaling: RangeScaling? = null,
    ) {
        val params = jsonObjectOf(
            "r" to color.r.jsonDouble(), "g" to color.g.jsonDouble(), "b" to color.b.jsonDouble(),
            "bitDepth" to bitDepth.rawValue.jsonInt(), "size" to size?.jsonDouble(),
            "rangeScaling" to rangeScaling?.rawValue?.jsonString(),
        )
        show("pattern.displayColor", params, rangeScaling)
    }

    /** Shows rectangles over a background. Their positions are fractions of the display area. */
    public suspend fun displayPatch(
        background: PSColor,
        rectangles: List<PatchRectangle>,
        bitDepth: BitDepth,
        rangeScaling: RangeScaling? = null,
    ) {
        val params = PatchParams(background, rectangles, bitDepth, rangeScaling)
        show("pattern.displayPatch", JSONValue.encode(params), rangeScaling)
    }

    /**
     * Shows a patch only while the host's state still matches the guard from a signal snapshot.
     * Check the `signalProbe` capability first. Cancelling does not take back a patch already sent.
     */
    public suspend fun displayProbe(params: SignalProbeParams) {
        if (!SignalProbeParams.isValidGuard(params.expectedContextGuard)) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "Malformed expectedContextGuard")
        }
        show("pattern.displayProbe", JSONValue.encode(params), params.patch.rangeScaling)
    }

    /** Clears the pattern a client showed. */
    public suspend fun clear() {
        session.call("pattern.clear")
    }

    public suspend fun list(category: String? = null, subcategory: String? = null): List<PatternInfo> =
        session.request<PatternList>(
            "pattern.list",
            jsonObjectOf("category" to category?.jsonString(), "subcategory" to subcategory?.jsonString()),
        ).patterns

    public suspend fun get(id: String): PatternInfo =
        session.request("pattern.get", jsonObjectOf("patternId" to id.jsonString()))

    /**
     * An older host would ignore the field and scale the values. So an unscaled request goes only to
     * a host that supports it, and counts as shown only when the answer confirms it.
     */
    private suspend fun show(method: String, params: JSONValue, rangeScaling: RangeScaling?) {
        val unscaled = rangeScaling == RangeScaling.UNSCALED
        if (unscaled && session.capabilities().features.rangeScalingControl != true) {
            throw PatternSpaceClientError.FeatureUnavailable("rangeScalingControl")
        }
        val result = session.call(method, params)
        if (unscaled && result.objectValue?.get("rangeScaling")?.stringValue != RangeScaling.UNSCALED.rawValue) {
            throw PatternSpaceClientError.InvalidResponse("the host did not confirm unscaled output")
        }
    }
}

@Serializable
internal class PatternList(val patterns: List<PatternInfo>)
