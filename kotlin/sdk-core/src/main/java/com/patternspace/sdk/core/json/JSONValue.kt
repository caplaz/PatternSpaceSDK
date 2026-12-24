package com.patternspace.sdk.core.json

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** Any JSON value. Requests are checked in this form before they become typed parameters. */
public sealed class JSONValue {
    public data object Null : JSONValue()
    public data class Bool(val value: Boolean) : JSONValue()
    public data class IntValue(val value: Long) : JSONValue()

    /** A whole number above [Long.MAX_VALUE]. Smaller numbers are always an [IntValue]. */
    public data class UIntValue(val value: ULong) : JSONValue()
    public data class DoubleValue(val value: Double) : JSONValue()
    public data class StringValue(val value: String) : JSONValue()
    public data class ArrayValue(val value: List<JSONValue>) : JSONValue()
    public data class ObjectValue(val value: Map<String, JSONValue>) : JSONValue()

    public val objectValue: Map<String, JSONValue>? get() = (this as? ObjectValue)?.value
    public val arrayValue: List<JSONValue>? get() = (this as? ArrayValue)?.value
    public val stringValue: String? get() = (this as? StringValue)?.value
    public val boolValue: Boolean? get() = (this as? Bool)?.value
    public val longValue: Long? get() = (this as? IntValue)?.value

    /** Null when the number does not fit in 32 bits. */
    public val intValue: Int? get() = longValue?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
    public val numberValue: Double?
        get() = when (this) {
            is DoubleValue -> value
            is IntValue -> value.toDouble()
            is UIntValue -> value.toDouble()
            else -> null
        }

    /** @throws IllegalArgumentException for a number that is not finite, which JSON cannot hold. */
    public fun toJsonElement(): JsonElement = when (this) {
        Null -> JsonNull
        is Bool -> JsonPrimitive(value)
        is IntValue -> JsonPrimitive(value)
        is UIntValue -> Json.encodeToJsonElement(value)
        is DoubleValue -> {
            require(value.isFinite()) { "JSON cannot hold $value" }
            JsonPrimitive(value)
        }
        is StringValue -> JsonPrimitive(value)
        is ArrayValue -> JsonArray(value.map { it.toJsonElement() })
        is ObjectValue -> JsonObject(value.mapValues { it.value.toJsonElement() })
    }

    /** Reads this value as a wire type. Unknown members are ignored. */
    public inline fun <reified T> decodeAs(): T = json.decodeFromJsonElement<T>(toJsonElement())

    public companion object {
        /**
         * Settings for every wire type. An optional value that is not set is left out, except where
         * the protocol asks for an explicit null, as in `OutputStatus`.
         */
        public val json: Json = Json {
            encodeDefaults = false
            explicitNulls = true
            ignoreUnknownKeys = true
        }

        /** Writes a wire type as a JSON value. */
        public inline fun <reified T> encode(value: T): JSONValue = fromJsonElement(json.encodeToJsonElement(value))

        /** @throws JSONParseException when the bytes are not valid UTF-8 or not valid JSON. */
        public fun parse(bytes: ByteArray): JSONValue {
            val text = try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                throw JSONParseException("Invalid JSON: not UTF-8")
            }
            // Swift accepts a byte order mark here too.
            return parse(text.removePrefix("\uFEFF"))
        }

        /** @throws JSONParseException when the text is not valid JSON. */
        public fun parse(text: String): JSONValue = JSONParser(text).parse()

        public fun stringify(value: JSONValue): String = value.toJsonElement().toString()

        public fun fromJsonElement(element: JsonElement): JSONValue = when (element) {
            JsonNull -> Null
            is JsonArray -> ArrayValue(element.map { fromJsonElement(it) })
            is JsonObject -> ObjectValue(element.mapValues { fromJsonElement(it.value) })
            is JsonPrimitive -> when {
                element.isString -> StringValue(element.content)
                element.content == "true" -> Bool(true)
                element.content == "false" -> Bool(false)
                else -> JSONParser.number(element.content)
                    ?: throw JSONParseException("Invalid JSON value: ${element.content}")
            }
        }
    }
}

public fun jsonObjectOf(vararg pairs: Pair<String, JSONValue?>): JSONValue.ObjectValue =
    JSONValue.ObjectValue(pairs.mapNotNull { (key, value) -> value?.let { key to it } }.toMap())

public fun String.jsonString(): JSONValue = JSONValue.StringValue(this)
public fun Int.jsonInt(): JSONValue = JSONValue.IntValue(toLong())
public fun Long.jsonLong(): JSONValue = JSONValue.IntValue(this)
public fun Double.jsonDouble(): JSONValue = JSONValue.DoubleValue(this)
public fun Boolean.jsonBool(): JSONValue = JSONValue.Bool(this)
