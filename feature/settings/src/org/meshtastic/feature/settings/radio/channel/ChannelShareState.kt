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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.meshtastic.core.model.util.getChannelUrl
import org.meshtastic.core.model.util.withoutRadioMutes
import org.meshtastic.proto.ChannelSet

internal class ChannelShareState {
    var shouldAdd by mutableStateOf(false)

    fun uriString(channelSet: ChannelSet): String =
        channelSet.withoutRadioMutes().getChannelUrl(shouldAdd = shouldAdd).toString()
}

@Composable internal fun rememberChannelShareState(): ChannelShareState = remember { ChannelShareState() }
