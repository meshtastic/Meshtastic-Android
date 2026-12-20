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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.meshtastic.appshell.PanelNavDisplay
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.navigation.DEEP_LINK_BASE_URI
import org.meshtastic.core.navigation.PanelHost
import org.meshtastic.core.ui.viewmodel.UIViewModel
import org.meshtastic.feature.map.tiles.MapTileCatalogue
import org.meshtastic.feature.map.tiles.attributionPlainText
import org.meshtastic.feature.xr.SpatialShell
import org.meshtastic.feature.xr.SpatialShellInputs
import org.meshtastic.feature.xr.TableCardSource
import org.meshtastic.feature.xr.TerrainImagery

/** The 2D map's raster basemaps, satellite first: it reads best on a relief model. */
private val terrainImagery: List<TerrainImagery> =
    (listOf(MapTileCatalogue.EsriImagery) + MapTileCatalogue.basemaps)
        .distinctBy { it.id }
        .map {
            TerrainImagery(
                id = it.id,
                label = it.label,
                tileUrl = it.spec.tiles.first(),
                maxZoom = it.spec.maxZoom,
                attribution = it.spec.attributionHtml.orEmpty().attributionPlainText(),
            )
        }

@Composable
fun AppSpatialShell(
    viewModel: SpatialShellViewModel = metroViewModel(),
    uiViewModel: UIViewModel = metroViewModel(),
    content: @Composable () -> Unit,
) {
    val snapshots by viewModel.snapshots.collectAsState()
    val waypoints by viewModel.waypoints.collectAsState()
    val route by viewModel.route.collectAsState()
    val contourUnits by viewModel.contourUnits.collectAsState()
    val frequencyMHz by viewModel.frequencyMHz.collectAsState()
    val unreadMessages by viewModel.unreadMessages.collectAsState(initial = null)
    val meshLinks by viewModel.meshLinks.collectAsState()
    val showcaseLinks by viewModel.showcaseHost.links.collectAsState(initial = emptyList())
    val showcase =
        remember(snapshots, showcaseLinks) {
            viewModel.showcaseHost.source(snapshots, showcaseLinks) { uiViewModel.handleDeepLink(nodeLink(it)) }
        }
    val inputs =
        SpatialShellInputs(
            nodes = snapshots,
            waypoints = waypoints,
            imagery = terrainImagery,
            buildings = viewModel.buildings,
            route = route,
            contourUnits = contourUnits,
            buildDispatcher = viewModel.buildDispatcher,
            ioDispatcher = viewModel.ioDispatcher,
            terrainRegions = viewModel.terrainRegions,
            frequencyMHz = frequencyMHz,
            unreadMessages = unreadMessages,
            meshLinks = meshLinks,
            cards = tableCards(viewModel, uiViewModel),
            panelContent = { panel ->
                PanelNavDisplay(panel.backStack, onBack = { PanelHost.docked.close(panel.target) })
            },
            showcase = showcase,
        )
    SpatialShell(inputs, content = content)
}

/** The table's node cards and trace route picker; opening a node goes to its detail screen in the panel. */
@Composable
private fun tableCards(viewModel: SpatialShellViewModel, uiViewModel: UIViewModel): TableCardSource {
    val cards by viewModel.nodeCards.collectAsState()
    val units by viewModel.units.collectAsState()
    val routes by viewModel.routes.collectAsState()
    val selectedRouteId by viewModel.selectedRouteId.collectAsState()
    val route by viewModel.route.collectAsState()
    return remember(cards, units, routes, selectedRouteId, route) {
        TableCardSource(
            cardFor = cards::get,
            units = units,
            routes = routes,
            selectedRouteId = selectedRouteId,
            routeShown = route != null,
            onPickRoute = viewModel::pickRoute,
            onOpenNode = { uiViewModel.handleDeepLink(nodeLink(it)) },
        )
    }
}

private fun nodeLink(num: Long) = CommonUri.parse("$DEEP_LINK_BASE_URI/nodes/$num")
