package com.patternspace.sdk.core.json

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JSONRPCTypesTest {
    @Test fun idAcceptsStringAndIntegerOnly() {
        assertEquals(JSONRPCId.StringId("abc"), JSONRPCId.from("abc".jsonString()))
        assertEquals(JSONRPCId.IntegerId(12), JSONRPCId.from(12.jsonInt()))
        assertNull(JSONRPCId.from(JSONValue.Null))
        assertNull(JSONRPCId.from(true.jsonBool()))
        assertNull(JSONRPCId.from(12.5.jsonDouble()))
    }

    @Test fun successResponseCopiesIdAndResult() {
        val response = JSONRPCSuccessResponse(JSONRPCId.StringId("1"), jsonObjectOf()).toJsonValue()
        val obj = response.objectValue!!

        assertEquals("2.0", obj["jsonrpc"]?.stringValue)
        assertEquals("1", obj["id"]?.stringValue)
        assertEquals(jsonObjectOf(), obj["result"])
    }

    @Test fun parseErrorUsesNullId() {
        val obj = JSONRPCParseErrorResponse().toJsonValue().objectValue!!
        assertEquals(JSONValue.Null, obj["id"])
        assertEquals(-32700, obj["error"]?.objectValue?.get("code")?.intValue)
    }
}
