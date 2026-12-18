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
package org.meshtastic.feature.map.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.manage_map_layers
import org.meshtastic.feature.map.layers.MapLayersViewModel
import org.meshtastic.feature.map.layers.rememberMapLayerPicker
import org.meshtastic.feature.map.tiles.RasterOverlaySource

/**
 * The layers sheet every map opens: the raster overlays, the map's own [offline] downloads, the imported GeoJSON/KML
 * layers, then [trailing].
 *
 * One scroll container for the whole sheet: the offline lists grow with every saved region, and the imported layers
 * below them must stay reachable.
 */
@Composable
fun MapLayersSheetContent(
    availableOverlays: List<RasterOverlaySource>,
    enabledOverlayIds: Set<String>,
    onToggleOverlay: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MapLayersViewModel = metroViewModel(),
    offline: @Composable ColumnScope.() -> Unit = {},
    trailing: @Composable ColumnScope.() -> Unit = {},
) {
    val layers by viewModel.mapLayers.collectAsStateWithLifecycle()
    val opacity by viewModel.layerOpacity.collectAsStateWithLifecycle()
    val picker = rememberMapLayerPicker(onPick = viewModel::addMapLayer)

    Column(modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Text(
            text = stringResource(Res.string.manage_map_layers),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        RasterOverlayToggles(
            available = availableOverlays,
            enabledIds = enabledOverlayIds,
            onToggle = onToggleOverlay,
            opacity = opacity,
            onOpacityChange = viewModel::setOpacity,
        )
        offline()
        HorizontalDivider()
        CustomMapLayersSheet(
            mapLayers = layers,
            onToggleVisibility = viewModel::toggleLayerVisibility,
            onRemoveLayer = viewModel::removeMapLayer,
            onAddLayerClicked = picker::pick,
            onRefreshLayer = viewModel::refreshMapLayer,
            onAddNetworkLayer = viewModel::addNetworkMapLayer,
            opacity = opacity,
            onOpacityChange = viewModel::setOpacity,
        )
        trailing()
    }
}
