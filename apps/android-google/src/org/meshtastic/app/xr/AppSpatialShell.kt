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
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import org.meshtastic.feature.xr.isInFullSpace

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

/**
 * Whether the app draws dark given the theme [setting]'s answer: always in Full Space on Android XR, where a light
 * panel glares against a room or passthrough. Home Space follows the setting.
 */
@Composable @ReadOnlyComposable
fun xrDarkTheme(setting: Boolean): Boolean = setting || isInFullSpace()

@Composable
fun AppSpatialShell(
    viewModel: SpatialShellViewModel = metroViewModel(),
    uiViewModel: UIViewModel = metroViewModel(),
    content: @Composable () -> Unit,
) {
    val snapshots by viewModel.snapshots.collectAsStateWithLifecycle()
    val waypoints by viewModel.waypoints.collectAsStateWithLifecycle()
    val route by viewModel.route.collectAsStateWithLifecycle()
    val contourUnits by viewModel.contourUnits.collectAsStateWithLifecycle()
    val frequencyMHz by viewModel.frequencyMHz.collectAsStateWithLifecycle()
    val unreadMessages by viewModel.unreadMessages.collectAsStateWithLifecycle(initialValue = null)
    val meshLinks by viewModel.meshLinks.collectAsStateWithLifecycle()
    val showcaseLinks by viewModel.showcaseHost.links.collectAsStateWithLifecycle(initialValue = emptyList())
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
    val cards by viewModel.nodeCards.collectAsStateWithLifecycle()
    val units by viewModel.units.collectAsStateWithLifecycle()
    val routes by viewModel.routes.collectAsStateWithLifecycle()
    val selectedRouteId by viewModel.selectedRouteId.collectAsStateWithLifecycle()
    val route by viewModel.route.collectAsStateWithLifecycle()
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
