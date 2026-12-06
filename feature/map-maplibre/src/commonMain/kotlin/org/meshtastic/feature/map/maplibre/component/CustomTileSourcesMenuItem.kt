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

import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.manage_custom_tile_sources
import org.meshtastic.feature.map.component.CustomTileProviderManager
import org.meshtastic.feature.map.tiles.BasemapViewModel

/**
 * The basemap menu's entry for editing custom raster tile sources.
 *
 * Common code, so the desktop map offers it too: the editor and the store behind it are both in `feature/map` now,
 * which is what previously kept this in the Android flavour.
 *
 * @param onAddLocalMbTiles Opens a file picker for an MBTiles archive; null on a platform that has none, which hides
 *   the option rather than offering something that cannot work.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomTileSourcesMenuItem(
    modifier: Modifier = Modifier,
    viewModel: BasemapViewModel = metroViewModel(),
    onAddLocalMbTiles: (() -> Unit)? = null,
) {
    val providers by viewModel.customTileProviders.collectAsStateWithLifecycle()

    var sheetVisible by remember { mutableStateOf(false) }

    DropdownMenuItem(
        text = { Text(text = stringResource(Res.string.manage_custom_tile_sources)) },
        onClick = { sheetVisible = true },
        modifier = modifier,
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
            CustomTileProviderManager(
                providers = providers,
                onAdd = viewModel::addCustomTileProvider,
                onUpdate = viewModel::updateCustomTileProvider,
                onDelete = viewModel::deleteCustomTileProvider,
                onAddLocalMbTiles = onAddLocalMbTiles,
            )
        }
    }
}
