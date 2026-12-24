package com.patternspace.sdk.core.json

import com.patternspace.sdk.core.ContractFixture
import com.patternspace.sdk.core.models.CapabilityFeatures
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class JSONValueTest {
    @Test fun decodesNull() = assertEquals(JSONValue.Null, JSONValue.parse("null"))
    @Test fun decodesBool() = assertEquals(JSONValue.Bool(true), JSONValue.parse("true"))
    @Test fun decodesInt() = assertEquals(JSONValue.IntValue(42), JSONValue.parse("42"))
    @Test fun decodesDouble() = assertEquals(JSONValue.DoubleValue(3.14), JSONValue.parse("3.14"))
    @Test fun decodesString() = assertEquals(JSONValue.StringValue("hello"), JSONValue.parse("\"hello\""))
    @Test fun decodesObject() = assertEquals(JSONValue.IntValue(1), JSONValue.parse("""{"a":1}""").objectValue?.get("a"))

    @Test fun roundtripsObject() {
        val original = jsonObjectOf("x" to 1.jsonInt(), "y" to "hi".jsonString())
        assertEquals(original, JSONValue.parse(JSONValue.stringify(original)))
    }

    // Kotlin only, because Swift gets these from Foundation.

    @Test fun readsEveryTextTheWaySwiftDoes() {
        for (case in ContractFixture.load("json-values").arrayValue!!.map { it.objectValue!! }) {
            val text = case.getValue("text").stringValue!!
            val parsed = runCatching { JSONValue.parse(text) }
            val kind = when (parsed.getOrNull()) {
                null -> "error"
                JSONValue.Null -> "null"
                is JSONValue.Bool -> "bool"
                is JSONValue.IntValue -> "int"
                is JSONValue.UIntValue, is JSONValue.DoubleValue -> "double"
                is JSONValue.StringValue -> "string"
                is JSONValue.ArrayValue -> "array"
                is JSONValue.ObjectValue -> "object"
            }
            assertEquals(text, case.getValue("kind").stringValue, kind)
            parsed.exceptionOrNull()?.let { assertEquals(text, JSONParseException::class, it::class) }
            val expected = case["value"] ?: continue
            if (kind == "double") {
                assertEquals(text, expected.numberValue!!, parsed.getOrThrow().numberValue!!, 0.0)
            } else {
                assertEquals(text, expected, parsed.getOrThrow())
            }
        }
    }

    @Test fun integersAboveInt32SurviveARoundTrip() {
        for (text in listOf("4294967296", "9223372036854775807", "-9223372036854775808", "18446744073709551615")) {
            assertEquals(text, JSONValue.stringify(JSONValue.parse(text)))
        }
        assertNull(JSONValue.parse("4294967296").intValue)
        assertEquals(4294967296L, JSONValue.parse("4294967296").longValue)
    }

    @Test fun nestingIsLimitedInsteadOfExhaustingTheStack() {
        fun nested(depth: Int) = "[".repeat(depth) + "]".repeat(depth)
        JSONValue.parse(nested(512))
        for (depth in listOf(513, 1_000_000)) {
            assertThrows(JSONParseException::class.java) { JSONValue.parse(nested(depth)) }
        }
    }

    @Test fun invalidUTF8IsRefusedAndAByteOrderMarkIsNot() {
        assertThrows(JSONParseException::class.java) { JSONValue.parse(byteArrayOf(0x22, 0xC3.toByte(), 0x22)) }
        assertEquals(JSONValue.IntValue(1), JSONValue.parse("\uFEFF1".toByteArray()))
    }

    @Test fun firstOfTwoEqualNamesCounts() =
        assertEquals(1, JSONValue.parse("""{"a":1,"a":2}""").objectValue?.get("a")?.intValue)

    @Test fun quotedNumbersAndFlagsAreNotNumbersAndFlags() {
        assertEquals(PSColor(1.0, 0.0, 0.0), JSONValue.parse("""{"r":1,"g":0,"b":0}""").decodeAs<PSColor>())
        val quoted = listOf<() -> Any>(
            { JSONValue.parse("""{"r":"1","g":0,"b":0}""").decodeAs<PSColor>() },
            { JSONValue.parse("""{"background":{"r":0,"g":0,"b":0},"rectangles":[],"bitDepth":"10"}""").decodeAs<PatchParams>() },
            {
                val flags = JSONValue.parse(ContractFixture.text("capabilities.full")).objectValue!!.getValue("features")
                JSONValue.ObjectValue(flags.objectValue!! + ("events" to "true".jsonString())).decodeAs<CapabilityFeatures>()
            },
        )
        quoted.forEach { assertThrows(IllegalArgumentException::class.java) { it() } }
    }

    @Test fun numbersThatJSONCannotHoldAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { JSONValue.stringify(JSONValue.DoubleValue(Double.NaN)) }
    }
}
