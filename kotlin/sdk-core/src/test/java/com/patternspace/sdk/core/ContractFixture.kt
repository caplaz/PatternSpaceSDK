package com.patternspace.sdk.core

import com.patternspace.sdk.core.json.JSONValue
import org.junit.Assert.assertEquals

/** Messages written by the Swift SDK. See `Tools/ContractFixtures`. */
object ContractFixture {
    fun text(name: String): String =
        checkNotNull(javaClass.getResource("/$name.json")) { "No contract fixture $name" }.readText()

    fun load(name: String): JSONValue = JSONValue.parse(text(name))

    /** Same members, with null different from missing, and numbers equal by value. */
    fun assertSame(name: String, actual: JSONValue): Unit = assertEquals(name, load(name), actual)

    /** The values a rule accepts and refuses, as Swift decided them. */
    fun cases(name: String): List<Pair<String, Boolean>> = load(name).arrayValue!!.map {
        val case = it.objectValue!!
        case.getValue("value").stringValue!! to case.getValue("accepted").boolValue!!
    }
}

inline fun <reified T> decode(json: String): T = JSONValue.parse(json.toByteArray()).decodeAs()

inline fun <reified T> encode(value: T): Map<String, JSONValue> = JSONValue.encode(value).objectValue!!

/** Through text, as on the wire. */
inline fun <reified T> roundTrip(value: T): T = decode(JSONValue.stringify(JSONValue.encode(value)))
