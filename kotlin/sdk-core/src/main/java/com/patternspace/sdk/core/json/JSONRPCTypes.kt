package com.patternspace.sdk.core.json

public sealed class JSONRPCId {
    public data class StringId(val value: String) : JSONRPCId()
    public data class IntegerId(val value: Long) : JSONRPCId()

    public fun toJsonValue(): JSONValue = when (this) {
        is StringId -> JSONValue.StringValue(value)
        is IntegerId -> JSONValue.IntValue(value)
    }

    public companion object {
        public fun from(value: JSONValue?): JSONRPCId? = when (value) {
            is JSONValue.StringValue -> StringId(value.value)
            is JSONValue.IntValue -> IntegerId(value.value)
            else -> null
        }
    }
}

public data class IncomingRequest(
    val jsonrpc: String,
    val id: JSONRPCId,
    val method: String,
    val params: JSONValue?,
) {
    public companion object {
        /** Null unless `jsonrpc`, `method` and a string or integer `id` are all there. */
        public fun from(value: JSONValue): IncomingRequest? {
            val members = value.objectValue ?: return null
            return IncomingRequest(
                jsonrpc = members["jsonrpc"]?.stringValue ?: return null,
                id = JSONRPCId.from(members["id"]) ?: return null,
                method = members["method"]?.stringValue ?: return null,
                params = members["params"]?.takeIf { it != JSONValue.Null },
            )
        }
    }
}

public data class JSONRPCSuccessResponse(val id: JSONRPCId, val result: JSONValue) {
    public fun toJsonValue(): JSONValue = jsonObjectOf(
        "jsonrpc" to "2.0".jsonString(),
        "id" to id.toJsonValue(),
        "result" to result,
    )
}

public data class JSONRPCErrorPayload(
    val code: Int,
    val message: String,
    val data: JSONValue? = null,
) {
    public fun toJsonValue(): JSONValue = jsonObjectOf(
        "code" to code.jsonInt(),
        "message" to message.jsonString(),
        "data" to data,
    )
}

public data class JSONRPCErrorResponse(val id: JSONRPCId, val error: JSONRPCErrorPayload) {
    public fun toJsonValue(): JSONValue = jsonObjectOf(
        "jsonrpc" to "2.0".jsonString(),
        "id" to id.toJsonValue(),
        "error" to error.toJsonValue(),
    )
}

public data class JSONRPCParseErrorResponse(
    val error: JSONRPCErrorPayload = JSONRPCErrorPayload(-32700, "Parse error"),
) {
    public fun toJsonValue(): JSONValue = jsonObjectOf(
        "jsonrpc" to "2.0".jsonString(),
        "id" to JSONValue.Null,
        "error" to error.toJsonValue(),
    )
}

public data class JSONRPCNotification(
    val method: String,
    val params: JSONValue,
) {
    public fun toJsonValue(): JSONValue = jsonObjectOf(
        "jsonrpc" to "2.0".jsonString(),
        "method" to method.jsonString(),
        "params" to params,
    )
}
