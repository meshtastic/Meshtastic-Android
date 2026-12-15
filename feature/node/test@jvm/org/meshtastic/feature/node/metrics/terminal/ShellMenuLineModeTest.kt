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
package org.meshtastic.feature.node.metrics.terminal

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.remote_shell_menu_line_mode
import org.meshtastic.core.resources.remote_shell_more_options
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.node.metrics.terminal.RemoteShellViewModel.InputMode
import kotlin.test.Test

/** The line-mode row draws a handler-less Checkbox, so the row itself has to report the role and the mode. */
@OptIn(ExperimentalTestApi::class)
class ShellMenuLineModeTest {

    private fun ComposeUiTest.openLineModeItem(inputMode: InputMode): SemanticsNodeInteraction {
        setContent {
            AppTheme { ShellMenu(inputMode = inputMode, onToggleLineMode = {}, onPaste = {}, onFontSize = {}) }
        }
        onNodeWithContentDescription(getString(Res.string.remote_shell_more_options)).performClick()
        return onNodeWithText(getString(Res.string.remote_shell_menu_line_mode))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
    }

    @Test
    fun `line mode item is a checked checkbox in line mode`() = runComposeUiTest {
        openLineModeItem(InputMode.LINE).assertIsOn()
    }

    @Test
    fun `line mode item is an unchecked checkbox in character mode`() = runComposeUiTest {
        openLineModeItem(InputMode.CHARACTER).assertIsOff()
    }
}
