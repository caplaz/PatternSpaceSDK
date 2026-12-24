package com.patternspace.sdk.core.json

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

// The library reads "10" as the number 10 and "true" as true. Swift refuses both, and so do these.
// Every wire type file lists them in @file:UseSerializers.

@OptIn(ExperimentalSerializationApi::class)
internal abstract class Unquoted<T>(private val base: KSerializer<T>) : KSerializer<T> by base {
    override fun deserialize(decoder: Decoder): T {
        val json = decoder as? JsonDecoder ?: return base.deserialize(decoder)
        val element = json.decodeJsonElement()
        if (element is JsonPrimitive && element.isString) {
            throw SerializationException("Expected ${base.descriptor.serialName}, found a string")
        }
        return json.json.decodeFromJsonElement(base, element)
    }
}

internal object StrictInt : Unquoted<Int>(Int.serializer())
internal object StrictLong : Unquoted<Long>(Long.serializer())
internal object StrictULong : Unquoted<ULong>(ULong.serializer())
internal object StrictDouble : Unquoted<Double>(Double.serializer())
internal object StrictBoolean : Unquoted<Boolean>(Boolean.serializer())
