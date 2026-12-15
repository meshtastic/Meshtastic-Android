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
package org.meshtastic.core.ui.util

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.ui.component.ListItem
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test

/** On a TV a screen opens on its first row; on a phone nothing is focused until the user touches it. */
@OptIn(ExperimentalTestApi::class)
class TvListEntryFocusUiTest {

    @Composable
    private fun Screen(tvMode: Boolean) {
        AppTheme {
            CompositionLocalProvider(LocalTvMode provides tvMode) {
                Column {
                    ListItem(text = "Top bar action", onClick = {})
                    Box(modifier = Modifier.then(rememberTvListEntryFocus())) {
                        ListItem(text = "First row", onClick = {})
                    }
                }
            }
        }
    }

    @Test
    fun aTvScreenOpensOnItsFirstRow() = runComposeUiTest {
        setContent { Screen(tvMode = true) }

        onNodeWithText("First row").assertIsFocused()
    }

    @Test
    fun aPhoneScreenOpensWithNothingFocused() = runComposeUiTest {
        setContent { Screen(tvMode = false) }

        onNodeWithText("First row").assertIsNotFocused()
    }
}
