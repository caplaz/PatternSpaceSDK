@file:UseSerializers(StrictInt::class, StrictLong::class, StrictULong::class, StrictDouble::class, StrictBoolean::class)

package com.patternspace.sdk.core.models

import com.patternspace.sdk.core.json.StrictBoolean
import com.patternspace.sdk.core.json.StrictDouble
import com.patternspace.sdk.core.json.StrictInt
import com.patternspace.sdk.core.json.StrictLong
import com.patternspace.sdk.core.json.StrictULong
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** Producer of the content that is on the output, also while it is blanked. */
@Serializable
public enum class PSOutputOwner(public val rawValue: String) {
    @SerialName("none")
    NONE("none"),

    @SerialName("colourSpace")
    COLOUR_SPACE("colourSpace"),

    @SerialName("calman")
    CALMAN("calman"),

    @SerialName("pGenerator")
    P_GENERATOR("pGenerator"),

    @SerialName("jsonClient")
    JSON_CLIENT("jsonClient"),

    @SerialName("local")
    LOCAL("local"),
}

/** Why the output is blanked. */
@Serializable
public enum class PSOutputBlankReason(public val rawValue: String) {
    @SerialName("manual")
    MANUAL("manual"),

    @SerialName("idle")
    IDLE("idle"),

    @SerialName("remote")
    REMOTE("remote"),
}

/** Why the latest blank could not be confirmed. */
@Serializable
public enum class PSOutputFailure(public val rawValue: String) {
    /** The blank never reached the selected display. */
    @SerialName("notPresented")
    NOT_PRESENTED("notPresented"),

    /** The state of the output is unknown and somebody has to recover it. */
    @SerialName("outputUnknown")
    OUTPUT_UNKNOWN("outputUnknown"),
}

/**
 * Who owns the output and whether it is blanked. Part of `output.blank`, `output.resume`,
 * `device.status`, `device.statusChanged` and `connectionReady`.
 *
 * [revision] orders statuses only within one [epoch]. An epoch is an opaque UUID string that the
 * host creates each time its server starts; epochs have no order.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class OutputStatus(
    /** Owner of the underlying content, not the one that asked for the blank. */
    val owner: PSOutputOwner,
    /** Whether the very connection that produced the content is still open. */
    val ownerConnected: Boolean,
    /** Who asked for the pending or active blank. */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val blankRequester: PSOutputOwner? = null,
    /** Reason of a confirmed blank; null while it is pending. */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val blanked: PSOutputBlankReason? = null,
    /** A blank was requested but is not confirmed yet. */
    val blankPending: Boolean,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val failure: PSOutputFailure? = null,
    /** Null when the output is never blanked for being idle. */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val idleBlankSeconds: Int? = null,
    val epoch: String,
    val revision: ULong,
)
