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
package org.meshtastic.app.xr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import org.meshtastic.app.map.getMapViewProvider
import org.meshtastic.app.node.component.InlineMap
import org.meshtastic.app.node.metrics.getTracerouteMapOverlayInsets
import org.meshtastic.core.ui.util.LocalDiscoveryMapProvider
import org.meshtastic.core.ui.util.LocalInlineMapProvider
import org.meshtastic.core.ui.util.LocalMapMainScreenProvider
import org.meshtastic.core.ui.util.LocalMapViewProvider
import org.meshtastic.core.ui.util.LocalNodeTrackMapProvider
import org.meshtastic.core.ui.util.LocalTracerouteMapOverlayInsetsProvider
import org.meshtastic.core.ui.util.LocalTracerouteMapProvider
import org.meshtastic.core.ui.util.rememberMeshHudSupported
import org.meshtastic.feature.map.MapScreen

/** The Play flavor's map screens for [content] in an XR Home Space window, as MainActivity provides them. */
@Composable
internal fun MapCompositionLocals(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalMapViewProvider provides getMapViewProvider(),
        LocalInlineMapProvider provides { node, modifier -> InlineMap(node, modifier) },
        LocalNodeTrackMapProvider provides
            { destNum, positions, modifier, selectedPositionTime, onPositionSelected, showAttribution ->
                org.meshtastic.app.map.node.NodeTrackMap(
                    destNum,
                    positions,
                    modifier,
                    selectedPositionTime,
                    onPositionSelected,
                    showAttribution,
                )
            },
        LocalTracerouteMapOverlayInsetsProvider provides getTracerouteMapOverlayInsets(),
        LocalTracerouteMapProvider provides
            { overlay, nodePositions, onMappableCountChanged, modifier ->
                org.meshtastic.app.map.traceroute.TracerouteMap(
                    tracerouteOverlay = overlay,
                    tracerouteNodePositions = nodePositions,
                    onMappableCountChange = onMappableCountChanged,
                    modifier = modifier,
                )
            },
        LocalDiscoveryMapProvider provides
            { userLat, userLon, nodes, modifier ->
                org.meshtastic.app.map.discovery.DiscoveryMap(userLat, userLon, nodes, modifier)
            },
        LocalMapMainScreenProvider provides
            { onClickNodeChip, navigateToNodeDetails, waypointId, sitePlannerNodeNum, onOpenMeshHud, onOpenAlert ->
                MapScreen(
                    onClickNodeChip = onClickNodeChip,
                    navigateToNodeDetails = navigateToNodeDetails,
                    waypointId = waypointId,
                    sitePlannerNodeNum = sitePlannerNodeNum,
                    onOpenMeshHud = onOpenMeshHud.takeIf { rememberMeshHudSupported() },
                    onOpenAlert = onOpenAlert,
                )
            },
        content = content,
    )
}
