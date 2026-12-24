package com.patternspace.sdk.core.json

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JSONValueTest {
    @Test fun decodesIntegersBeforeDoubles() {
        assertEquals(JSONValue.IntValue(42), JSONValue.parse("42"))
        assertEquals(JSONValue.DoubleValue(42.5), JSONValue.parse("42.5"))
    }

    @Test fun preservesNumericLookingStrings() {
        assertEquals(JSONValue.StringValue("2.0"), JSONValue.parse(""""2.0""""))
        assertEquals(JSONValue.StringValue("1"), JSONValue.parse(""""1""""))
    }

    @Test fun decodesNestedObjectsAndArrays() {
        val value = JSONValue.parse("""{"a":[true,null,"x"]}""")
        val array = value.objectValue?.get("a")?.arrayValue
        assertEquals(JSONValue.Bool(true), array?.get(0))
        assertEquals(JSONValue.Null, array?.get(1))
        assertEquals(JSONValue.StringValue("x"), array?.get(2))
    }

    @Test fun stringifiesJsonValues() {
        val text = JSONValue.stringify(jsonObjectOf("id" to 7.jsonInt(), "ok" to true.jsonBool()))
        assertTrue(text.contains(""""id":7"""))
        assertTrue(text.contains(""""ok":true"""))
    }
}
