package com.patternspace.sdk.core.json

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

public sealed class JSONValue {
    public data object Null : JSONValue()
    public data class Bool(val value: Boolean) : JSONValue()
    public data class IntValue(val value: Int) : JSONValue()
    public data class DoubleValue(val value: Double) : JSONValue()
    public data class StringValue(val value: String) : JSONValue()
    public data class ArrayValue(val value: List<JSONValue>) : JSONValue()
    public data class ObjectValue(val value: Map<String, JSONValue>) : JSONValue()

    public val objectValue: Map<String, JSONValue>? get() = (this as? ObjectValue)?.value
    public val arrayValue: List<JSONValue>? get() = (this as? ArrayValue)?.value
    public val stringValue: String? get() = (this as? StringValue)?.value
    public val boolValue: Boolean? get() = (this as? Bool)?.value
    public val intValue: Int? get() = (this as? IntValue)?.value
    public val numberValue: Double?
        get() = when (this) {
            is DoubleValue -> value
            is IntValue -> value.toDouble()
            else -> null
        }

    public fun toJsonElement(): JsonElement = when (this) {
        Null -> JsonNull
        is Bool -> JsonPrimitive(value)
        is IntValue -> JsonPrimitive(value)
        is DoubleValue -> JsonPrimitive(value)
        is StringValue -> JsonPrimitive(value)
        is ArrayValue -> JsonArray(value.map { it.toJsonElement() })
        is ObjectValue -> JsonObject(value.mapValues { it.value.toJsonElement() })
    }

    public companion object {
        public val json: Json = Json {
            encodeDefaults = true
            explicitNulls = true
            ignoreUnknownKeys = true
        }

        public fun parse(bytes: ByteArray): JSONValue =
            fromJsonElement(json.parseToJsonElement(bytes.decodeToString()))

        public fun parse(text: String): JSONValue = fromJsonElement(json.parseToJsonElement(text))

        public fun stringify(value: JSONValue): String = value.toJsonElement().toString()

        public fun fromJsonElement(element: JsonElement): JSONValue = when (element) {
            JsonNull -> Null
            is JsonArray -> ArrayValue(element.map { fromJsonElement(it) })
            is JsonObject -> ObjectValue(element.mapValues { fromJsonElement(it.value) })
            is JsonPrimitive -> if (element.toString().startsWith("\"")) {
                StringValue(element.content)
            } else {
                element.booleanOrNull?.let { Bool(it) }
                    ?: element.intOrNull?.let { IntValue(it) }
                    ?: element.doubleOrNull?.let { DoubleValue(it) }
                    ?: StringValue(element.content)
            }
        }
    }
}

public fun jsonObjectOf(vararg pairs: Pair<String, JSONValue?>): JSONValue.ObjectValue =
    JSONValue.ObjectValue(pairs.mapNotNull { (key, value) -> value?.let { key to it } }.toMap())

public fun String.jsonString(): JSONValue = JSONValue.StringValue(this)
public fun Int.jsonInt(): JSONValue = JSONValue.IntValue(this)
public fun Double.jsonDouble(): JSONValue = JSONValue.DoubleValue(this)
public fun Boolean.jsonBool(): JSONValue = JSONValue.Bool(this)
