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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.a11y_node_offline
import org.meshtastic.core.resources.a11y_node_online
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.hops_away
import org.meshtastic.core.resources.position
import org.meshtastic.core.resources.traceroute_direct
import org.meshtastic.core.resources.via_mqtt
import org.meshtastic.core.resources.xr_node_approximate
import org.meshtastic.core.resources.xr_node_center
import org.meshtastic.core.resources.xr_node_connected_radio
import org.meshtastic.core.resources.xr_node_details
import org.meshtastic.core.ui.component.ElevationInfo
import org.meshtastic.core.ui.component.HopsInfo
import org.meshtastic.core.ui.component.IconInfo
import org.meshtastic.core.ui.component.LastHeardInfo
import org.meshtastic.core.ui.component.Snr
import org.meshtastic.core.ui.component.label
import org.meshtastic.core.ui.icon.CenterFocusStrong
import org.meshtastic.core.ui.icon.CheckCircle
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.DeviceSleep
import org.meshtastic.core.ui.icon.HopCount
import org.meshtastic.core.ui.icon.LocationOn
import org.meshtastic.core.ui.icon.MeshtasticIcons

/**
 * The card of the node picked on the table: who it is, what the connected radio knows of it, and buttons to put it in
 * the middle of the table and to open its detail in the app panel.
 */
@Composable
fun TerrainNodeCard(
    card: SpatialNodeCard,
    units: MeasurementSystem,
    onCenter: () -> Unit,
    onOpenNode: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier, shape = MaterialTheme.shapes.extraLarge, tonalElevation = 3.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NodeBadge(card)
                Column(Modifier.weight(1f)) {
                    Text(
                        card.longName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(
                            if (card.isConnectedRadio) Res.string.xr_node_connected_radio else card.role.label,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // XrTargetSize: Android XR's pointer target, above Material's 48dp.
                FilledTonalIconButton(onClick = onClose, modifier = Modifier.size(XrTargetSize)) {
                    Icon(MeshtasticIcons.Close, contentDescription = stringResource(Res.string.close))
                }
            }
            NodeReadings(card, units)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onCenter, modifier = Modifier.heightIn(min = XrTargetSize)) {
                    Icon(MeshtasticIcons.CenterFocusStrong, contentDescription = null)
                    Text(stringResource(Res.string.xr_node_center), Modifier.padding(start = 8.dp))
                }
                FilledTonalButton(onClick = onOpenNode, modifier = Modifier.heightIn(min = XrTargetSize)) {
                    Text(stringResource(Res.string.xr_node_details))
                }
            }
        }
    }
}

@Composable
private fun NodeBadge(card: SpatialNodeCard) {
    Box(Modifier.size(XrTargetSize).background(Color(card.colors.second), CircleShape), Alignment.Center) {
        Text(
            card.shortName,
            color = Color(card.colors.first),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

@Composable
private fun NodeReadings(card: SpatialNodeCard, units: MeasurementSystem) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LastHeardInfo(lastHeard = card.lastHeard)
        // A shape as well as a color, so it reads without telling the two colors apart.
        Icon(
            if (card.isOnline) MeshtasticIcons.CheckCircle else MeshtasticIcons.DeviceSleep,
            contentDescription =
            stringResource(if (card.isOnline) Res.string.a11y_node_online else Res.string.a11y_node_offline),
            tint = if (card.isOnline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        )
    }
    when (val hops = card.hops) {
        null -> Unit

        is SpatialNodeHops.Relayed -> HopsInfo(hops.hops)

        SpatialNodeHops.Direct,
        SpatialNodeHops.Mqtt,
        ->
            IconInfo(
                icon = MeshtasticIcons.HopCount,
                contentDescription = stringResource(Res.string.hops_away),
                label = stringResource(Res.string.hops_away),
                text =
                stringResource(
                    if (hops == SpatialNodeHops.Mqtt) Res.string.via_mqtt else Res.string.traceroute_direct,
                ),
            )
    }
    Snr(card.snr)
    card.altitudeMeters?.let { ElevationInfo(altitude = it, system = units) }
    IconInfo(
        icon = MeshtasticIcons.LocationOn,
        contentDescription = stringResource(Res.string.position),
        label = stringResource(Res.string.position),
        text =
        if (card.isPrecise) card.coordinates else stringResource(Res.string.xr_node_approximate, card.coordinates),
    )
}
