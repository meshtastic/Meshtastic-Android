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
package org.meshtastic.feature.settings.debugging

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.bluetooth
import org.meshtastic.core.resources.debug_log_connected
import org.meshtastic.core.resources.debug_log_replay
import org.meshtastic.core.resources.demo_mode
import org.meshtastic.core.resources.network
import org.meshtastic.core.resources.serial
import org.meshtastic.feature.settings.debugging.DebugViewModel.UiMeshLog

/** How the entry reached the app: the link, when that connection started, and whether the radio replayed it. */
@Composable
internal fun DebugItemConnection(log: UiMeshLog, isSelected: Boolean) {
    val link =
        when (log.link) {
            InterfaceId.BLUETOOTH -> stringResource(Res.string.bluetooth)

            InterfaceId.TCP,
            InterfaceId.WEBSOCKET,
            -> stringResource(Res.string.network)

            InterfaceId.SERIAL -> stringResource(Res.string.serial)

            InterfaceId.MOCK,
            InterfaceId.REPLAY,
            -> stringResource(Res.string.demo_mode)

            InterfaceId.NOP,
            null,
            -> null
        }
    val connected = log.formattedConnectedDate?.let { stringResource(Res.string.debug_log_connected, it) }
    val replay = if (log.isReplay) stringResource(Res.string.debug_log_replay) else null
    val parts = listOfNotNull(link, connected, replay)
    if (parts.isEmpty()) return
    Text(
        text = parts.joinToString(" · "),
        modifier = Modifier.padding(bottom = if (isSelected) 8.dp else 4.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = if (isSelected) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall,
    )
}
