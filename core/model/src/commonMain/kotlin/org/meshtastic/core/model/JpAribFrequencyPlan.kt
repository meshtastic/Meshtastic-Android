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
@file:Suppress("MagicNumber")

package org.meshtastic.core.model

import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import org.meshtastic.sdk.LoRaFrequency
import org.meshtastic.sdk.LoRaFrequencyPlan
import org.meshtastic.sdk.LoRaRegionInfo
import org.meshtastic.sdk.modemParams

private const val DEFAULT_BANDWIDTH_KHZ = 250.0f
private const val KHZ_PER_MHZ = 1000.0f
private const val JP_ARIB_UNIT_CHANNEL_MHZ = 0.2f
private const val JP_ARIB_BAND_SPLIT_MHZ = 922.3f
private const val UNIT_ROUNDING_EPSILON = 1e-6f
private const val FLOAT32_ENDPOINT_ULP_SCALE = 1.5e-7f
private const val MAX_TOLERANCE_SLOT_FRACTION = 0.25f

private data class JpAribSlotPlan(
    val width: Float,
    val count: Int,
    val firstCenter: Float,
    val lowerCount: Int,
    val upperFirstCenter: Float,
) {
    fun centerFreq(slotIndex: Int): Float = if (lowerCount < count && slotIndex >= lowerCount) {
        upperFirstCenter + (slotIndex - lowerCount).toFloat() * width
    } else {
        firstCenter + slotIndex.toFloat() * width
    }
}

private fun jpAribSlotPlan(region: LoRaRegionInfo, bandwidthKHz: Float): JpAribSlotPlan {
    val bwMHz = bandwidthKHz / KHZ_PER_MHZ
    val effectivePadding =
        if (bwMHz > 0f) {
            val numUnits = ((bwMHz / JP_ARIB_UNIT_CHANNEL_MHZ) * (1f - UNIT_ROUNDING_EPSILON)).toInt() + 1
            val slotSpan = numUnits.toFloat() * JP_ARIB_UNIT_CHANNEL_MHZ
            if (slotSpan > bwMHz) (slotSpan - bwMHz) * 0.5f else 0f
        } else {
            region.paddingMHz
        }
    val width = region.spacingMHz + effectivePadding * 2f + bwMHz
    val centerOffset = bwMHz * 0.5f + effectivePadding
    val lowerFirst = region.freqStartMHz + centerOffset
    val upperFirst = JP_ARIB_BAND_SPLIT_MHZ + centerOffset
    val countSubBand: (Float, Float) -> Int = { subStart, subEnd ->
        val span = subEnd - subStart
        if (width <= 0f || span + region.spacingMHz <= 0f) {
            0
        } else {
            // Absorb ~1 ULP of float32 endpoint cancellation (e.g. 922.3f - 920.5f) without inflating narrow slots.
            val tol = minOf(subEnd * FLOAT32_ENDPOINT_ULP_SCALE, width * MAX_TOLERANCE_SLOT_FRACTION)
            (((span + region.spacingMHz + tol) / width) * (1f + UNIT_ROUNDING_EPSILON)).toInt()
        }
    }
    val lowerCount = countSubBand(region.freqStartMHz, JP_ARIB_BAND_SPLIT_MHZ)
    val upperCount = countSubBand(JP_ARIB_BAND_SPLIT_MHZ, region.freqEndMHz)
    val firstCenter = if (lowerCount > 0 || upperCount == 0) lowerFirst else upperFirst
    return JpAribSlotPlan(width, lowerCount + upperCount, firstCenter, lowerCount, upperFirst)
}

/**
 * Resolves the LoRa frequency plan for this config and [primaryChannelName], delegating directly to
 * [LoRaFrequency.plan] for every non-JP region and for pre-ARIB JP firmware (`jpAribGrid = false`).
 *
 * When [jpAribGrid] is `true` ([Capabilities.supportsJpAribSlotGrid]) and `region == RegionCode.JP`, applies the ARIB
 * STD-T108 200 kHz unit-channel raster and 922.3 MHz sub-band split (`meshtastic/firmware#11559`).
 *
 * TODO(meshtastic/meshtastic-sdk#302): Replace this local JP-only shim with a direct SDK `LoRaFrequency.plan` call once
 *   SDK #302 ships in a published `org.meshtastic:sdk-core` release.
 */
fun LoRaConfig.frequencyPlan(primaryChannelName: String = "", jpAribGrid: Boolean = false): LoRaFrequencyPlan =
    if (!jpAribGrid || region != RegionCode.JP) {
        LoRaFrequency.plan(this, primaryChannelName)
    } else {
        jpAribFrequencyPlan(primaryChannelName)
    }

private fun LoRaConfig.jpAribFrequencyPlan(primaryChannelName: String): LoRaFrequencyPlan {
    val regionInfo = LoRaRegionInfo.forRegion(RegionCode.JP)
    var bandwidthKHz =
        if (use_preset) {
            modem_preset.modemParams(regionInfo.wideLora).bandwidthKHz
        } else {
            LoRaFrequency.bandwidthKHzForCode(bandwidth).let { if (it <= 0f) DEFAULT_BANDWIDTH_KHZ else it }
        }
    var plan = jpAribSlotPlan(regionInfo, bandwidthKHz)
    if (!use_preset && (regionInfo.freqEndMHz - regionInfo.freqStartMHz < plan.width || plan.count == 0)) {
        bandwidthKHz = regionInfo.defaultPreset.modemParams(regionInfo.wideLora).bandwidthKHz
        plan = jpAribSlotPlan(regionInfo, bandwidthKHz)
    }
    return if (override_frequency != 0f) {
        LoRaFrequencyPlan(
            region = regionInfo,
            bandwidthKHz = bandwidthKHz,
            numChannels = plan.count,
            slot = null,
            frequencyMHz = override_frequency + frequency_offset,
        )
    } else {
        val hashedName = LoRaFrequency.hashedChannelName(primaryChannelName, use_preset, modem_preset)
        val slot = LoRaFrequency.resolveSlot(regionInfo, plan.count, hashedName, channel_num)
        val frequencyMHz = slot?.let { plan.centerFreq(it - 1) + frequency_offset }
        LoRaFrequencyPlan(
            region = regionInfo,
            bandwidthKHz = bandwidthKHz,
            numChannels = plan.count,
            slot = slot,
            frequencyMHz = frequencyMHz,
        )
    }
}
