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
package org.meshtastic.feature.messaging.ui.contact

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.model.Contact
import kotlin.test.Test

/** A conversation row announces selected or not selected only while the list is in selection mode. */
@OptIn(ExperimentalTestApi::class)
class ContactItemSelectionTest {

    private val contact =
        Contact(
            contactKey = "0!abcd1234",
            shortName = "ABCD",
            longName = "Longfellow",
            lastMessageTime = null,
            lastMessageText = "hi",
            unreadCount = 0,
            messageCount = 1,
            isMuted = false,
            isUnmessageable = false,
        )

    private fun ComposeUiTest.setItem(selected: Boolean, inSelectionMode: Boolean) = setContent {
        MaterialTheme {
            ContactItem(
                contact = contact,
                selected = selected,
                modifier = Modifier.testTag(ROW),
                inSelectionMode = inSelectionMode,
            )
        }
    }

    @Test
    fun `a selected row in selection mode reads as selected`() = runComposeUiTest {
        setItem(selected = true, inSelectionMode = true)

        onNodeWithTag(ROW).assertIsSelected()
    }

    @Test
    fun `an unselected row in selection mode reads as not selected`() = runComposeUiTest {
        setItem(selected = false, inSelectionMode = true)

        onNodeWithTag(ROW).assertIsNotSelected()
    }

    @Test
    fun `outside selection mode a row carries no selected state`() = runComposeUiTest {
        // Outside selection mode a tap opens the conversation, so "not selected" on every row would be noise.
        setItem(selected = false, inSelectionMode = false)

        onNodeWithTag(ROW).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
    }

    private companion object {
        const val ROW = "contact"
    }
}
