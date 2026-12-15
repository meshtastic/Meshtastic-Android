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
package org.meshtastic.feature.settings

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.settings.debugging.MirrorHeaderRow
import org.meshtastic.feature.settings.filter.FilterEnableCard
import org.meshtastic.feature.settings.lockdown.EnableLockdownDialog
import org.meshtastic.feature.settings.radio.AdminRoute
import org.meshtastic.feature.settings.radio.RadioConfigState
import org.meshtastic.feature.settings.radio.component.RouterRoleConfirmationDialog
import kotlin.test.Test
import kotlin.test.assertEquals

/** A label beside a switch or checkbox is part of one target: tapping the label works the control. */
@OptIn(ExperimentalTestApi::class)
class LabelToggleRowsTest {

    @Test
    fun `tapping the router role acknowledgement enables Accept`() = runComposeUiTest {
        var confirms = 0
        setContent { AppTheme { RouterRoleConfirmationDialog(onDismiss = {}, onConfirm = { confirms++ }) } }
        onNodeWithText("Accept").assertIsNotEnabled()

        onNodeWithText("I know what I'm doing.", useUnmergedTree = true).performClick()
        onNodeWithText("Accept").assertIsEnabled().performClick()

        runOnIdle { assertEquals(1, confirms) }
    }

    @Test
    fun `tapping the lockdown acknowledgement checks it`() = runComposeUiTest {
        setContent { AppTheme { EnableLockdownDialog(onConfirm = { _, _, _, _ -> }, onDismiss = {}) } }

        onNodeWithText("I understand", useUnmergedTree = true).performClick()

        onNode(hasText("I understand") and isToggleable()).assertIsOn()
    }

    @Test
    fun `tapping Preserve Favorites reports it turned on`() = runComposeUiTest {
        val changes = mutableListOf<Boolean>()
        setContent {
            AppTheme {
                AdminActionDialog(
                    route = AdminRoute.NODEDB_RESET,
                    destNode = null,
                    enabled = true,
                    state = RadioConfigState(nodeDbResetPreserveFavorites = false),
                    onDismiss = {},
                    onConfirm = {},
                    onPreserveFavoritesChange = { changes += it },
                )
            }
        }

        onNodeWithText("Preserve Favorites?", useUnmergedTree = true).performClick()

        runOnIdle { assertEquals(listOf(true), changes) }
    }

    @Test
    fun `tapping the display mirror label turns mirroring on`() = runComposeUiTest {
        val changes = mutableListOf<Boolean>()
        setContent {
            AppTheme {
                MirrorHeaderRow(
                    mirroring = false,
                    active = true,
                    frame = null,
                    onToggle = { changes += it },
                    onRefresh = {},
                )
            }
        }

        onNodeWithText("Mirror off", useUnmergedTree = true).performClick()

        runOnIdle { assertEquals(listOf(true), changes) }
    }

    @Test
    fun `tapping the message filter label turns filtering on`() = runComposeUiTest {
        val changes = mutableListOf<Boolean>()
        setContent { AppTheme { FilterEnableCard(enabled = false, onToggle = { changes += it }) } }

        onNodeWithText("Filter all conversations", useUnmergedTree = true).performClick()

        runOnIdle { assertEquals(listOf(true), changes) }
    }
}
