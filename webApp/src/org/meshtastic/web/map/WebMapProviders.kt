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
package org.meshtastic.web.map

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.ProvidedValue
import androidx.compose.ui.unit.dp
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.meshtastic.core.ui.util.LocalDiscoveryMapProvider
import org.meshtastic.core.ui.util.LocalInlineMapProvider
import org.meshtastic.core.ui.util.LocalMapMainScreenProvider
import org.meshtastic.core.ui.util.LocalMapViewProvider
import org.meshtastic.core.ui.util.LocalNodeTrackMapProvider
import org.meshtastic.core.ui.util.LocalSitePlannerAvailable
import org.meshtastic.core.ui.util.LocalTracerouteMapOverlayInsetsProvider
import org.meshtastic.core.ui.util.LocalTracerouteMapProvider
import org.meshtastic.core.ui.util.TracerouteMapOverlayInsets
import org.meshtastic.feature.map.MapScreen
import org.meshtastic.feature.map.SharedMapViewModel
import org.meshtastic.feature.map.maplibre.MapLibreDiscoveryMap
import org.meshtastic.feature.map.maplibre.MapLibreInlineMap
import org.meshtastic.feature.map.maplibre.MapLibreMapViewProvider
import org.meshtastic.feature.map.maplibre.MapLibreNodeTrackMap
import org.meshtastic.feature.map.maplibre.MapLibreTracerouteMapSlot
import org.meshtastic.feature.map.maplibre.component.ImportedLayersSlot
import org.meshtastic.feature.map.maplibre.layers.rememberImportedRenderableLayers

/** The MapLibre map surfaces web renders through MapLibre GL JS, mirroring the desktop host. */
fun webMapProviders(): Array<ProvidedValue<*>> = arrayOf(
    LocalSitePlannerAvailable provides true,
    LocalMapViewProvider provides
        MapLibreMapViewProvider(
            customLayers = { rememberImportedRenderableLayers() },
            sitePlanner = { session -> WebSitePlannerSlot(session) },
            layersSheetExtra = { ImportedLayersSlot() },
        ),
    LocalMapMainScreenProvider provides
        { onClickNodeChip, navigateToNodeDetails, waypointId, sitePlannerNodeNum, _ ->
            MapScreen(
                viewModel = metroViewModel<SharedMapViewModel>(),
                onClickNodeChip = onClickNodeChip,
                navigateToNodeDetails = navigateToNodeDetails,
                waypointId = waypointId,
                sitePlannerNodeNum = sitePlannerNodeNum,
            )
        },
    LocalInlineMapProvider provides { node, modifier -> MapLibreInlineMap(node, modifier) },
    LocalNodeTrackMapProvider provides
        { destNum, positions, modifier, selectedPositionTime, onPositionSelect, showAttribution ->
            MapLibreNodeTrackMap(
                destNum = destNum,
                positions = positions,
                modifier = modifier,
                selectedPositionTime = selectedPositionTime,
                onPositionSelect = onPositionSelect,
                showAttribution = showAttribution,
            )
        },
    LocalDiscoveryMapProvider provides
        { userLatitude, userLongitude, nodes, modifier ->
            MapLibreDiscoveryMap(userLatitude, userLongitude, nodes, modifier)
        },
    LocalTracerouteMapProvider provides
        { overlay, nodePositions, onMappableCountChanged, modifier ->
            MapLibreTracerouteMapSlot(overlay, nodePositions, onMappableCountChanged, modifier)
        },
    // Clear of the MapLibre logo and attribution row along the bottom edge.
    LocalTracerouteMapOverlayInsetsProvider provides
        TracerouteMapOverlayInsets(overlayPadding = PaddingValues(bottom = 48.dp)),
)
