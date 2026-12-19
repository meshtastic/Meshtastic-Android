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

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.window.DialogProperties
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.util.DialogHost
import org.meshtastic.core.ui.util.LocalDialogHost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Call sites with their own content or slots reach [LocalDialogHost] through these two wrappers. */
@OptIn(ExperimentalTestApi::class)
class MeshtasticDialogWindowTest {

    private val siteProperties =
        DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)

    @Test
    fun `a provided host opens a custom dialog with the site's properties and dismiss request`() = runComposeUiTest {
        var opened: DialogProperties? = null
        var requestDismiss: () -> Unit = {}
        var dismissed = false
        val host: DialogHost = { onDismissRequest, properties, content ->
            opened = properties
            requestDismiss = onDismissRequest
            content()
        }
        setContent {
            AppTheme {
                CompositionLocalProvider(LocalDialogHost provides host) {
                    MeshtasticDialogWindow(onDismissRequest = { dismissed = true }, properties = siteProperties) {
                        Text("Scanner", modifier = Modifier.testTag(CONTENT_TAG))
                    }
                }
            }
        }

        onNodeWithTag(CONTENT_TAG).assertIsDisplayed()
        assertEquals(siteProperties, opened)
        requestDismiss()
        assertTrue(dismissed)
    }

    @Test
    fun `a provided host opens a slotted alert with the site's properties and every slot`() = runComposeUiTest {
        var opened: DialogProperties? = null
        val host: DialogHost = { _, properties, content ->
            opened = properties
            content()
        }
        setContent {
            AppTheme {
                CompositionLocalProvider(LocalDialogHost provides host) {
                    MeshtasticAlertDialog(
                        onDismissRequest = {},
                        properties = siteProperties,
                        title = { Text("Firmware too old", modifier = Modifier.testTag(TITLE_TAG)) },
                        text = { Text("Update to continue", modifier = Modifier.testTag(CONTENT_TAG)) },
                        confirmButton = { Text("Update", modifier = Modifier.testTag(DIALOG_CONFIRM_BUTTON_TAG)) },
                        dismissButton = { Text("Disconnect", modifier = Modifier.testTag(DIALOG_DISMISS_BUTTON_TAG)) },
                    )
                }
            }
        }

        onNodeWithTag(TITLE_TAG).assertIsDisplayed()
        onNodeWithTag(CONTENT_TAG).assertIsDisplayed()
        onNodeWithTag(DIALOG_CONFIRM_BUTTON_TAG).assertIsDisplayed()
        onNodeWithTag(DIALOG_DISMISS_BUTTON_TAG).assertIsDisplayed()
        assertEquals(siteProperties, opened)
    }

    @Test
    fun `without a host a custom dialog opens its own window`() = runComposeUiTest {
        setContent {
            AppTheme {
                MeshtasticDialogWindow(onDismissRequest = {}) {
                    Text("Scanner", modifier = Modifier.testTag(CONTENT_TAG))
                }
            }
        }

        onNodeWithTag(CONTENT_TAG).assertIsDisplayed()
        onNode(isDialog()).assertExists()
    }

    private companion object {
        const val TITLE_TAG = "title"
        const val CONTENT_TAG = "content"
    }
}
