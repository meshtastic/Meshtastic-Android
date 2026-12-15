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
package org.meshtastic.feature.settings.radio.channel

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.model.Capabilities
import org.meshtastic.core.model.Channel
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.freq
import org.meshtastic.core.resources.getString
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.settings.radio.channel.component.ChannelConfigHeader
import org.meshtastic.feature.settings.radio.channel.component.ChannelPskEditState
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import org.meshtastic.proto.ModuleSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChannelConfigScreenTest {
    @Test
    fun `psk edit state round-trips through saveable flags for all boolean combinations`() {
        for (canGenerate in listOf(false, true)) {
            for (generated in listOf(false, true)) {
                for (edited in listOf(false, true)) {
                    val original =
                        ChannelPskEditState(
                            canGeneratePskForName = canGenerate,
                            generatedPskForName = generated,
                            pskExplicitlyEdited = edited,
                        )
                    val restored = original.toSaveableFlags().toChannelPskEditState()
                    assertEquals(original, restored)
                }
            }
        }
    }

    @Test
    fun `move forward shifts element to higher index`() {
        val list = mutableListOf("A", "B", "C", "D")
        list.move(fromIndex = 1, toIndex = 3)
        assertEquals(listOf("A", "C", "D", "B"), list)
    }

    @Test
    fun `move backward shifts element to lower index`() {
        val list = mutableListOf("A", "B", "C", "D")
        list.move(fromIndex = 3, toIndex = 1)
        assertEquals(listOf("A", "D", "B", "C"), list)
    }

    @Test
    fun `replaceAll clears and refills with given size and value`() {
        val list =
            mutableListOf(
                ChannelPskEditState(canGeneratePskForName = true),
                ChannelPskEditState(generatedPskForName = true),
            )
        val fillValue = ChannelPskEditState(pskExplicitlyEdited = true)
        list.replaceAll(size = 3, value = fillValue)
        assertEquals(3, list.size)
        assertTrue(list.all { it == fillValue })
    }

    @Test
    fun `replaceWith clears and refills with committed values`() {
        val list = mutableListOf("draft", "stale")

        list.replaceWith(listOf("committed"))

        assertEquals(listOf("committed"), list)
    }

    @Test
    fun `replaceAll clears committed channel psk generation eligibility`() {
        val list = mutableListOf(ChannelPskEditState(canGeneratePskForName = true, generatedPskForName = true))

        list.replaceAll(size = 1, value = ChannelPskEditState())

        assertEquals(listOf(ChannelPskEditState()), list)
    }

    private val publicPrimary = Channel.default.settings
    private val secondary = ChannelSettings.Builder().also { wb -> wb.name = "Second" }.build()

    @Test
    fun `editing a secondary resolves its key against the primary`() {
        assertSame(publicPrimary, listOf(publicPrimary, secondary).primaryFor(index = 1))
    }

    @Test
    fun `editing the primary has no other channel to inherit a key from`() {
        assertNull(listOf(publicPrimary, secondary).primaryFor(index = 0))
    }

    private val shareLocationPrimary =
        ChannelSettings.Builder()
            .also { wb ->
                wb.module_settings = ModuleSettings.Builder().also { mb -> mb.position_precision = 15 }.build()
            }
            .build()

    @Test
    fun `empty channel list has no location sharing channel without secondary channel location support`() {
        assertEquals(-1, determineLocationSharingChannel(Capabilities("2.6.9"), emptyList()))
    }

    @Test
    fun `empty channel list has no location sharing channel with secondary channel location support`() {
        assertEquals(-1, determineLocationSharingChannel(Capabilities("2.8.0"), emptyList()))
    }

    @Test
    fun `primary channel sharing location is selected without secondary channel location support`() {
        assertEquals(0, determineLocationSharingChannel(Capabilities("2.6.9"), listOf(shareLocationPrimary)))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `jp narrow slow slot 2 header frequency follows firmware version`() = runComposeUiTest {
        val jpNarrowSlowSlot2 =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.JP
                    wb.use_preset = true
                    wb.modem_preset = ModemPreset.NARROW_SLOW
                    wb.channel_num = 2
                }
                .build()
        val legacyChannel = primaryChannelForConfig(publicPrimary, jpNarrowSlowSlot2, Capabilities("2.7.26"))
        val aribChannel = primaryChannelForConfig(publicPrimary, jpNarrowSlowSlot2, Capabilities("2.8.3"))
        val unknownChannel = primaryChannelForConfig(publicPrimary, jpNarrowSlowSlot2, Capabilities("0.0.0"))

        assertEquals(920.59375f, legacyChannel.frequencyPlan.frequencyMHz!!, 0.001f)
        assertEquals(920.59375f, unknownChannel.frequencyPlan.frequencyMHz!!, 0.001f)
        assertEquals(920.8f, aribChannel.frequencyPlan.frequencyMHz!!, 0.001f)

        val aribFreq = aribChannel.frequencyPlan.frequencyMHz!!
        setContent { AppTheme { ChannelConfigHeader(frequency = aribFreq, slot = 2, isAutoSlot = false) } }

        onNodeWithText("${getString(Res.string.freq)}: ${aribFreq}MHz").assertIsDisplayed()
    }
}
