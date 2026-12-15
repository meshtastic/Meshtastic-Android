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
package org.meshtastic.core.model

import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import org.meshtastic.sdk.LoRaFrequency
import org.meshtastic.sdk.modemParams
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JpAribFrequencyPlanTest {

    private fun lora(region: RegionCode, preset: ModemPreset, channelNum: Int = 0) = LoRaConfig.Builder()
        .also { wb ->
            wb.use_preset = true
            wb.modem_preset = preset
            wb.region = region
            wb.channel_num = channelNum
        }
        .build()

    private fun customLora(region: RegionCode, bandwidthCode: Int, channelNum: Int = 0) = LoRaConfig.Builder()
        .also { wb ->
            wb.use_preset = false
            wb.bandwidth = bandwidthCode
            wb.region = region
            wb.channel_num = channelNum
        }
        .build()

    private fun LoRaConfig.freqAt(slot: Int, jpAribGrid: Boolean): Float =
        newBuilder().also { wb -> wb.channel_num = slot }.build().frequencyPlan("", jpAribGrid).frequencyMHz!!

    @Test
    fun jp_defaults_to_legacy_unbonded_grid_without_arib_flag() {
        // Pre-firmware#11559 JP radios step slots by raw modem bandwidth from 920.5 MHz without 200 kHz bonding.
        val narrowSlow = lora(RegionCode.JP, ModemPreset.NARROW_SLOW)
        val narrowPlan = narrowSlow.frequencyPlan("", jpAribGrid = false)
        assertEquals(48, narrowSlow.frequencyPlan().numChannels)
        assertEquals(48, narrowPlan.numChannels)
        assertEquals(20, narrowPlan.slot)
        assertEquals(920.59375f, narrowSlow.freqAt(2, jpAribGrid = false), 0.001f)
        assertEquals(921.71875f, narrowPlan.frequencyMHz!!, 0.001f)

        val liteFast = lora(RegionCode.JP, ModemPreset.LITE_FAST)
        val litePlan = liteFast.frequencyPlan("", jpAribGrid = false)
        assertEquals(24, litePlan.numChannels)
        assertEquals(2, litePlan.slot)
        assertEquals(920.6875f, litePlan.frequencyMHz!!, 0.001f)

        val longFast = lora(RegionCode.JP, ModemPreset.LONG_FAST)
        val longFastPlan = longFast.frequencyPlan("", jpAribGrid = false)
        assertEquals(12, longFastPlan.numChannels)
        assertEquals(12, longFastPlan.slot)
        assertEquals(920.625f, longFast.freqAt(1, jpAribGrid = false), 0.001f)
        assertEquals(923.375f, longFastPlan.frequencyMHz!!, 0.001f)

        val shortTurbo = lora(RegionCode.JP, ModemPreset.SHORT_TURBO)
        val turboPlan = shortTurbo.frequencyPlan("", jpAribGrid = false)
        assertEquals(6, turboPlan.numChannels)
        assertEquals(6, turboPlan.slot)
        assertEquals(920.75f, shortTurbo.freqAt(1, jpAribGrid = false), 0.001f)
        assertEquals(923.25f, turboPlan.frequencyMHz!!, 0.001f)
    }

    @Test
    fun jp_narrow_and_lite_presets_use_15_200kHz_unit_channels() {
        // ARIB STD-T108: 62.5 kHz and 125 kHz occupy 1 unit channel (0.2 MHz): 9 lower + 6 upper = 15 slots.
        for (preset in listOf(ModemPreset.NARROW_SLOW, ModemPreset.LITE_FAST)) {
            val cfg = lora(RegionCode.JP, preset)
            assertEquals(15, cfg.frequencyPlan(jpAribGrid = true).numChannels)
            assertEquals(920.6f, cfg.freqAt(1, jpAribGrid = true), 0.001f)
            assertEquals(920.8f, cfg.freqAt(2, jpAribGrid = true), 0.001f)
            assertEquals(922.2f, cfg.freqAt(9, jpAribGrid = true), 0.001f)
            assertEquals(922.4f, cfg.freqAt(10, jpAribGrid = true), 0.001f)
            assertEquals(923.4f, cfg.freqAt(15, jpAribGrid = true), 0.001f)
        }

        val narrowSlowPlan = lora(RegionCode.JP, ModemPreset.NARROW_SLOW).frequencyPlan(jpAribGrid = true)
        assertEquals(2, narrowSlowPlan.slot)
        assertEquals(920.8f, narrowSlowPlan.frequencyMHz!!, 0.001f)

        val narrowFastPlan = lora(RegionCode.JP, ModemPreset.NARROW_FAST).frequencyPlan(jpAribGrid = true)
        assertEquals(11, narrowFastPlan.slot)
        assertEquals(922.6f, narrowFastPlan.frequencyMHz!!, 0.001f)

        val liteFastPlan = lora(RegionCode.JP, ModemPreset.LITE_FAST).frequencyPlan(jpAribGrid = true)
        assertEquals(5, liteFastPlan.slot)
        assertEquals(921.4f, liteFastPlan.frequencyMHz!!, 0.001f)
    }

    @Test
    fun jp_250kHz_presets_bond_two_unit_channels_without_crossing_922_3_MHz() {
        // ARIB STD-T108 Table 3-2: 250 kHz bonds 2 unit channels (0.4 MHz): 4 lower + 3 upper = 7 slots.
        val longFast = lora(RegionCode.JP, ModemPreset.LONG_FAST)
        val plan = longFast.frequencyPlan(jpAribGrid = true)
        assertEquals(7, plan.numChannels)
        assertEquals(6, plan.slot)
        val expected = listOf(920.7f, 921.1f, 921.5f, 921.9f, 922.5f, 922.9f, 923.3f)
        expected.forEachIndexed { index, freq ->
            assertEquals(freq, longFast.freqAt(index + 1, jpAribGrid = true), 0.001f)
        }
    }

    @Test
    fun jp_500kHz_turbo_presets_bond_three_unit_channels() {
        // ARIB STD-T108 Table 3-3: 500 kHz bonds 3 unit channels (0.6 MHz): 3 lower + 2 upper = 5 slots.
        val shortTurbo = lora(RegionCode.JP, ModemPreset.SHORT_TURBO)
        val plan = shortTurbo.frequencyPlan(jpAribGrid = true)
        assertEquals(5, plan.numChannels)
        assertEquals(1, plan.slot)
        val expected = listOf(920.8f, 921.4f, 922.0f, 922.6f, 923.2f)
        expected.forEachIndexed { index, freq ->
            assertEquals(freq, shortTurbo.freqAt(index + 1, jpAribGrid = true), 0.001f)
        }
    }

    @Test
    fun jp_custom_bandwidths_and_overrides_follow_unit_channel_grid() {
        // 203.125 kHz (wire code 200) exceeds 1 unit channel (200 kHz) so it bonds 2 units (400 kHz -> 7 slots).
        val bw203 = customLora(RegionCode.JP, bandwidthCode = 200)
        assertEquals(7, bw203.frequencyPlan(jpAribGrid = true).numChannels)
        assertEquals(920.7f, bw203.freqAt(1, jpAribGrid = true), 0.001f)
        assertEquals(922.5f, bw203.freqAt(5, jpAribGrid = true), 0.001f)

        // 406.25 kHz (wire code 400) exceeds 2 unit channels (400 kHz) so it bonds 3 units (600 kHz -> 5 slots).
        val bw406 = customLora(RegionCode.JP, bandwidthCode = 400)
        assertEquals(5, bw406.frequencyPlan(jpAribGrid = true).numChannels)
        assertEquals(920.8f, bw406.freqAt(1, jpAribGrid = true), 0.001f)
        assertEquals(922.6f, bw406.freqAt(4, jpAribGrid = true), 0.001f)

        // Custom bandwidth wider than either sub-band (2000 kHz -> 0 slots) falls back to region default (250 kHz).
        val tooWide = customLora(RegionCode.JP, bandwidthCode = 2000).frequencyPlan(jpAribGrid = true)
        assertEquals(250.0f, tooWide.bandwidthKHz, 0.001f)
        assertEquals(7, tooWide.numChannels)

        val narrowSlowSlot2 = lora(RegionCode.JP, ModemPreset.NARROW_SLOW, channelNum = 2)
        val offset = narrowSlowSlot2.newBuilder().also { wb -> wb.frequency_offset = 0.01f }.build()
        assertEquals(920.81f, offset.frequencyPlan(jpAribGrid = true).frequencyMHz!!, 0.001f)
        assertEquals(920.60375f, offset.frequencyPlan(jpAribGrid = false).frequencyMHz!!, 0.001f)

        val overrideFreq =
            narrowSlowSlot2
                .newBuilder()
                .also { wb ->
                    wb.override_frequency = 922.7f
                    wb.frequency_offset = 0.01f
                }
                .build()
        val aribOverride = overrideFreq.frequencyPlan(jpAribGrid = true)
        val legacyOverride = overrideFreq.frequencyPlan(jpAribGrid = false)
        assertNull(aribOverride.slot)
        assertNull(legacyOverride.slot)
        assertEquals(15, aribOverride.numChannels)
        assertEquals(48, legacyOverride.numChannels)
        assertEquals(922.71f, aribOverride.frequencyMHz!!, 0.001f)
        assertEquals(922.71f, legacyOverride.frequencyMHz!!, 0.001f)
    }

    @Test
    fun jp_slots_stay_within_band_edges_and_never_straddle_922_3_MHz() {
        val jpPresets =
            listOf(ModemPreset.NARROW_SLOW, ModemPreset.LITE_FAST, ModemPreset.LONG_FAST, ModemPreset.SHORT_TURBO)
        for (preset in jpPresets) {
            val cfg = lora(RegionCode.JP, preset)
            val slotCount = cfg.frequencyPlan(jpAribGrid = true).numChannels
            assertTrue(slotCount > 0, "$preset must yield at least one JP ARIB slot")
            val halfBw = preset.modemParams().bandwidthKHz / 1000f * 0.5f
            var prevUpper = 0f
            for (slot in 1..slotCount) {
                val center = cfg.freqAt(slot, jpAribGrid = true)
                val lo = center - halfBw
                val hi = center + halfBw
                assertTrue(lo >= 920.5f - 1e-4f, "$preset slot $slot lower edge $lo < 920.5")
                assertTrue(hi <= 923.5f + 1e-4f, "$preset slot $slot upper edge $hi > 923.5")
                if (slot > 1) {
                    assertTrue(lo >= prevUpper - 1e-4f, "$preset slot $slot overlaps previous ($lo < $prevUpper)")
                }
                assertTrue(
                    hi <= 922.3f + 1e-4f || lo >= 922.3f - 1e-4f,
                    "$preset slot $slot [$lo, $hi] straddles 922.3 MHz",
                )
                prevUpper = hi
            }
        }
    }

    @Test
    fun jp_channel_follows_capabilities_firmware_gate() {
        val defaultSettings = ChannelSettings.Builder().build()
        val narrowSlowSlot2 = lora(RegionCode.JP, ModemPreset.NARROW_SLOW, channelNum = 2)
        val longFastAuto = lora(RegionCode.JP, ModemPreset.LONG_FAST)

        for (legacyVersion in listOf("2.7.26", "2.8.0", "2.8.2", null)) {
            val arib = Capabilities(legacyVersion).supportsJpAribSlotGrid
            val narrow = Channel(defaultSettings, narrowSlowSlot2, arib).frequencyPlan
            assertEquals(2, narrow.slot)
            assertEquals(920.59375f, narrow.frequencyMHz!!, 0.001f)

            val longFast = Channel(defaultSettings, longFastAuto, arib).frequencyPlan
            assertEquals(12, longFast.slot)
            assertEquals(923.375f, longFast.frequencyMHz!!, 0.001f)
        }

        val arib = Capabilities("2.8.3").supportsJpAribSlotGrid
        val narrow = Channel(defaultSettings, narrowSlowSlot2, arib).frequencyPlan
        assertEquals(2, narrow.slot)
        assertEquals(920.8f, narrow.frequencyMHz!!, 0.001f)

        val longFast = Channel(defaultSettings, longFastAuto, arib).frequencyPlan
        assertEquals(6, longFast.slot)
        assertEquals(922.9f, longFast.frequencyMHz!!, 0.001f)
    }

    @Test
    fun non_jp_regions_are_unaffected_by_jp_arib_grid_flag() {
        val cases =
            listOf(
                lora(RegionCode.US, ModemPreset.LONG_FAST) to "LongFast",
                lora(RegionCode.EU_868, ModemPreset.LONG_FAST) to "LongFast",
                lora(RegionCode.EU_866, ModemPreset.LITE_FAST) to "LiteFast",
                lora(RegionCode.EU_N_868, ModemPreset.NARROW_SLOW) to "NarrowSlow",
                lora(RegionCode.ITU1_2M, ModemPreset.TINY_FAST) to "TinyFast",
                lora(RegionCode.UNSET, ModemPreset.LONG_FAST) to "LongFast",
            )
        for ((cfg, name) in cases) {
            val sdkPlan = LoRaFrequency.plan(cfg, name)
            assertEquals(sdkPlan, cfg.frequencyPlan(name, jpAribGrid = false))
            assertEquals(sdkPlan, cfg.frequencyPlan(name, jpAribGrid = true))
        }
    }
}
