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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.formatByteSize
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.retry
import org.meshtastic.core.resources.xr_cinema_cancel
import org.meshtastic.core.resources.xr_cinema_delete
import org.meshtastic.core.resources.xr_cinema_download
import org.meshtastic.core.resources.xr_cinema_empty
import org.meshtastic.core.resources.xr_cinema_failed_check
import org.meshtastic.core.resources.xr_cinema_failed_http
import org.meshtastic.core.resources.xr_cinema_failed_transfer
import org.meshtastic.core.resources.xr_cinema_loading
import org.meshtastic.core.resources.xr_cinema_needs_app
import org.meshtastic.core.resources.xr_cinema_no_space
import org.meshtastic.core.resources.xr_cinema_retry
import org.meshtastic.core.resources.xr_cinema_rooms
import org.meshtastic.core.resources.xr_cinema_update
import org.meshtastic.core.resources.xr_cinema_update_available
import org.meshtastic.core.resources.xr_cinema_update_in_use
import org.meshtastic.core.resources.xr_table_download_progress
import org.meshtastic.core.ui.component.MeshtasticAlertDialog
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.Delete
import org.meshtastic.core.ui.icon.Download
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Refresh
import org.meshtastic.core.ui.icon.SystemUpdate
import org.meshtastic.core.ui.util.LocalDialogHost
import org.meshtastic.feature.cinema.catalog.CinemaCatalog
import org.meshtastic.feature.cinema.catalog.CinemaDownload
import org.meshtastic.feature.cinema.catalog.CinemaDownloadFailure
import org.meshtastic.feature.cinema.catalog.CinemaRoomPlan
import org.meshtastic.feature.xr.di.rememberXrAccessors

/** The cinema rooms to show, download, update or delete. Reads the manifest each time it opens. */
@Composable
internal fun CinemaRoomPicker(state: FullSpaceState, onDismiss: () -> Unit) {
    val accessors = rememberXrAccessors()
    val catalog = accessors.cinemaCatalog
    val listed by catalog.rooms.collectAsStateWithLifecycle()
    var loading by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(catalog, attempt) {
        loading = true
        catalog.refresh()
        loading = false
    }
    val rows = remember(state.rooms, listed) { cinemaPickerRows(state.rooms, listed) }
    val actions =
        remember(catalog, state, onDismiss) {
            CinemaRoomActions(
                catalog = catalog,
                onOpen = { id ->
                    state.roomIndex = state.rooms.indexOfFirst { it.name == id }
                    onDismiss()
                },
                onDelete = { id ->
                    // Outlives the picker, so closing it does not leave a room half deleted.
                    accessors.applicationScope.launch {
                        catalog.delete(id)
                        state.installed.reload()
                    }
                },
            )
        }
    CompositionLocalProvider(LocalDialogHost provides SpatialDialogHost) {
        MeshtasticAlertDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = XrTargetSize)) {
                    Text(stringResource(Res.string.close))
                }
            },
            title = { Text(stringResource(Res.string.xr_cinema_rooms)) },
            text = {
                if (rows.isEmpty()) {
                    NoRooms(loading, onRetry = { attempt++ })
                } else {
                    CinemaRoomList(rows, state.room?.name, actions)
                }
            },
        )
    }
}

/** What the picker's rows do, by room id. */
private class CinemaRoomActions(
    val catalog: CinemaCatalog,
    val onOpen: (String) -> Unit,
    val onDelete: (String) -> Unit,
)

@Composable
private fun NoRooms(loading: Boolean, onRetry: () -> Unit) {
    Column {
        Text(stringResource(if (loading) Res.string.xr_cinema_loading else Res.string.xr_cinema_empty))
        if (!loading) {
            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = XrTargetSize)) {
                Text(stringResource(Res.string.retry))
            }
        }
    }
}

@Composable
private fun CinemaRoomList(rows: List<CinemaPickerRow>, shownId: String?, actions: CinemaRoomActions) {
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = LIST_MAX_HEIGHT).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(rows, key = { it.id }) { row -> CinemaRoomRow(row, shownId, actions) }
    }
}

@Composable
private fun CinemaRoomRow(row: CinemaPickerRow, shownId: String?, actions: CinemaRoomActions) {
    val selected = row.id == shownId
    val key = row.listed?.plan?.room?.nameKey ?: row.id
    val name = cinemaRoomTitle(key)?.let { stringResource(it) } ?: key
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val text = Modifier.weight(1f).heightIn(min = XrTargetSize)
            Column(
                modifier =
                if (row.canOpen) {
                    text.selectable(selected, role = Role.RadioButton) { actions.onOpen(row.id) }
                } else {
                    text.semantics(mergeDescendants = true) {}
                }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                RoomStatus(row)
                (row.listed?.download as? CinemaDownload.Running)?.let { running ->
                    LinearProgressIndicator(
                        progress = { running.fraction },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
            }
            RoomDownloadButton(row, name, actions.catalog)
            if (row.canDelete(shownId)) {
                RoomButton(MeshtasticIcons.Delete, Res.string.xr_cinema_delete, name) { actions.onDelete(row.id) }
            }
        }
    }
}

/** A row's second line: the download's progress or failure, or else what there is to download. */
@Composable
private fun RoomStatus(row: CinemaPickerRow) {
    val download = row.listed?.download
    val text =
        when (download) {
            is CinemaDownload.Running ->
                stringResource(Res.string.xr_table_download_progress, (download.fraction * PERCENT).toInt())

            is CinemaDownload.Failed -> stringResource(download.reason.message())

            null -> offerText(row)
        } ?: return
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color =
        if (download is CinemaDownload.Failed) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}

@Composable
private fun offerText(row: CinemaPickerRow): String? {
    val offer = row.offer
    val size = offer?.let { formatByteSize(it.bytes) }.orEmpty()
    return when {
        offer == null ->
            stringResource(Res.string.xr_cinema_needs_app).takeIf {
                row.installed == null && row.listed?.plan is CinemaRoomPlan.Unsupported
            }

        !offer.fits -> stringResource(Res.string.xr_cinema_no_space, size)

        offer.inUse -> stringResource(Res.string.xr_cinema_update_in_use, size)

        offer.isUpdate -> stringResource(Res.string.xr_cinema_update_available, size)

        else -> size
    }
}

/** Cancels a running download, or starts, retries or updates when there is one to start. */
@Composable
private fun RoomDownloadButton(row: CinemaPickerRow, name: String, catalog: CinemaCatalog) {
    val download = row.listed?.download
    val offer = row.offer?.takeIf { it.canStart }
    when {
        download is CinemaDownload.Running ->
            RoomButton(MeshtasticIcons.Close, Res.string.xr_cinema_cancel, name) { catalog.cancel(row.id) }

        offer == null -> Unit

        download is CinemaDownload.Failed ->
            RoomButton(MeshtasticIcons.Refresh, Res.string.xr_cinema_retry, name) { catalog.start(row.id) }

        offer.isUpdate ->
            RoomButton(MeshtasticIcons.SystemUpdate, Res.string.xr_cinema_update, name) { catalog.start(row.id) }

        else -> RoomButton(MeshtasticIcons.Download, Res.string.xr_cinema_download, name) { catalog.start(row.id) }
    }
}

@Composable
private fun RoomButton(icon: ImageVector, label: StringResource, name: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(XrTargetSize)) {
        Icon(icon, contentDescription = stringResource(label, name))
    }
}

private fun CinemaDownloadFailure.message(): StringResource = when (this) {
    CinemaDownloadFailure.HTTP -> Res.string.xr_cinema_failed_http

    CinemaDownloadFailure.SIZE,
    CinemaDownloadFailure.HASH,
    -> Res.string.xr_cinema_failed_check

    CinemaDownloadFailure.TRANSFER -> Res.string.xr_cinema_failed_transfer
}

/** How much is done, 0 to 1; 0 before the first bytes. */
private val CinemaDownload.Running.fraction: Float
    get() = if (total > 0) done.toFloat() / total else 0f

private const val PERCENT = 100
private val LIST_MAX_HEIGHT = 420.dp
