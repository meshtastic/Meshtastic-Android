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
package org.meshtastic.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.key_verification_capital
import org.meshtastic.core.resources.key_verification_disconnected_details
import org.meshtastic.core.resources.key_verification_licensed
import org.meshtastic.core.resources.key_verification_licensed_details
import org.meshtastic.core.resources.key_verification_mismatch
import org.meshtastic.core.resources.key_verification_mismatch_details
import org.meshtastic.core.resources.key_verification_no_answer
import org.meshtastic.core.resources.key_verification_no_answer_details
import org.meshtastic.core.resources.key_verification_no_code
import org.meshtastic.core.resources.key_verification_no_code_details
import org.meshtastic.core.resources.key_verification_not_saved
import org.meshtastic.core.resources.key_verification_not_saved_details
import org.meshtastic.core.resources.key_verification_peer_refused
import org.meshtastic.core.resources.key_verification_peer_refused_details
import org.meshtastic.core.resources.key_verification_radio_refused
import org.meshtastic.core.resources.key_verification_radio_refused_details
import org.meshtastic.core.resources.key_verification_small
import org.meshtastic.core.resources.key_verification_symbol_at
import org.meshtastic.core.resources.key_verification_symbol_backslash
import org.meshtastic.core.resources.key_verification_symbol_backtick
import org.meshtastic.core.resources.key_verification_symbol_caret
import org.meshtastic.core.resources.key_verification_symbol_close_bracket
import org.meshtastic.core.resources.key_verification_symbol_colon
import org.meshtastic.core.resources.key_verification_symbol_equals
import org.meshtastic.core.resources.key_verification_symbol_greater_than
import org.meshtastic.core.resources.key_verification_symbol_less_than
import org.meshtastic.core.resources.key_verification_symbol_open_bracket
import org.meshtastic.core.resources.key_verification_symbol_question_mark
import org.meshtastic.core.resources.key_verification_symbol_semicolon
import org.meshtastic.core.resources.key_verification_symbol_underscore
import org.meshtastic.core.resources.key_verification_timed_out
import org.meshtastic.core.resources.key_verification_timed_out_details
import org.meshtastic.core.resources.key_verification_unconfirmed
import org.meshtastic.core.resources.key_verification_unconfirmed_details
import org.meshtastic.core.resources.key_verification_verified
import org.meshtastic.core.resources.key_verification_verified_details
import org.meshtastic.core.resources.not_connected
import org.meshtastic.sdk.KeyVerificationOutcome

internal const val NUMBER_DIGITS = 6
private const val NUMBER_GROUP = 3

internal fun KeyVerificationOutcome.text(): Pair<StringResource, StringResource> = when (this) {
    KeyVerificationOutcome.Verified ->
        Res.string.key_verification_verified to Res.string.key_verification_verified_details

    KeyVerificationOutcome.Unconfirmed ->
        Res.string.key_verification_unconfirmed to Res.string.key_verification_unconfirmed_details

    KeyVerificationOutcome.NotSaved ->
        Res.string.key_verification_not_saved to Res.string.key_verification_not_saved_details

    KeyVerificationOutcome.CodesDiffer ->
        Res.string.key_verification_mismatch to Res.string.key_verification_mismatch_details

    KeyVerificationOutcome.NoAnswer ->
        Res.string.key_verification_no_answer to Res.string.key_verification_no_answer_details

    is KeyVerificationOutcome.PeerRefused ->
        Res.string.key_verification_peer_refused to Res.string.key_verification_peer_refused_details

    KeyVerificationOutcome.TimedOut ->
        Res.string.key_verification_timed_out to Res.string.key_verification_timed_out_details

    KeyVerificationOutcome.LicensedRadio ->
        Res.string.key_verification_licensed to Res.string.key_verification_licensed_details

    KeyVerificationOutcome.NoCode ->
        Res.string.key_verification_no_code to Res.string.key_verification_no_code_details

    is KeyVerificationOutcome.RadioRefused ->
        Res.string.key_verification_radio_refused to Res.string.key_verification_radio_refused_details

    KeyVerificationOutcome.Disconnected ->
        Res.string.not_connected to Res.string.key_verification_disconnected_details
}

/** The digits of [typed], or null when it holds anything a security number can't, such as a pasted key. */
internal fun securityNumberDigits(typed: String): String? =
    typed.filterNot { it == ' ' }.takeIf { it.length <= NUMBER_DIGITS && it.all { c -> c in '0'..'9' } }

internal fun String.spelledDigits(): String = filter { it != ' ' }.toList().joinToString(", ")

/** Names each character with its case, which a screen reader leaves out and the comparison depends on. */
@Composable
internal fun spokenCode(code: String): String = code
    .filter { it != ' ' }
    .map { char ->
        val symbol = CODE_SYMBOLS[char]
        when {
            symbol != null -> stringResource(symbol)
            char in 'A'..'Z' -> stringResource(Res.string.key_verification_capital, char.toString())
            char in 'a'..'z' -> stringResource(Res.string.key_verification_small, char.toString())
            else -> char.toString()
        }
    }
    .joinToString(", ")

/** Firmware maps six bits to a character from '0' to 'o', which takes in these between the digits and letters. */
internal val CODE_SYMBOLS: Map<Char, StringResource> =
    mapOf(
        ':' to Res.string.key_verification_symbol_colon,
        ';' to Res.string.key_verification_symbol_semicolon,
        '<' to Res.string.key_verification_symbol_less_than,
        '=' to Res.string.key_verification_symbol_equals,
        '>' to Res.string.key_verification_symbol_greater_than,
        '?' to Res.string.key_verification_symbol_question_mark,
        '@' to Res.string.key_verification_symbol_at,
        '[' to Res.string.key_verification_symbol_open_bracket,
        '\\' to Res.string.key_verification_symbol_backslash,
        ']' to Res.string.key_verification_symbol_close_bracket,
        '^' to Res.string.key_verification_symbol_caret,
        '_' to Res.string.key_verification_symbol_underscore,
        '`' to Res.string.key_verification_symbol_backtick,
    )

/** Shows the number in two groups of three, the way the other screen does. */
internal object GroupedDigits : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val split = text.length > NUMBER_GROUP
        val shown = if (split) "${text.substring(0, NUMBER_GROUP)} ${text.substring(NUMBER_GROUP)}" else text.text
        val mapping =
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int) = if (offset > NUMBER_GROUP) offset + 1 else offset

                override fun transformedToOriginal(offset: Int) = if (offset > NUMBER_GROUP) offset - 1 else offset
            }
        return TransformedText(AnnotatedString(shown), mapping)
    }
}
