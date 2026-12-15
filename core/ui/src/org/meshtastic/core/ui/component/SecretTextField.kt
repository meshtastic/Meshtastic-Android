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

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.TextFieldLabelScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType

/**
 * A [TextFieldState] for a caller that holds its text as a plain String. [value] stays the source of truth: edits reach
 * [onValueChange], and a [value] the caller changes on its own (a reset, a config load) replaces the text. A
 * state-based field cannot drop an edit by ignoring the callback, so limits belong in an [InputTransformation].
 */
@Composable
fun rememberSyncedTextFieldState(value: String, onValueChange: (String) -> Unit): TextFieldState {
    // Not saveable: restored text would be reported as an edit and undo whatever the caller changed meanwhile.
    val state = remember { TextFieldState(value) }
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    // Text reported to the caller that it has not echoed back as [value] yet: a late echo must not undo newer typing.
    val unechoed = remember { ArrayDeque<String>() }

    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }
            .collect { text ->
                if (text != currentValue) {
                    unechoed.addLast(text)
                    currentOnValueChange(text)
                }
            }
    }
    LaunchedEffect(state) {
        // Once the two agree nothing is in flight, even if [value] settled where it started and never changed.
        snapshotFlow { state.text.toString() == currentValue }.collect { agree -> if (agree) unechoed.clear() }
    }
    LaunchedEffect(state) {
        snapshotFlow { currentValue }
            .collect { latest ->
                val echoed = unechoed.indexOf(latest)
                if (echoed >= 0) {
                    repeat(echoed + 1) { unechoed.removeFirst() }
                } else if (state.text.toString() != latest) {
                    unechoed.clear()
                    state.setTextAndPlaceCursorAtEnd(latest)
                }
            }
    }
    return state
}

/** An outlined secure field over a plain String, kept in step with it by [rememberSyncedTextFieldState]. */
@Composable
fun SecretTextField(
    value: String,
    onValueChange: (String) -> Unit,
    revealed: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: (@Composable TextFieldLabelScope.() -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    inputTransformation: InputTransformation? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    onKeyboardAction: KeyboardActionHandler? = null,
) {
    OutlinedSecureTextField(
        state = rememberSyncedTextFieldState(value, onValueChange),
        modifier = modifier,
        enabled = enabled,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        inputTransformation = inputTransformation,
        textObfuscationMode = if (revealed) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = keyboardOptions,
        onKeyboardAction = onKeyboardAction,
    )
}

/** Rejects an edit that would take the text past [maxBytes] of UTF-8, the way a proto `max_size` counts it. */
fun utf8ByteLimit(maxBytes: Int): InputTransformation = InputTransformation {
    if (asCharSequence().toString().encodeToByteArray().size > maxBytes) revertAllChanges()
}
