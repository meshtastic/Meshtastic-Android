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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.viewmodel.KeyVerificationUiState
import org.meshtastic.sdk.KeyVerificationPeer
import org.meshtastic.sdk.KeyVerificationState
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.NumberCheck
import kotlin.test.Test
import kotlin.test.assertEquals

/** Found by test tag: string resources do not load in the wasmJs browser tests. */
@OptIn(ExperimentalTestApi::class)
class KeyVerificationContentUiTest {

    private val peer = KeyVerificationPeer(NodeId(2), "Peer")
    private val numbers = mutableListOf<Int>()
    private val answers = mutableListOf<Boolean>()

    private fun ComposeUiTest.show(step: KeyVerificationState) = show { step }

    private fun ComposeUiTest.show(step: () -> KeyVerificationState) = setContent {
        AppTheme {
            KeyVerificationContent(
                state = KeyVerificationUiState(step(), "Peer", "!00000002"),
                onSubmitNumber = { _, number -> numbers += number },
                onConfirm = { _, matches -> answers += matches },
                onRetry = {},
                onClose = {},
            )
        }
    }

    @Test
    fun `a number goes out only once all six digits are in`() = runComposeUiTest {
        show(KeyVerificationState.EnterNumber(peer, NumberCheck.None, nonce = 1))

        onNodeWithTag(KEY_VERIFICATION_NUMBER_FIELD_TAG).performTextInput("01738")
        onNodeWithTag(KEY_VERIFICATION_CONFIRM_TAG).assertIsNotEnabled()

        onNodeWithTag(KEY_VERIFICATION_NUMBER_FIELD_TAG).performTextInput("7")
        onNodeWithTag(KEY_VERIFICATION_CONFIRM_TAG).assertIsEnabled().performClick()
        assertEquals(listOf(17_387), numbers)
    }

    @Test
    fun `the wrong number message goes away once the number is edited`() = runComposeUiTest {
        var step by mutableStateOf(KeyVerificationState.EnterNumber(peer, NumberCheck.None, nonce = 1))
        show { step }
        val field = onNodeWithTag(KEY_VERIFICATION_NUMBER_FIELD_TAG)
        field.performTextInput("123456")
        onNodeWithTag(KEY_VERIFICATION_CONFIRM_TAG).performClick()
        step = step.copy(check = NumberCheck.Wrong)
        field.assert(hasError())

        field.performTextReplacement("654321")

        field.assert(!hasError())
    }

    @Test
    fun `the number can be corrected by typing on after a refusal`() = runComposeUiTest {
        var step by mutableStateOf(KeyVerificationState.EnterNumber(peer, NumberCheck.None, nonce = 1))
        show { step }
        val field = onNodeWithTag(KEY_VERIFICATION_NUMBER_FIELD_TAG)
        field.performTextInput("123456")
        field.performImeAction()

        step = step.copy(check = NumberCheck.Checking)
        waitForIdle()
        step = step.copy(check = NumberCheck.Wrong)

        field.assertIsFocused()
    }

    private fun hasError() = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)

    @Test
    fun `saying the codes differ is not taken as a match`() = runComposeUiTest {
        show(KeyVerificationState.Compare(peer, "0123 abcd", isInitiator = true, nonce = 1))

        onNodeWithTag(KEY_VERIFICATION_REJECT_TAG).performClick()
        onNodeWithTag(KEY_VERIFICATION_CONFIRM_TAG).performClick()

        assertEquals(listOf(false, true), answers)
    }

    // meshtastic/web#1369: a public key pasted into the number box.
    @Test
    fun `a pasted key leaves the number empty and a spaced number is taken`() = runComposeUiTest {
        show(KeyVerificationState.EnterNumber(peer, NumberCheck.None, nonce = 1))
        val field = onNodeWithTag(KEY_VERIFICATION_NUMBER_FIELD_TAG)

        field.performTextInput("4Xt3nQ0m9f1Zb7c2")
        field.performTextInput("4Xt3")
        field.assert(shows(""))

        field.performTextInput("017 387")
        field.assert(shows("017 387"))
        onNodeWithTag(KEY_VERIFICATION_CONFIRM_TAG).performClick()
        assertEquals(listOf(17_387), numbers)
    }

    private fun shows(text: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(text))

    // generateVerificationCode maps each hash byte with (hash >> 2) + 48.
    @Test
    fun `every character firmware can send that is no letter or digit has a spoken name`() {
        val unnamed = (0..63).map { (it + 48).toChar() }.filterNot { it.isLetterOrDigit() } - CODE_SYMBOLS.keys

        assertEquals(emptyList(), unnamed)
    }
}
