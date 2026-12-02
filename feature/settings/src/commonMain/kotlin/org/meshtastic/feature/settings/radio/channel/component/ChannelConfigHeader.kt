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
package org.meshtastic.feature.settings.radio.channel.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.channels
import org.meshtastic.core.resources.freq
import org.meshtastic.core.resources.slot
import org.meshtastic.core.resources.slot_auto
import org.meshtastic.core.ui.component.PreferenceCategory

@Composable
internal fun ChannelConfigHeader(frequency: Float, slot: Int, isAutoSlot: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PreferenceCategory(text = stringResource(Res.string.channels))
        Column {
            Text(
                text = "${stringResource(Res.string.freq)}: ${frequency}MHz",
                style = MaterialTheme.typography.labelSmall,
            )
            val auto = if (isAutoSlot) " (${stringResource(Res.string.slot_auto)})" else ""
            Text(text = "${stringResource(Res.string.slot)}: $slot$auto", style = MaterialTheme.typography.labelSmall)
        }
    }
}
