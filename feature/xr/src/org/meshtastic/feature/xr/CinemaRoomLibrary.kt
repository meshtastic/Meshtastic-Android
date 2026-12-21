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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.feature.cinema.catalog.CINEMA_MANIFEST_URL
import org.meshtastic.feature.cinema.catalog.CinemaCatalog
import org.meshtastic.feature.cinema.catalog.CinemaRoomDisk
import org.meshtastic.feature.xr.di.rememberXrAccessors
import java.io.File

/** The published rooms, downloaded into [dir], where [CinemaRoomFiles] lists them. */
internal fun cinemaCatalog(http: HttpClient, dir: File, scope: CoroutineScope): CinemaCatalog = CinemaCatalog(
    http = http,
    disk = CinemaRoomDisk(FileSystem.SYSTEM, dir.toOkioPath()),
    manifestUrl = CINEMA_MANIFEST_URL,
    // The parent, since a directory that does not exist yet reports no space.
    freeBytes = { dir.parentFile?.usableSpace ?: 0 },
    scope = scope,
)

/** The rooms in [dir] as last listed; none when it is null. */
@Stable
internal class InstalledRooms(private val dir: File?) {
    var rooms by mutableStateOf(list())
        private set

    /** Lists the directory again. */
    suspend fun reload() {
        rooms = withContext(ioDispatcher) { list() }
    }

    private fun list(): List<CinemaRoom> = dir?.let(::cinemaRooms).orEmpty()
}

/**
 * Lists [installed] again when a download, update or delete changes what is on disk or [fullSpace] changes, and tells
 * the catalog which room is [shown], so that one is never replaced or deleted.
 */
@Composable
internal fun TrackCinemaRooms(installed: InstalledRooms, shown: CinemaRoom?, fullSpace: Boolean) {
    val catalog = rememberXrAccessors().cinemaCatalog
    LaunchedEffect(installed, fullSpace) {
        catalog.rooms.map { rooms -> rooms.map { it.plan } }.distinctUntilChanged().collect { installed.reload() }
    }
    LaunchedEffect(catalog, shown?.name) {
        withContext(ioDispatcher) { catalog.setInUse(setOfNotNull(shown?.name)) }
    }
}
