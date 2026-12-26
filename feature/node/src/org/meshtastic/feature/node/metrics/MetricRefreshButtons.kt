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
package org.meshtastic.feature.node.metrics

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.request_neighbor_info
import org.meshtastic.core.resources.request_position
import org.meshtastic.core.resources.request_telemetry
import org.meshtastic.core.resources.request_traceroute
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Refresh
import org.meshtastic.feature.node.component.CooldownIconButton

@Composable
internal fun RequestTelemetryButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        RefreshIcon(contentDescription = stringResource(Res.string.request_telemetry))
    }
}

@Composable
internal fun RequestPositionButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) { RefreshIcon(contentDescription = stringResource(Res.string.request_position)) }
}

@Composable
internal fun RequestNeighborInfoButton(onClick: () -> Unit, cooldownTimestamp: Long?) {
    val label = stringResource(Res.string.request_neighbor_info)
    CooldownIconButton(onClick = onClick, label = label, cooldownTimestamp = cooldownTimestamp) {
        RefreshIcon(contentDescription = label)
    }
}

@Composable
internal fun RequestTracerouteButton(onClick: () -> Unit, cooldownTimestamp: Long?) {
    val label = stringResource(Res.string.request_traceroute)
    CooldownIconButton(onClick = onClick, label = label, cooldownTimestamp = cooldownTimestamp) {
        RefreshIcon(contentDescription = label)
    }
}

@Composable
private fun RefreshIcon(contentDescription: String?) {
    Icon(imageVector = MeshtasticIcons.Refresh, contentDescription = contentDescription)
}
