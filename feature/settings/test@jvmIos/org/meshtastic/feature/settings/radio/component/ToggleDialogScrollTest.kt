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
package org.meshtastic.feature.settings.radio.component

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.model.Channel
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.settings.radio.channel.component.EditChannelDialog
import org.meshtastic.proto.DeviceProfile
import kotlin.test.Test

/** `performScrollTo` throws when nothing around the toggle scrolls, which is how these dialogs cut it off. */
@OptIn(ExperimentalTestApi::class)
class ToggleDialogScrollTest {
    @Test
    fun `the last toggle of the channel dialog can be scrolled to`() = runComposeUiTest {
        setContent {
            AppTheme {
                EditChannelDialog(
                    channelSettings = Channel.default.settings,
                    onAddClick = { _, _ -> },
                    onDismissRequest = {},
                    canMuteOnRadio = true,
                )
            }
        }
        assertLastToggleScrollsIntoView()
    }

    @Test
    fun `the last toggle of the profile dialog can be scrolled to`() = runComposeUiTest {
        setContent {
            AppTheme {
                EditDeviceProfileDialog(
                    title = "",
                    deviceProfile = DeviceProfile.Builder().build(),
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }
        assertLastToggleScrollsIntoView()
    }

    private fun ComposeUiTest.assertLastToggleScrollsIntoView() {
        onAllNodes(isToggleable()).onLast().performScrollTo().assertIsDisplayed()
    }
}
