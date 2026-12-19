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
package org.meshtastic.feature.map.terrain.tiles3d

/** Parses [text] as JSON into maps, lists, strings, doubles, booleans and nulls; throws [IllegalArgumentException]. */
internal fun parseJson(text: String): Any? {
    val reader = JsonReader(text)
    val value = reader.readValue()
    reader.skipWhitespace()
    require(reader.atEnd()) { "Trailing characters in JSON at ${reader.position}" }
    return value
}

private class JsonReader(private val text: String) {
    var position = 0
        private set

    fun atEnd() = position >= text.length

    fun skipWhitespace() {
        while (!atEnd() && text[position].isWhitespace()) position++
    }

    fun readValue(): Any? {
        skipWhitespace()
        require(!atEnd()) { "Unexpected end of JSON" }
        return when (val c = text[position]) {
            '{' -> readObject()

            '[' -> readArray()

            '"' -> readString()

            't' -> readLiteral("true", true)

            'f' -> readLiteral("false", false)

            'n' -> readLiteral("null", null)

            else ->
                if (c == '-' || c.isDigit()) readNumber() else throw IllegalArgumentException("Bad JSON at $position")
        }
    }

    private fun readObject(): Map<String, Any?> {
        val result = LinkedHashMap<String, Any?>()
        position++
        if (consumeIf('}')) return result
        do {
            skipWhitespace()
            val key = readString()
            expect(':')
            result[key] = readValue()
        } while (consumeIf(','))
        expect('}')
        return result
    }

    private fun readArray(): List<Any?> {
        val result = ArrayList<Any?>()
        position++
        if (consumeIf(']')) return result
        do {
            result.add(readValue())
        } while (consumeIf(','))
        expect(']')
        return result
    }

    private fun readString(): String {
        expect('"')
        val out = StringBuilder()
        while (true) {
            require(!atEnd()) { "Unterminated JSON string" }
            val c = text[position++]
            when (c) {
                '"' -> return out.toString()
                '\\' -> out.append(readEscape())
                else -> out.append(c)
            }
        }
    }

    private fun readEscape(): Char {
        require(!atEnd()) { "Unterminated JSON escape" }
        return when (val c = text[position++]) {
            'n' -> '\n'

            't' -> '\t'

            'r' -> '\r'

            'b' -> '\b'

            'f' -> '\u000C'

            'u' -> {
                require(position + HEX_DIGITS <= text.length) { "Short JSON unicode escape" }
                text.substring(position, position + HEX_DIGITS).toInt(HEX_RADIX).toChar().also {
                    position += HEX_DIGITS
                }
            }

            else -> c
        }
    }

    private fun readNumber(): Double {
        val start = position
        while (!atEnd() && text[position] in NUMBER_CHARS) position++
        return text.substring(start, position).toDoubleOrNull()
            ?: throw IllegalArgumentException("Bad number at $start")
    }

    private fun readLiteral(word: String, value: Boolean?): Boolean? {
        require(text.startsWith(word, position)) { "Bad JSON literal at $position" }
        position += word.length
        return value
    }

    private fun consumeIf(c: Char): Boolean {
        skipWhitespace()
        val matched = !atEnd() && text[position] == c
        if (matched) position++
        return matched
    }

    private fun expect(c: Char) {
        require(consumeIf(c)) { "Expected '$c' in JSON at $position" }
    }

    private companion object {
        const val HEX_DIGITS = 4
        const val HEX_RADIX = 16
        const val NUMBER_CHARS = "0123456789+-.eE"
    }
}
