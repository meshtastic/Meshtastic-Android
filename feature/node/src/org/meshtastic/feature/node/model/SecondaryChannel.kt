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
package org.meshtastic.feature.node.model

import androidx.compose.runtime.Immutable
import org.meshtastic.core.model.Channel
import org.meshtastic.core.model.util.CHANNEL_REPLACEMENT_SLOT_COUNT
import org.meshtastic.core.model.util.isChannelPlaceholder
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.Config

/** An enabled secondary channel (`index` in `1..7`) that can be picked for channel-encrypted node requests. */
@Immutable data class SecondaryChannel(val index: Int, val name: String)

/**
 * Extracts enabled secondary channels from this [ChannelSet], excluding channel 0 (Primary) and blank placeholder
 * padding slots. Firmware treats `channel == 0` on non-PKI unicasts as unset and substitutes `node->channel`.
 */
fun ChannelSet.enabledSecondaryChannels(): List<SecondaryChannel> {
    val loraConfig = lora_config ?: Config.LoRaConfig.Builder().build()
    return settings.withIndex().mapNotNull { (index, channelSettings) ->
        if (index !in 1 until CHANNEL_REPLACEMENT_SLOT_COUNT || channelSettings.isChannelPlaceholder()) {
            null
        } else {
            SecondaryChannel(index = index, name = Channel(channelSettings, loraConfig).name)
        }
    }
}
