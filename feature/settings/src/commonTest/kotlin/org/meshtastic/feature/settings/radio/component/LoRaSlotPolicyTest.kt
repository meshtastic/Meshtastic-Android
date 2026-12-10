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

import org.meshtastic.proto.Config
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import kotlin.test.Test
import kotlin.test.assertEquals

class LoRaSlotPolicyTest {

    private val radio = lora(channelNum = 20)

    private fun lora(
        region: RegionCode = RegionCode.US,
        preset: ModemPreset = ModemPreset.LONG_FAST,
        usePreset: Boolean = true,
        bandwidth: Int = 0,
        spreadFactor: Int = 0,
        channelNum: Int = 0,
    ) = Config.LoRaConfig.Builder()
        .also { wb ->
            wb.region = region
            wb.modem_preset = preset
            wb.use_preset = usePreset
            wb.bandwidth = bandwidth
            wb.spread_factor = spreadFactor
            wb.channel_num = channelNum
        }
        .build()

    private fun Config.LoRaConfig.edit(on: Config.LoRaConfig = radio, body: (Config.LoRaConfig.Builder) -> Unit) =
        newBuilder().also(body).build().withSlotAfter(before = this, radio = on)

    @Test
    fun `a new preset goes back to the default slot and the radio preset brings its slot back`() {
        val medFast = radio.edit { it.modem_preset = ModemPreset.MEDIUM_FAST }
        assertEquals(0, medFast.channel_num)

        assertEquals(20, medFast.edit { it.modem_preset = ModemPreset.LONG_FAST }.channel_num)
    }

    @Test
    fun `a new region goes back to the default slot and the radio region brings its slot back`() {
        val anz = radio.edit { it.region = RegionCode.ANZ }
        assertEquals(0, anz.channel_num)

        assertEquals(20, anz.edit { it.region = RegionCode.US }.channel_num)
    }

    @Test
    fun `a new custom bandwidth goes back to the default slot and the radio bandwidth brings its slot back`() {
        val custom = lora(usePreset = false, bandwidth = 250, channelNum = 20)

        val narrower = custom.edit(on = custom) { it.bandwidth = 125 }
        assertEquals(0, narrower.channel_num)

        assertEquals(20, narrower.edit(on = custom) { it.bandwidth = 250 }.channel_num)
    }

    @Test
    fun `leaving the preset for custom settings goes back to the default slot`() {
        assertEquals(0, radio.edit { it.use_preset = false }.channel_num)
    }

    @Test
    fun `an edit that keeps the slot grid keeps a slot the user typed`() {
        val typed = radio.edit { it.modem_preset = ModemPreset.MEDIUM_FAST }.edit { it.channel_num = 7 }

        assertEquals(7, typed.edit { it.spread_factor = 9 }.channel_num)
        assertEquals(7, typed.edit { it.modem_preset = ModemPreset.MEDIUM_FAST }.channel_num)
    }
}
