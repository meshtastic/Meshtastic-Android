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

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.util.DialogHost
import org.meshtastic.core.ui.util.LocalDialogHost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The XR shell elevates dialogs by providing [LocalDialogHost]; [MeshtasticDialog] has to open its window there. */
@OptIn(ExperimentalTestApi::class)
class MeshtasticDialogHostTest {

    @Test
    fun `a provided host opens the dialog with both buttons`() = runComposeUiTest {
        var opened = 0
        val host: DialogHost = { _, _, content ->
            opened++
            content()
        }
        setContent {
            AppTheme {
                CompositionLocalProvider(LocalDialogHost provides host) {
                    MeshtasticDialog(title = "Delete node?", onConfirm = {}, onDismiss = {})
                }
            }
        }

        onNodeWithTag(DIALOG_CONFIRM_BUTTON_TAG).assertIsDisplayed()
        onNodeWithTag(DIALOG_DISMISS_BUTTON_TAG).assertIsDisplayed()
        assertEquals(1, opened)
    }

    @Test
    fun `a dialog that is not dismissable ignores a dismiss request from the host`() = runComposeUiTest {
        var requestDismiss: () -> Unit = {}
        var dismissed = false
        val host: DialogHost = { onDismissRequest, _, content ->
            requestDismiss = onDismissRequest
            content()
        }
        setContent {
            AppTheme {
                CompositionLocalProvider(LocalDialogHost provides host) {
                    MeshtasticDialog(
                        title = "Lockdown",
                        onConfirm = {},
                        onDismiss = { dismissed = true },
                        dismissable = false,
                    )
                }
            }
        }

        waitForIdle()
        requestDismiss()
        assertFalse(dismissed)
    }
}
