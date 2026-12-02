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

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test

private const val ROW_TAG = "switch_row"

/** Switch rows draw a handler-less Switch, so the row's own click node has to carry the switch semantics. */
@OptIn(ExperimentalTestApi::class)
class SwitchRowSemanticsTest {

    @Test
    fun `SwitchPreference keeps the caller's modifier when padding is set`() = runComposeUiTest {
        setContent {
            AppTheme {
                SwitchPreference(
                    modifier = Modifier.testTag(ROW_TAG),
                    title = "Uplink enabled",
                    checked = true,
                    enabled = true,
                    onCheckedChange = {},
                    padding = PaddingValues(0.dp),
                )
            }
        }

        onNodeWithTag(ROW_TAG).assertExists()
    }

    @Test
    fun `SwitchPreference announces a switch with its on off state`() = runComposeUiTest {
        // The checked ListItem it wraps would otherwise announce a checkbox.
        var checked by mutableStateOf(true)
        setContent {
            AppTheme {
                SwitchPreference(title = "Uplink enabled", checked = checked, enabled = true, onCheckedChange = {})
            }
        }

        val row = onNodeWithText("Uplink enabled")
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertIsOn()

        checked = false
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertIsOff()
    }

    @Test
    fun `SwitchListItem exposes switch role and on-off state`() = runComposeUiTest {
        var checked by mutableStateOf(true)
        setContent {
            AppTheme {
                SwitchListItem(checked = checked, text = "Alerts", onClick = {}, modifier = Modifier.testTag(ROW_TAG))
            }
        }

        val row = onNodeWithTag(ROW_TAG)
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertIsOn()

        checked = false
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertIsOff()
    }
}
