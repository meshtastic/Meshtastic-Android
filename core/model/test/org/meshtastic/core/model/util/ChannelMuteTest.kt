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
package org.meshtastic.core.model.util

import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.ModuleSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class ChannelMuteTest {

    private val lora = Config.LoRaConfig.Builder().build()

    private fun channel(name: String, muted: Boolean = false, precision: Int? = null) = ChannelSettings.Builder()
        .also { wb ->
            wb.name = name
            wb.psk = ByteArray(16) { name.hashCode().toByte() }.toByteString()
            if (muted || precision != null) {
                wb.module_settings =
                    ModuleSettings.Builder()
                        .also { mb ->
                            mb.is_muted = muted
                            mb.position_precision = precision ?: 0
                        }
                        .build()
            }
        }
        .build()

    private fun channelSet(vararg settings: ChannelSettings) =
        ChannelSet.Builder().also { wb -> wb.settings = settings.toList() }.build()

    // Firmware isMutedForPacket: a DM to us is judged by the sender's node mute, a broadcast by its channel.
    @Test
    fun `only a live broadcast conversation follows the radio mute`() {
        val set = channelSet(channel("Home"), channel("Noisy", muted = true))

        assertTrue(set.isRadioMuted("1^all"))
        assertFalse(set.isRadioMuted("0^all"))
        assertFalse(set.isRadioMuted("1!a1b2c3d4"))
        assertFalse(set.isRadioMuted("~0123456789abcdef^all"))
    }

    // Before firmware 2.7.24 a primary with no module_settings sent full precision (firmware#10513).
    @Test
    fun `muting a legacy primary with no module settings keeps full precision`() {
        val muted = channel("Home").withRadioMute(true, legacyPrimary = true)

        assertEquals(32, muted.module_settings?.position_precision)
        assertTrue(muted.isRadioMuted)
    }

    @Test
    fun `muting keeps the channel's own precision`() {
        val muted = channel("Home", precision = 13).withRadioMute(true, legacyPrimary = true)

        assertEquals(13, muted.module_settings?.position_precision)
    }

    @Test
    fun `an import takes radio mutes from the matching current channel and never from the link`() {
        val current = listOf(channel("Home"), channel("Noisy", muted = true))
        val incoming = listOf(channel("Noisy"), channel("Home"), channel("Stranger", muted = true))

        val result = incoming.withRadioMutesFrom(current, lora, lora)

        assertEquals(listOf(true, false, false), result.map { it.isRadioMuted })
    }

    // Before firmware 2.7.24 a primary with no module_settings sent full precision (firmware#10513).
    @Test
    fun `an import that mutes a channel without module settings keeps the radio's precision`() {
        val current = listOf(channel("Home", muted = true, precision = 32))

        val result = listOf(channel("Home")).withRadioMutesFrom(current, lora, lora)

        assertEquals(32, result[0].module_settings?.position_precision)
        assertTrue(result[0].isRadioMuted)
    }

    @Test
    fun `two slots with the same channel each read their own slot`() = runTest {
        val baseline = listOf(channel("Twin"), channel("Twin"))
        val edited = listOf(channel("Twin"), channel("Twin").newBuilder().also { it.uplink_enabled = true }.build())
        val read = mutableListOf<Int>()

        edited.withFreshRadioMutes(baseline, lora) { slot ->
            read += slot
            baseline[slot]
        }

        assertEquals(listOf(1), read)
    }

    @Test
    fun `renaming the default primary still reads its slot`() = runTest {
        val defaultKey = ByteArray(1) { 1 }.toByteString()
        val baseline = listOf(ChannelSettings.Builder().also { it.psk = defaultKey }.build())
        val edited =
            listOf(
                ChannelSettings.Builder()
                    .also {
                        it.name = "Local"
                        it.psk = defaultKey
                    }
                    .build(),
            )

        val result = edited.withFreshRadioMutes(baseline, lora) { channel("Radio", muted = true) }

        assertTrue(result[0].isRadioMuted)
    }

    @Test
    fun `a second save queued behind one that adopted a radio mute keeps it`() = runTest {
        val shown = listOf(channel("Home"), channel("Noisy"))
        val committed = listOf(channel("Home"), channel("Noisy", muted = true))
        val edited = listOf(channel("Home"), channel("Noisy").newBuilder().also { it.uplink_enabled = true }.build())

        val result = edited.withFreshRadioMutes(committed, lora, shown = shown) { committed[it] }

        assertTrue(result[1].isRadioMuted)
    }

    @Test
    fun `sharing clears every radio mute`() {
        val shared = channelSet(channel("Home", muted = true), channel("Noisy", muted = true)).withoutRadioMutes()

        assertTrue(shared.settings.none { it.isRadioMuted })
    }

    @Test
    fun `an adopted radio mute brings its precision only to a channel without module settings`() = runTest {
        val baseline = listOf(channel("Home"), channel("Noisy"))
        val edited =
            listOf(
                channel("Home", precision = 13),
                channel("Noisy").newBuilder().also { it.uplink_enabled = true }.build(),
            )

        val result = edited.withFreshRadioMutes(baseline, lora) { channel("Radio", muted = true, precision = 32) }

        assertEquals(listOf(true, true), result.map { it.isRadioMuted })
        assertEquals(listOf(13, 32), result.map { it.module_settings?.position_precision })
    }

    @Test
    fun `a mute the user toggled is kept without reading the radio`() = runTest {
        val baseline = listOf(channel("Home"), channel("Noisy"))
        val edited = listOf(channel("Home"), channel("Noisy", muted = true))

        val result = edited.withFreshRadioMutes(baseline, lora) { fail("read slot $it") }

        assertTrue(result[1].isRadioMuted)
    }

    @Test
    fun `a channel shifted by a deletion reads its own old slot`() = runTest {
        val baseline = listOf(channel("Home"), channel("Gone"), channel("Noisy"))
        val edited = listOf(channel("Home"), channel("Noisy"))
        val read = mutableListOf<Int>()

        val result =
            edited.withFreshRadioMutes(baseline, lora) { slot ->
                read += slot
                channel("Radio", muted = slot == 2)
            }

        assertEquals(listOf(2), read)
        assertTrue(result[1].isRadioMuted)
    }
}
