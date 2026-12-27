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
@file:Suppress("MagicNumber", "TooManyFunctions")

package org.meshtastic.core.im4

private const val EXTENDED_LANGUAGES = 7
private const val NO_LANGUAGE_GLOBAL = 255
private const val SPACE = 0x20
private const val LINE_FEED = 0x0a

/** Decodes Im4Txt: text as predictions, literals and controls over per-language symbol tables. */
internal class TextDecoder(private val bits: BooleanArray) {
    private enum class Context {
        Start,
        AfterPunctuation,
        Symbol,
    }

    private var index = 0
    private val out = StringBuilder()
    private var languageA = 0
    private var languageB: Int? = null
    private var language = 0
    private var context = Context.Start
    private var previous = 0
    private var shift = false
    private var caps = false

    fun decode(): String {
        if (headerField() != 1) unsupported("Unsupported text version")
        val generation = headerField()
        val first = bits(3)
        val second = bits(3)
        if (first == EXTENDED_LANGUAGES && second == 1) return rawUtf8()
        if (first != EXTENDED_LANGUAGES) {
            languageA = first
            languageB = second.takeIf { it != EXTENDED_LANGUAGES }
        } else {
            if (second != 0) invalid("Unknown text language header")
            languageA = bits(8)
            languageB = bits(8).takeIf { it != NO_LANGUAGE_GLOBAL }
            if (languageA !in TXT_MODELS.indices || languageB?.let { it !in TXT_MODELS.indices } == true) {
                invalid("Unknown text language")
            }
        }
        if (generation != 0) unsupported("Unsupported text model generation")
        language = languageA
        while (index < bits.size) token()
        if (shift) invalid("Text ends after a shift")
        return out.toString()
    }

    private fun bit(): Boolean {
        if (index >= bits.size) invalid("Unexpected end of text")
        return bits[index++]
    }

    private fun bits(count: Int): Int {
        var value = 0
        repeat(count) { value = value shl 1 or if (bit()) 1 else 0 }
        return value
    }

    private fun headerField(): Int {
        val value = bits(3)
        return if (value == 7) 7 + bits(8) else value
    }

    private fun rawUtf8(): String {
        if (bits(4) != 0) invalid("Non-zero raw text padding")
        if ((bits.size - index) % 8 != 0) invalid("Raw text is not whole bytes")
        utf8((bits.size - index) / 8)
        return out.toString()
    }

    private fun utf8(length: Int) {
        val bytes = ByteArray(length) { bits(8).toByte() }
        val text =
            try {
                bytes.decodeToString(throwOnInvalidSequence = true)
            } catch (_: CharacterCodingException) {
                invalid("Invalid UTF-8")
            }
        out.append(text.removePrefix("\uFEFF"))
    }

    /**
     * 0 predicted, 10 primary, 110 punctuation, 1110 extension, 11110 shift, 111110 toggle language, 111111 control.
     */
    private fun token() {
        val model = TXT_MODELS[language]
        when {
            !bit() -> {
                val rank =
                    when {
                        !bit() -> 0
                        !bit() -> 1
                        !bit() -> 2
                        else -> 3
                    }
                symbol(model, model.rune(predictions(model, rank)))
            }

            !bit() -> literal(model, first = 0, count = model.primaryCount)

            !bit() -> {
                noPendingShift()
                punctuation(TXT_PUNCTUATION[bits(5)])
            }

            !bit() -> literal(model, first = model.primaryCount, count = model.extensionCount)

            !bit() -> {
                if (shift) invalid("Duplicate shift")
                shift = true
            }

            !bit() -> {
                noPendingShift()
                val other = languageB ?: invalid("Toggle without a second language")
                language =
                    when (language) {
                        languageA -> other
                        other -> languageA
                        else -> invalid("Toggle outside the two languages")
                    }
                context = Context.Start
            }

            else -> {
                noPendingShift()
                control()
            }
        }
    }

    private fun TxtModel.rune(symbol: Int) = TXT_RUNES[symbolOffset + symbol]

    private fun predictions(model: TxtModel, rank: Int): Int = when (context) {
        Context.Start -> model.startTop4[rank]

        Context.AfterPunctuation -> model.punctuationStartTop4[rank]

        Context.Symbol -> {
            val symbols = model.primaryCount + model.extensionCount
            val at = (symbols - 1 downTo 0).firstOrNull { model.rune(it) == previous }
            TXT_TOP4[model.top4Offset + (at ?: invalid("No prediction for this symbol")) * 4 + rank]
        }
    }

    private fun literal(model: TxtModel, first: Int, count: Int) {
        val id = bits(5)
        if (id >= count) invalid("Invalid text literal")
        symbol(model, model.rune(first + id))
    }

    private fun symbol(model: TxtModel, rune: Int) {
        val at = (0 until model.caseCount).firstOrNull { TXT_RUNES[model.caseOffset + it * 2] == rune }
        if (shift && at == null) invalid("Shift on a symbol without case")
        val upper = at != null && caps != shift
        out.append((if (upper) TXT_RUNES[model.caseOffset + at!! * 2 + 1] else rune).toChar())
        context = Context.Symbol
        previous = rune
        shift = false
    }

    private fun punctuation(rune: Int) {
        out.append(rune.toChar())
        context =
            when {
                rune == LINE_FEED -> Context.Start
                rune != SPACE -> Context.AfterPunctuation
                context == Context.Symbol -> Context.Symbol
                else -> Context.Start
            }
    }

    private fun noPendingShift() {
        if (shift) invalid("Shift before a control")
    }

    private fun control() {
        when (bits(3)) {
            0 -> {
                val next = bits(8)
                if (next !in TXT_MODELS.indices) invalid("Unknown text language")
                language = next
                context = Context.Start
            }

            1 -> context = Context.Start

            2 -> {
                utf8(bits(5) + 1)
                context = Context.Start
            }

            3 -> caps = !caps

            else -> invalid("Unknown text control")
        }
    }
}
