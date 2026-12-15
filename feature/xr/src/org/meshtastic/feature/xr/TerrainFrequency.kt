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
import org.meshtastic.proto.Config
import org.meshtastic.sdk.LoRaFrequency

/** The radio's center frequency, including the primary channel's name when the firmware hashes its slot. */
fun terrainFrequencyMHz(lora: Config.LoRaConfig?, channels: ChannelSet?): Double {
    if (lora == null) return DEFAULT_TERRAIN_FREQUENCY_MHZ
    val name = channels?.settings?.firstOrNull()?.name.orEmpty()
    // A saved override is not range-checked by the firmware, so a non-positive one falls back too.
    return LoRaFrequency.plan(lora, name).frequencyMHz?.toDouble()?.takeIf { it > 0.0 } ?: DEFAULT_TERRAIN_FREQUENCY_MHZ
}

/** Used until the connected radio reports a frequency plan. */
const val DEFAULT_TERRAIN_FREQUENCY_MHZ = 915.0
