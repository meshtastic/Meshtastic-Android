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
package org.meshtastic.feature.settings.files

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.apply
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.config_files_bad_value
import org.meshtastic.core.resources.config_files_hidden
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.short_name
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceProfile
import org.meshtastic.proto.LocalConfig
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ProfileRowTest {
    @Test
    fun invalidEditStaysOpenAndCancelLeavesTheDraftAlone() = runComposeUiTest {
        val root = ProfileField()
        val field = root.children().single { it.name == "shortName" }
        var changes = 0
        setContent {
            ProfileRow(
                field = field,
                parentType = root.type.serialName,
                enabled = true,
                onNavigate = {},
                onEdit = { _, input ->
                    if (input == "Test") changes++
                    input == "Test"
                },
            )
        }
        onNodeWithText(getString(Res.string.short_name)).performClick()
        onNode(hasSetTextAction()).performTextReplacement("Too long")
        onNodeWithText(getString(Res.string.apply)).performClick()
        onNodeWithText(getString(Res.string.config_files_bad_value)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.cancel)).performClick()
        assertEquals(0, changes)
        onNodeWithText(getString(Res.string.short_name)).performClick()
        onNode(hasSetTextAction()).performTextReplacement("Test")
        onNodeWithText(getString(Res.string.apply)).performClick()
        assertEquals(1, changes)
    }

    @Test
    fun credentialsAreMaskedInTheList() = runComposeUiTest {
        val network = Config.NetworkConfig.Builder().apply { wifi_psk = "test-only" }.build()
        val profile =
            DeviceProfile.Builder()
                .apply {
                    config = LocalConfig.Builder().also { it.network = network }.build()
                }
                .build()
        val root = ProfileField(value = ProfileDocument.open(profile).initial)
        val field =
            listOf("config", "network", "wifiPsk").fold(root) { item, key ->
                item.children().single { it.name == key }
            }
        setContent {
            ProfileRow(
                field = field,
                parentType = "meshtastic.Config.NetworkConfig",
                enabled = true,
                onNavigate = {},
                onEdit = { _, _ -> false },
            )
        }
        onNodeWithText(getString(Res.string.config_files_hidden)).assertIsDisplayed()
        onNodeWithText("test-only").assertDoesNotExist()
    }
}
