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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.model.Node
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.settings.radio.AdminRoute
import org.meshtastic.feature.settings.radio.RadioConfigState
import org.meshtastic.proto.User
import kotlin.test.Test

/** Every admin action says which node it will reach, so a remote reset is not mistaken for a local one. */
@OptIn(ExperimentalTestApi::class)
class AdminActionDialogTest {

    @Test fun `factory reset names its target`() = assertNamesTarget(AdminRoute.FACTORY_RESET)

    @Test fun `node database reset names its target`() = assertNamesTarget(AdminRoute.NODEDB_RESET)

    private fun assertNamesTarget(route: AdminRoute) = runComposeUiTest {
        setContent {
            AppTheme {
                AdminActionDialog(
                    route = route,
                    destNode = Node(num = 1, user = User.Builder().also { it.long_name = "Hilltop" }.build()),
                    enabled = true,
                    state = RadioConfigState(),
                    onDismiss = {},
                    onConfirm = {},
                    onPreserveFavoritesChange = {},
                )
            }
        }

        onNodeWithText("Node: Hilltop").assertIsDisplayed()
    }
}
