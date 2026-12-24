package com.patternspace.sdk.core.json

/** The text is not JSON that PatternSpace Link accepts. */
public class JSONParseException internal constructor(message: String) : IllegalArgumentException(message)

/**
 * Reads JSON the way the Swift SDK does, which `contract-fixtures/json-values.json` records.
 *
 * General parsers accept text that the other side rejects, such as `NaN` or `01`, and may recurse
 * until the stack is exhausted. This text comes from the network, so nesting is limited.
 */
internal class JSONParser(private val text: String) {
    private var at = 0

    fun parse(): JSONValue {
        val value = value(0)
        skipSpace()
        if (at != text.length) fail("unexpected text after the value")
        return value
    }

    private fun value(depth: Int): JSONValue {
        skipSpace()
        return when (peek()) {
            '{' -> obj(depth + 1)
            '[' -> array(depth + 1)
            '"' -> JSONValue.StringValue(string())
            't' -> literal("true", JSONValue.Bool(true))
            'f' -> literal("false", JSONValue.Bool(false))
            'n' -> literal("null", JSONValue.Null)
            else -> number()
        }
    }

    private fun obj(depth: Int): JSONValue {
        checkDepth(depth)
        at++
        val members = LinkedHashMap<String, JSONValue>()
        while (true) {
            skipSpace()
            if (take('}')) return JSONValue.ObjectValue(members)
            if (peek() != '"') fail("expected a member name")
            val name = string()
            skipSpace()
            if (!take(':')) fail("expected ':'")
            val member = value(depth)
            // The first of two equal names counts, as in Swift.
            if (name !in members) members[name] = member
            skipSpace()
            if (!take(',') && peek() != '}') fail("expected ',' or '}'")
        }
    }

    private fun array(depth: Int): JSONValue {
        checkDepth(depth)
        at++
        val items = ArrayList<JSONValue>()
        while (true) {
            skipSpace()
            if (take(']')) return JSONValue.ArrayValue(items)
            items += value(depth)
            skipSpace()
            if (!take(',') && peek() != ']') fail("expected ',' or ']'")
        }
    }

    private fun string(): String {
        at++
        val out = StringBuilder()
        while (true) {
            when (val c = next()) {
                '"' -> break
                '\\' -> out.append(escape())
                else -> if (c < ' ') fail("control character in a string") else out.append(c)
            }
        }
        for (i in out.indices) {
            val pairs = when {
                out[i].isHighSurrogate() -> i + 1 < out.length && out[i + 1].isLowSurrogate()
                out[i].isLowSurrogate() -> i > 0 && out[i - 1].isHighSurrogate()
                else -> true
            }
            if (!pairs) fail("unpaired surrogate")
        }
        return out.toString()
    }

    private fun escape(): Char = when (val c = next()) {
        '"', '\\', '/' -> c
        'b' -> '\b'
        'f' -> '\u000C'
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'u' -> {
            var code = 0
            repeat(4) {
                val digit = when (val h = next()) {
                    in '0'..'9' -> h - '0'
                    in 'a'..'f' -> h - 'a' + 10
                    in 'A'..'F' -> h - 'A' + 10
                    else -> fail("invalid escape")
                }
                code = code * 16 + digit
            }
            code.toChar()
        }
        else -> fail("invalid escape")
    }

    private fun number(): JSONValue {
        val start = at
        while (at < text.length && (text[at] in '0'..'9' || text[at] in "+-.eE")) at++
        return number(text.substring(start, at)) ?: fail("invalid value")
    }

    private fun literal(word: String, value: JSONValue): JSONValue {
        if (!text.startsWith(word, at)) fail("invalid value")
        at += word.length
        return value
    }

    private fun checkDepth(depth: Int) {
        if (depth > MAX_DEPTH) fail("nested too deeply")
    }

    private fun skipSpace() {
        while (at < text.length && text[at] in " \t\r\n") at++
    }

    private fun peek(): Char = if (at < text.length) text[at] else fail("unexpected end")
    private fun next(): Char = peek().also { at++ }
    private fun take(c: Char): Boolean = (peek() == c).also { if (it) at++ }
    private fun fail(why: String): Nothing = throw JSONParseException("Invalid JSON at $at: $why")

    companion object {
        const val MAX_DEPTH = 512
        private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

        /** Whole numbers stay exact up to 64 bits, however they are written: `10.0` is 10. */
        fun number(text: String): JSONValue? {
            if (!NUMBER.matches(text)) return null
            text.toLongOrNull()?.let { return JSONValue.IntValue(it) }
            text.toULongOrNull()?.let { return JSONValue.UIntValue(it) }
            val double = text.toDouble()
            return when {
                double.isInfinite() -> null
                double == Math.rint(double) && double >= -TWO_TO_63 && double < TWO_TO_63 ->
                    JSONValue.IntValue(double.toLong())
                else -> JSONValue.DoubleValue(double)
            }
        }

        private const val TWO_TO_63 = 9.223372036854775807E18
    }
}
