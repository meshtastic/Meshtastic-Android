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

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.util.LocalTvMode
import kotlin.test.Test

/** A remote has only the D-pad, so on a TV a dropdown must hand focus on rather than keep it. */
@OptIn(ExperimentalTestApi::class)
class TvDpadFocusUiTest {

    @Test
    fun dpadDownLeavesATvDropdownInsteadOfTogglingItsMenu() = runComposeUiTest {
        setContent {
            AppTheme {
                CompositionLocalProvider(LocalTvMode provides true) {
                    Column {
                        DropDownPreference(
                            title = "Cache limit",
                            enabled = true,
                            items = listOf(1 to "One", 5 to "Five"),
                            selectedItem = 5,
                            onItemSelected = {},
                        )
                        ListItem(text = "Below", onClick = {})
                    }
                }
            }
        }

        onNodeWithText("Cache limit").requestFocus()
        onNodeWithText("Cache limit").performKeyInput { pressKey(Key.DirectionDown) }

        onNodeWithText("Below").assertIsFocused()
    }
}
