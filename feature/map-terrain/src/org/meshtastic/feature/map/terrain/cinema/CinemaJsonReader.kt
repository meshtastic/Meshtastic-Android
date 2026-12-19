/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.meshtastic.feature.map.terrain.cinema

/**
 * Reads the small JSON documents the cinema rooms ship (`<room>_anchors.json`) into maps, lists, strings, doubles,
 * booleans and nulls. Malformed text throws [IllegalArgumentException].
 */
internal class CinemaJsonReader private constructor(private val text: String) {
    private var index = 0

    private fun value(): Any? {
        skipSpace()
        require(index < text.length) { "Unexpected end of JSON" }
        return when (val c = text[index]) {
            '{' -> objectValue()

            '[' -> arrayValue()

            '"' -> stringValue()

            't' -> literal("true", true)

            'f' -> literal("false", false)

            'n' -> literal("null", null)

            else -> {
                require(c == '-' || c.isDigit()) { "Unexpected '$c' at $index" }
                numberValue()
            }
        }
    }

    private fun objectValue(): Map<String, Any?> {
        index++
        val members = mutableMapOf<String, Any?>()
        skipSpace()
        if (peek() == '}') {
            index++
        } else {
            do {
                skipSpace()
                require(peek() == '"') { "Expected a key at $index" }
                val key = stringValue()
                skipSpace()
                expect(':')
                members[key] = value()
                skipSpace()
            } while (separatorBefore('}'))
        }
        return members
    }

    private fun arrayValue(): List<Any?> {
        index++
        val items = mutableListOf<Any?>()
        skipSpace()
        if (peek() == ']') {
            index++
        } else {
            do {
                items += value()
                skipSpace()
            } while (separatorBefore(']'))
        }
        return items
    }

    /** Consumes a comma and returns true, or consumes [close] and returns false. */
    private fun separatorBefore(close: Char): Boolean {
        val c = peek()
        require(c == ',' || c == close) { "Expected ',' or '$close' at $index" }
        index++
        return c == ','
    }

    private fun stringValue(): String {
        index++
        val out = StringBuilder()
        while (true) {
            require(index < text.length) { "Unterminated string" }
            val c = text[index++]
            if (c == '"') break
            if (c == '\\') out.append(escape()) else out.append(c)
        }
        return out.toString()
    }

    private fun escape(): Char {
        require(index < text.length) { "Unterminated escape" }
        return when (val c = text[index++]) {
            'b' -> '\b'

            'f' -> '\u000C'

            'n' -> '\n'

            'r' -> '\r'

            't' -> '\t'

            'u' -> {
                require(index + HEX_DIGITS <= text.length) { "Short unicode escape" }
                val code = text.substring(index, index + HEX_DIGITS).toInt(HEX_RADIX)
                index += HEX_DIGITS
                code.toChar()
            }

            else -> {
                require(c == '"' || c == '\\' || c == '/') { "Bad escape '\\$c'" }
                c
            }
        }
    }

    private fun numberValue(): Double {
        val start = index
        while (index < text.length && text[index] in NUMBER_CHARS) index++
        return text.substring(start, index).toDouble()
    }

    private fun literal(word: String, result: Boolean?): Boolean? {
        require(text.startsWith(word, index)) { "Unexpected token at $index" }
        index += word.length
        return result
    }

    private fun expect(c: Char) {
        require(peek() == c) { "Expected '$c' at $index" }
        index++
    }

    private fun peek(): Char? = text.getOrNull(index)

    private fun skipSpace() {
        while (index < text.length && text[index].isWhitespace()) index++
    }

    companion object {
        private const val HEX_DIGITS = 4
        private const val HEX_RADIX = 16
        private const val NUMBER_CHARS = "+-0123456789.eE"

        /** The document in [text]; throws [IllegalArgumentException] if it is not one complete JSON value. */
        fun read(text: String): Any? {
            val reader = CinemaJsonReader(text)
            val result = reader.value()
            reader.skipSpace()
            require(reader.index == text.length) { "Trailing text at ${reader.index}" }
            return result
        }
    }
}
