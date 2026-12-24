package com.patternspace.sdk.core.json

import com.patternspace.sdk.core.ContractFixture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JSONRPCTypesTest {
    @Test fun idDecodesString() = assertEquals(JSONRPCId.StringId("abc"), JSONRPCId.from(JSONValue.parse("\"abc\"")))
    @Test fun idDecodesInteger() = assertEquals(JSONRPCId.IntegerId(7), JSONRPCId.from(JSONValue.parse("7")))

    @Test fun incomingRequestDecodes() {
        val request = IncomingRequest.from(
            JSONValue.parse("""{"jsonrpc":"2.0","id":"1","method":"pattern.display","params":{"patternId":"Color-One-Red"}}"""),
        )!!
        assertEquals("2.0", request.jsonrpc)
        assertEquals(JSONRPCId.StringId("1"), request.id)
        assertEquals("pattern.display", request.method)
        assertEquals("Color-One-Red", request.params?.objectValue?.get("patternId")?.stringValue)
    }

    @Test fun incomingRequestRejectsNullId() =
        assertNull(IncomingRequest.from(JSONValue.parse("""{"jsonrpc":"2.0","id":null,"method":"pattern.clear","params":{}}""")))

    @Test fun successResponseEncodesCorrectly() {
        val result = jsonObjectOf("patternId" to "Color-One-Red".jsonString())
        val response = JSONRPCSuccessResponse(JSONRPCId.StringId("1"), result).toJsonValue().objectValue!!
        assertEquals("2.0", response["jsonrpc"]?.stringValue)
        assertEquals("1", response["id"]?.stringValue)
        assertEquals(result, response["result"])
    }

    @Test fun errorResponseEncodesCorrectly() {
        val response = JSONRPCErrorResponse(JSONRPCId.StringId("1"), JSONRPCErrorPayload(-32002, "Pattern not found"))
        val error = response.toJsonValue().objectValue!!.getValue("error").objectValue!!
        assertEquals(JSONValue.IntValue(-32002), error["code"])
        assertEquals(setOf("code", "message"), error.keys)
    }

    @Test fun parseErrorResponseUsesNullId() {
        val response = JSONRPCParseErrorResponse().toJsonValue().objectValue!!
        assertEquals(JSONValue.Null, response["id"])
        assertEquals(-32700, response["error"]?.objectValue?.get("code")?.intValue)
    }

    // Kotlin only.

    @Test fun idKeeps64BitsAndRefusesOtherTypes() {
        assertEquals(JSONRPCId.IntegerId(4294967296L), JSONRPCId.from(JSONValue.parse("4294967296")))
        for (other in listOf("null", "true", "12.5", "[]", "{}", "18446744073709551615")) {
            assertNull(other, JSONRPCId.from(JSONValue.parse(other)))
        }
    }

    @Test fun errorCodesAndMessagesEqualSwifts() {
        val swift = ContractFixture.load("error-codes").objectValue!!.map { (code, message) -> code.toInt() to message.stringValue }
        assertEquals(swift.toMap(), PSErrorCode.entries.associate { it.rawValue to it.defaultMessage })
        PSErrorCode.entries.forEach { assertEquals(it, PSErrorCode.fromRawValue(it.rawValue)) }
        assertNull(PSErrorCode.fromRawValue(-32010))
    }
}
