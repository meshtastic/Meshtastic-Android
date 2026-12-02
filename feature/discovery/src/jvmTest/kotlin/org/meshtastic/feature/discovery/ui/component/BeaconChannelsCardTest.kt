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
package org.meshtastic.feature.discovery.ui.component

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import okio.ByteString
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.discovery.BeaconChannel
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import kotlin.test.Test
import kotlin.test.assertEquals

/** Each beacon channel row is one checkbox target named by the channel. */
@OptIn(ExperimentalTestApi::class)
class BeaconChannelsCardTest {

    private val channel = BeaconChannel(name = "hikers", psk = ByteString.EMPTY, preset = null, region = RegionCode.US)

    @Test
    fun `tapping a channel name toggles that channel once`() = runComposeUiTest {
        val toggled = mutableListOf<String>()
        setContent {
            AppTheme {
                BeaconChannelsCard(
                    channels = listOf(channel),
                    selectedIds = emptySet(),
                    onToggle = { toggled += it },
                    enabled = true,
                )
            }
        }

        onNodeWithText("hikers", useUnmergedTree = true).performClick()

        runOnIdle { assertEquals(listOf(channel.id), toggled) }
    }

    @Test
    fun `a channel row carries its checked state with its name`() = runComposeUiTest {
        // A row that is clickable but not toggleable reads its name without saying whether the channel is selected.
        setContent {
            AppTheme {
                BeaconChannelsCard(channels = listOf(channel), selectedIds = emptySet(), onToggle = {}, enabled = true)
            }
        }

        onNode(hasText("hikers") and isToggleable()).assertIsOff()
    }
}
