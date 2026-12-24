package com.patternspace.sdk.core.json

public enum class PSErrorCode(public val rawValue: Int, public val defaultMessage: String) {
    PARSE_ERROR(-32700, "Parse error"),
    INVALID_REQUEST(-32600, "Invalid request"),
    METHOD_NOT_FOUND(-32601, "Method not found"),
    INVALID_PARAMS(-32602, "Invalid params"),
    INTERNAL_ERROR(-32603, "Internal error"),
    PATTERN_NOT_FOUND(-32002, "Pattern not found"),
    DISPLAY_ERROR(-32003, "Display error"),
    INVALID_BIT_DEPTH(-32004, "Invalid bit depth"),
    SOURCE_NOT_ACTIVE(-32005, "Source not active"),
    RATE_LIMIT_EXCEEDED(-32006, "Rate limit exceeded"),
    DISPLAY_NOT_FOUND(-32007, "Display not found"),
    PEAK_WHITE_OUT_OF_RANGE(-32008, "Peak White out of range"),
    NOT_AUTHORIZED(-32009, "Not authorized"),
    DISPLAY_SELECTION_MISMATCH(-32011, "Display selection mismatch"),
    OUTPUT_COLOR_PRESET_UNSUPPORTED(-32012, "Output color preset unsupported"),
    OUTPUT_NOT_CONFIRMED(-32013, "Output not confirmed"),
    ;

    public companion object {
        public fun fromRawValue(value: Int): PSErrorCode? = entries.firstOrNull { it.rawValue == value }
    }
}

public class PSDispatchError(
    public val code: PSErrorCode,
    override val message: String = code.defaultMessage,
    public val data: JSONValue? = null,
) : Exception(message) {
    /**
     * The failure's `data.reason`, when the host sent one. The SDK sends `badSize`, `badHash`,
     * `badChunk`, `outOfOrder`, `badRangeScaling` and `rangeScalingUnsupported`; a host may add its own.
     */
    public val reason: String? get() = data?.objectValue?.get("reason")?.stringValue
}
