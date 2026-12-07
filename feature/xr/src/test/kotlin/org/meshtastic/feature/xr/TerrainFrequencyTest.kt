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
package org.meshtastic.feature.xr

import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import org.meshtastic.sdk.LoRaFrequency
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class TerrainFrequencyTest {
    private fun lora(block: LoRaConfig.Builder.() -> Unit): LoRaConfig = LoRaConfig.Builder().apply(block).build()

    private fun channels(vararg names: String): ChannelSet = ChannelSet.Builder()
        .apply { settings = names.map { n -> ChannelSettings.Builder().apply { name = n }.build() } }
        .build()

    @Test
    fun `the radio frequency override replaces the fallback`() {
        val lora = lora {
            region = RegionCode.EU_868
            override_frequency = 869.5f
        }

        assertEquals(869.5, terrainFrequencyMHz(lora, channels()))
    }

    @Test
    fun `an unknown region falls back to 915 MHz`() {
        assertEquals(DEFAULT_TERRAIN_FREQUENCY_MHZ, terrainFrequencyMHz(lora {}, channels()))
    }

    @Test
    fun `a non-positive override falls back to 915 MHz`() {
        val lora = lora {
            region = RegionCode.EU_868
            override_frequency = -1f
        }

        assertEquals(DEFAULT_TERRAIN_FREQUENCY_MHZ, terrainFrequencyMHz(lora, channels()))
    }

    @Test
    fun `no radio config yet falls back to 915 MHz`() {
        assertEquals(DEFAULT_TERRAIN_FREQUENCY_MHZ, terrainFrequencyMHz(null, null))
    }

    @Test
    fun `the primary channel name determines the automatic frequency slot`() {
        val lora = lora {
            region = RegionCode.US
            use_preset = true
            modem_preset = ModemPreset.LONG_FAST
        }
        val expected = assertNotNull(LoRaFrequency.plan(lora, "HomeMesh").frequencyMHz).toDouble()

        assertNotEquals(LoRaFrequency.plan(lora, "").frequencyMHz?.toDouble(), expected)
        assertEquals(expected, terrainFrequencyMHz(lora, channels("HomeMesh", "Other")))
    }

    @Test
    fun `a missing primary channel uses the default channel name`() {
        val lora = lora {
            region = RegionCode.EU_868
            use_preset = true
            modem_preset = ModemPreset.LONG_FAST
        }
        val expected = assertNotNull(LoRaFrequency.plan(lora, "").frequencyMHz).toDouble()

        assertNotEquals(DEFAULT_TERRAIN_FREQUENCY_MHZ, expected)
        assertEquals(expected, terrainFrequencyMHz(lora, channels()))
    }
}
