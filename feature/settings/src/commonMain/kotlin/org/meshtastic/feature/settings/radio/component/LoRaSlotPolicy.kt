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

/**
 * Firmware sizes frequency slots from the region and bandwidth (`RadioInterface::frequencySlotCount`), so an edit from
 * [before] onto a new grid goes back to slot 0, which firmware derives, and one back on [radio]'s grid takes its slot
 * again.
 */
internal fun Config.LoRaConfig.withSlotAfter(before: Config.LoRaConfig, radio: Config.LoRaConfig): Config.LoRaConfig =
    when {
        hasSlotGridOf(before) -> this
        hasSlotGridOf(radio) -> newBuilder().also { wb -> wb.channel_num = radio.channel_num }.build()
        else -> newBuilder().also { wb -> wb.channel_num = 0 }.build()
    }

private fun Config.LoRaConfig.hasSlotGridOf(other: Config.LoRaConfig): Boolean = region == other.region &&
    use_preset == other.use_preset &&
    if (use_preset) modem_preset == other.modem_preset else bandwidth == other.bandwidth
