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

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.hasFix
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.clear
import org.meshtastic.core.resources.clear_position_track_message
import org.meshtastic.core.resources.clear_position_track_title
import org.meshtastic.core.resources.delete
import org.meshtastic.core.resources.export_gpx
import org.meshtastic.core.resources.mesh_hud_open
import org.meshtastic.core.resources.position_log
import org.meshtastic.core.resources.request_position
import org.meshtastic.core.ui.component.MeshtasticResourceDialog
import org.meshtastic.core.ui.icon.CenterFocusStrong
import org.meshtastic.core.ui.icon.Delete
import org.meshtastic.core.ui.icon.FileDownload
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Refresh
import org.meshtastic.core.ui.util.LocalNodeTrackMapProvider
import org.meshtastic.core.ui.util.rememberSaveFileLauncher

@Composable
fun PositionLogScreen(
    viewModel: MetricsViewModel,
    onNavigateUp: () -> Unit,
    /** Null hides the mesh view button, for platforms with no camera. */
    onOpenMeshHud: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val positions = state.positionLogs

    val exportPositionLauncher = rememberSaveFileLauncher { uri -> viewModel.savePositionCSV(uri, positions) }
    val nodeName = state.node?.effectiveLongName.orEmpty()
    val gpxTrackName = gpxTrackName(state.node)
    val exportGpxLauncher = rememberSaveFileLauncher { uri -> viewModel.savePositionGpx(uri, positions, gpxTrackName) }
    val hasTrackPoint = remember(positions) { positions.any { it.hasFix() } }

    val trackMap = LocalNodeTrackMapProvider.current
    val destNum = state.node?.num ?: 0

    BaseMetricScreen(
        onNavigateUp = onNavigateUp,
        telemetryType = null,
        titleRes = Res.string.position_log,
        nodeName = nodeName,
        data = positions,
        timeProvider = { it.time.toDouble() },
        onExportCsv = { exportPositionLauncher("position.csv", "text/csv") },
        extraActions = {
            if (hasTrackPoint && onOpenMeshHud != null) {
                IconButton(onClick = onOpenMeshHud) {
                    Icon(
                        imageVector = MeshtasticIcons.CenterFocusStrong,
                        contentDescription = stringResource(Res.string.mesh_hud_open),
                    )
                }
            }
            if (hasTrackPoint) {
                IconButton(onClick = { exportGpxLauncher("track.gpx", "application/gpx+xml") }) {
                    Icon(
                        imageVector = MeshtasticIcons.FileDownload,
                        contentDescription = stringResource(Res.string.export_gpx),
                    )
                }
            }
            if (positions.isNotEmpty()) {
                ClearPositionTrackButton(onConfirm = { viewModel.clearPosition() })
            }
            if (!state.isLocal) {
                IconButton(onClick = { viewModel.requestPosition() }) {
                    Icon(
                        imageVector = MeshtasticIcons.Refresh,
                        contentDescription = stringResource(Res.string.request_position),
                    )
                }
            }
        },
        chartPart = { modifier, selectedX, _, onPointSelected ->
            val selectedTime = selectedX?.toInt()
            // Positional: trackMap is a function type, so it takes no named arguments. Collapsed credit, this being a
            // strip inside a screen whose own map is a tab away.
            trackMap(destNum, positions, modifier, selectedTime, { time -> onPointSelected(time.toDouble()) }, false)
        },
        listPart = { modifier, selectedX, lazyListState, onCardClick ->
            LazyColumn(modifier = modifier.fillMaxSize(), state = lazyListState) {
                itemsIndexed(
                    positions,
                    key = { index, position -> "${position.time}_$index" },
                    contentType = { _, _ -> "position_log" },
                ) { _, position ->
                    PositionCard(
                        position = position,
                        displayUnits = state.displayUnits,
                        isSelected = position.time.toDouble() == selectedX,
                        onClick = { onCardClick(position.time.toDouble()) },
                    )
                }
            }
        },
    )
}

/** Trash-can action that asks for confirmation before invoking [onConfirm] to delete the position track. */
@Composable
private fun ClearPositionTrackButton(onConfirm: () -> Unit) {
    var showDialog by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { showDialog = true }) {
        Icon(imageVector = MeshtasticIcons.Delete, contentDescription = stringResource(Res.string.clear))
    }
    if (showDialog) {
        MeshtasticResourceDialog(
            titleRes = Res.string.clear_position_track_title,
            messageRes = Res.string.clear_position_track_message,
            confirmTextRes = Res.string.delete,
            onConfirm = {
                showDialog = false
                onConfirm()
            },
            onDismiss = { showDialog = false },
        )
    }
}
