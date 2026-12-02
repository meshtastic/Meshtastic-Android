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

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

private fun SemanticsNodeInteraction.editableText(): String =
    fetchSemanticsNode().config[SemanticsProperties.EditableText].text

/** [SecretTextField] keeps a caller's plain String and its own text state in step, in both directions. */
@OptIn(ExperimentalTestApi::class)
class SecretTextFieldTest {

    @Test
    fun `a value the caller sets on its own replaces the field text`() = runComposeUiTest {
        var value by mutableStateOf("")
        setContent { AppTheme { SecretTextField(value = value, onValueChange = { value = it }, revealed = true) } }

        value = "loaded from the radio"
        waitForIdle()

        assertEquals("loaded from the radio", onNode(hasSetTextAction()).editableText())
    }

    @Test
    fun `a late echo of an older edit does not undo newer typing`() = runComposeUiTest {
        var value by mutableStateOf("")
        val reported = mutableListOf<String>()
        setContent { AppTheme { SecretTextField(value = value, onValueChange = { reported += it }, revealed = true) } }
        val field = onNode(hasSetTextAction())

        field.performTextInput("a")
        waitForIdle()
        field.performTextInput("b")
        waitForIdle()
        value = reported.first()
        waitForIdle()

        assertEquals(listOf("a", "ab"), reported)
        assertEquals("ab", field.editableText())
    }

    @Test
    fun `a field brought back after the caller reset its value shows the reset`() = runComposeUiTest {
        // What a LazyColumn does to a settings item scrolled away and back, e.g. around a Discard tap.
        var value by mutableStateOf("")
        var shown by mutableStateOf(true)
        setContent {
            AppTheme {
                val holder = rememberSaveableStateHolder()
                if (shown) {
                    holder.SaveableStateProvider("field") {
                        SecretTextField(value = value, onValueChange = { value = it }, revealed = true)
                    }
                }
            }
        }

        onNode(hasSetTextAction()).performTextInput("typed")
        waitForIdle()
        shown = false
        waitForIdle()
        value = ""
        shown = true
        waitForIdle()

        assertEquals("", value)
        assertEquals("", onNode(hasSetTextAction()).editableText())
    }

    @Test
    fun `text that settles back where it started leaves no pending echo`() = runComposeUiTest {
        var value by mutableStateOf("ab")
        setContent { AppTheme { SecretTextField(value = value, onValueChange = {}, revealed = true) } }
        val field = onNode(hasSetTextAction())

        field.performTextInput("c")
        waitForIdle()
        field.performTextReplacement("ab")
        waitForIdle()
        // A history recall that happens to match the abandoned edit.
        value = "abc"
        waitForIdle()

        assertEquals("abc", field.editableText())
    }

    @Test
    fun `a password edit past the proto max_size is rejected by UTF-8 bytes`() = runComposeUiTest {
        // MQTTConfig.password is max_size:32 in module_config.options, which leaves 31 bytes for text.
        var value by mutableStateOf("")
        setContent {
            AppTheme {
                EditPasswordPreference(
                    title = "Password",
                    value = value,
                    maxSize = 31,
                    enabled = true,
                    keyboardActions = KeyboardActions.Default,
                    onValueChanged = { value = it },
                )
            }
        }
        val field = onNode(hasSetTextAction())

        // 16 chars but 32 bytes: a char count would let it through.
        field.performTextInput("é".repeat(16))
        waitForIdle()
        assertEquals("", value)

        field.performTextInput("é".repeat(15) + "x")
        waitForIdle()
        assertEquals("é".repeat(15) + "x", value)
    }
}
