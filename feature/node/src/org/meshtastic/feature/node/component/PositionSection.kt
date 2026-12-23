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
package org.meshtastic.feature.node.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.util.toDistanceString
import org.meshtastic.core.navigation.MapRoute
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.mesh_hud_find_node
import org.meshtastic.core.resources.open_compass
import org.meshtastic.core.resources.site_planner_estimate
import org.meshtastic.core.resources.xr_show_in_3d
import org.meshtastic.core.ui.icon.CellTower
import org.meshtastic.core.ui.icon.CenterFocusStrong
import org.meshtastic.core.ui.icon.Compass
import org.meshtastic.core.ui.icon.Distance
import org.meshtastic.core.ui.icon.Map
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.util.LocalInlineMapProvider
import org.meshtastic.core.ui.util.LocalShowNodeIn3d
import org.meshtastic.core.ui.util.LocalSitePlannerAvailable
import org.meshtastic.core.ui.util.rememberMeshHudSupported
import org.meshtastic.feature.node.model.NodeDetailAction

private const val MAP_HEIGHT_DP = 200

/**
 * Inline position content shown beneath the Position row in the Telemetry section. Displays the inline map with
 * distance badge, linked coordinates, and compass button.
 */
@Composable
internal fun PositionInlineContent(
    node: Node,
    ourNode: Node?,
    displayUnits: MeasurementSystem,
    onAction: (NodeDetailAction) -> Unit,
) {
    val distance = ourNode?.distance(node)?.takeIf { it > 0 }?.toDistanceString(displayUnits)

    PositionMap(node, distance)
    LinkedCoordinatesItem(node = node, displayUnits = displayUnits)
    Spacer(Modifier.height(8.dp))
    FilledTonalButton(
        onClick = { onAction(NodeDetailAction.OpenCompass(node, displayUnits)) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(MeshtasticIcons.Compass, null, Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(Res.string.open_compass),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (rememberMeshHudSupported() && node.validPosition != null) {
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(
            onClick = { onAction(NodeDetailAction.Navigate(MapRoute.MeshHud(focusNodeNum = node.num))) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(MeshtasticIcons.CenterFocusStrong, null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(Res.string.mesh_hud_find_node),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    // Estimate RF coverage for this node in the Site Planner (Google flavor, position-gated).
    if (LocalSitePlannerAvailable.current && node.validPosition != null) {
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(
            onClick = { onAction(NodeDetailAction.Navigate(MapRoute.Map(sitePlannerNodeNum = node.num))) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(MeshtasticIcons.CellTower, null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(Res.string.site_planner_estimate),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val showIn3d = LocalShowNodeIn3d.current
    if (showIn3d != null && node.validPosition != null) {
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(onClick = { showIn3d(node.num) }, modifier = Modifier.fillMaxWidth()) {
            Icon(MeshtasticIcons.Map, null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(Res.string.xr_show_in_3d),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PositionMap(node: Node, distance: String?) {
    Box(modifier = Modifier.padding(vertical = 4.dp)) {
        // Surface clips the inline map, which has no shape of its own.
        Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().height(MAP_HEIGHT_DP.dp)) {
            LocalInlineMapProvider.current(node, Modifier.fillMaxSize())
        }
        if (distance != null && distance.isNotEmpty()) {
            Surface(
                modifier = Modifier.padding(12.dp).align(Alignment.TopEnd),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(MeshtasticIcons.Distance, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(distance, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
