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

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.request_channel_tooltip_hint
import org.meshtastic.core.resources.request_neighbor_info
import org.meshtastic.core.resources.request_on_channel
import org.meshtastic.core.resources.request_position
import org.meshtastic.core.resources.request_telemetry
import org.meshtastic.core.resources.request_traceroute
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Refresh
import org.meshtastic.feature.node.component.CooldownIconButton
import org.meshtastic.feature.node.component.RequestChannelDropdownMenu
import org.meshtastic.feature.node.component.onSecondaryClick
import org.meshtastic.feature.node.model.SecondaryChannel
import org.meshtastic.feature.node.model.withPositionSharing

private val REFRESH_BUTTON_TOUCH_TARGET = 48.dp

@Composable
internal fun RequestTelemetryButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        RefreshIcon(contentDescription = stringResource(Res.string.request_telemetry))
    }
}

@Composable
internal fun RequestPositionButton(
    onClick: () -> Unit,
    secondaryChannels: List<SecondaryChannel> = emptyList(),
    onSelectChannel: (Int) -> Unit = {},
) {
    val label = stringResource(Res.string.request_position)
    val positionChannels = secondaryChannels.withPositionSharing()
    if (positionChannels.isEmpty()) {
        IconButton(onClick = onClick) { RefreshIcon(contentDescription = label) }
        return
    }
    var expanded by remember { mutableStateOf(false) }
    val longClickLabel = stringResource(Res.string.request_on_channel)
    val tooltipText = stringResource(Res.string.request_channel_tooltip_hint, label)
    Box {
        Box(
            modifier =
            Modifier.size(REFRESH_BUTTON_TOUCH_TARGET)
                .clip(CircleShape)
                .combinedClickable(
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = { expanded = true },
                    onLongClickLabel = longClickLabel,
                )
                .onSecondaryClick(enabled = true) { expanded = true },
            contentAlignment = Alignment.Center,
        ) {
            LabelTooltipIcon(
                imageVector = MeshtasticIcons.Refresh,
                text = label,
                tooltipText = tooltipText,
                hoverOnly = true,
            )
        }
        RequestChannelDropdownMenu(
            expanded = expanded,
            secondaryChannels = positionChannels,
            onSelectChannel = onSelectChannel,
            onDismiss = { expanded = false },
        )
    }
}

@Composable
internal fun RequestNeighborInfoButton(onClick: () -> Unit, cooldownTimestamp: Long?) {
    val label = stringResource(Res.string.request_neighbor_info)
    CooldownIconButton(onClick = onClick, label = label, cooldownTimestamp = cooldownTimestamp) {
        RefreshIcon(contentDescription = label)
    }
}

@Composable
internal fun RequestTracerouteButton(
    onClick: () -> Unit,
    cooldownTimestamp: Long?,
    secondaryChannels: List<SecondaryChannel> = emptyList(),
    onSelectChannel: (Int) -> Unit = {},
) {
    val label = stringResource(Res.string.request_traceroute)
    if (secondaryChannels.isEmpty()) {
        CooldownIconButton(onClick = onClick, label = label, cooldownTimestamp = cooldownTimestamp) {
            RefreshIcon(contentDescription = label)
        }
        return
    }
    var expanded by remember { mutableStateOf(false) }
    val longClickLabel = stringResource(Res.string.request_on_channel)
    val tooltipText = stringResource(Res.string.request_channel_tooltip_hint, label)
    Box {
        CooldownIconButton(
            onClick = onClick,
            label = label,
            cooldownTimestamp = cooldownTimestamp,
            onLongClick = { expanded = true },
            onLongClickLabel = longClickLabel,
        ) {
            LabelTooltipIcon(
                imageVector = MeshtasticIcons.Refresh,
                text = label,
                tooltipText = tooltipText,
                hoverOnly = true,
            )
        }
        RequestChannelDropdownMenu(
            expanded = expanded,
            secondaryChannels = secondaryChannels,
            onSelectChannel = onSelectChannel,
            onDismiss = { expanded = false },
        )
    }
}

@Composable
private fun RefreshIcon(contentDescription: String?) {
    Icon(imageVector = MeshtasticIcons.Refresh, contentDescription = contentDescription)
}
