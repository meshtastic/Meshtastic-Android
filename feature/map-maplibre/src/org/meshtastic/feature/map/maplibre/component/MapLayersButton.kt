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
package org.meshtastic.feature.map.maplibre.component

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import org.jetbrains.compose.resources.stringResource
import org.maplibre.spatialk.geojson.BoundingBox
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.manage_map_layers
import org.meshtastic.core.ui.icon.Layers
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.map.component.MapButton
import org.meshtastic.feature.map.component.MapLayersSheetContent
import org.meshtastic.feature.map.maplibre.style.MapOverlay
import org.meshtastic.feature.map.maplibre.style.MapOverlays
import org.meshtastic.feature.map.tiles.MapTileCatalogue

/**
 * The layers control: a button that opens the shared [MapLayersSheetContent], with MapLibre's offline downloads and
 * whatever the host adds after the imported layers in [extra].
 *
 * Offline downloads are shown only where [offlineMapsSupported]. MapLibre's offline API compiles on every target, and
 * on desktop it will happily create a pack and report it — but the pack never downloads a tile, so the section would
 * offer a control that quietly does nothing. Better to not offer it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapLayersButton(
    overlays: List<MapOverlay>,
    onOverlaysChange: (List<MapOverlay>) -> Unit,
    offlineTarget: OfflineMapTarget,
    offlineMapsSupported: Boolean,
    extra: @Composable () -> Unit,
) {
    // Saveable: the sheet hosts the file picker, whose result must find it again after the activity is recreated.
    var sheetVisible by rememberSaveable { mutableStateOf(false) }

    MapButton(
        icon = MeshtasticIcons.Layers,
        contentDescription = stringResource(Res.string.manage_map_layers),
        onClick = { sheetVisible = true },
    )

    if (sheetVisible) {
        ModalBottomSheet(
            onDismissRequest = { sheetVisible = false },
            sheetState =
            rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
        ) {
            MapLayersSheet(
                overlays = overlays,
                onOverlaysChange = onOverlaysChange,
                offlineTarget = offlineTarget,
                offlineMapsSupported = offlineMapsSupported,
                onDismiss = { sheetVisible = false },
                extra = extra,
            )
        }
    }
}

@Composable
private fun MapLayersSheet(
    overlays: List<MapOverlay>,
    onOverlaysChange: (List<MapOverlay>) -> Unit,
    offlineTarget: OfflineMapTarget,
    offlineMapsSupported: Boolean,
    onDismiss: () -> Unit,
    extra: @Composable () -> Unit,
) {
    val showRegion = { bounds: BoundingBox ->
        onDismiss()
        offlineTarget.showRegion(bounds)
    }
    MapLayersSheetContent(
        availableOverlays = MapTileCatalogue.overlays,
        enabledOverlayIds = overlays.mapTo(mutableSetOf()) { it.id },
        onToggleOverlay = { id -> MapOverlays.byId(id)?.let { onOverlaysChange(overlays.toggling(it)) } },
        offline = {
            if (offlineMapsSupported) {
                HorizontalDivider()
                OfflineMapsSection(target = offlineTarget, onShowRegion = showRegion)
            }
            // Not offlineMapsSupported-gated — see OfflineTerrainSection's own doc comment for why terrain downloads
            // work on both Android and Desktop even though the base map's own offline packs don't.
            if (offlineTerrainAvailable) {
                HorizontalDivider()
                OfflineTerrainSection(target = offlineTarget, onShowRegion = showRegion)
            }
        },
        trailing = { extra() },
    )
}

private fun List<MapOverlay>.toggling(overlay: MapOverlay): List<MapOverlay> =
    if (any { it.id == overlay.id }) filterNot { it.id == overlay.id } else this + overlay
