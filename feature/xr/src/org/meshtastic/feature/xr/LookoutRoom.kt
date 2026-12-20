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

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_room_next_site
import org.meshtastic.core.resources.xr_room_site_of
import org.meshtastic.core.resources.xr_room_terrain_unavailable
import org.meshtastic.core.ui.icon.ChevronRight
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.DownloadedRegions
import org.meshtastic.feature.map.terrain.cinema.LookoutSampler
import org.meshtastic.feature.map.terrain.cinema.LookoutSite
import org.meshtastic.feature.map.terrain.cinema.LookoutSiteCache
import org.meshtastic.feature.map.terrain.cinema.LookoutSiteKind
import org.meshtastic.feature.map.terrain.spatial.ElevationTileSource
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import java.io.File
import java.io.IOException
import org.meshtastic.feature.xr.di.rememberXrDispatchers

/**
 * The fire lookout (on a summit) or the lighthouse (on a headland): the real ground out the windows, held until it is
 * built, and markers over the mesh's nodes in view. Nothing shows without downloaded terrain.
 */
@Composable
internal fun LookoutRoom(
    session: Session,
    kind: LookoutSiteKind,
    terrain: RoomTerrain,
    nodes: List<SpatialNodeSnapshot>,
) {
    val context = LocalContext.current
    val compute = rememberXrDispatchers().default
    var unavailable by remember(kind, terrain) { mutableStateOf(false) }
    LaunchedEffect(kind, terrain) {
        LookoutRooms.sites.value = emptyList()
        LookoutRooms.index.value = 0
        val file = CinemaRoomFiles.lookoutSites(context.cacheDir, kind.name.lowercase())
        LookoutRooms.sites.value =
            terrainResult { findSites(kind, terrain, file, compute) }
                .getOrElse {
                    unavailable = true
                    emptyList()
                }
    }
    if (unavailable) {
        LookoutUnavailable(session)
    } else {
        LookoutStage(session, terrain, nodes)
    }
}

@Composable
private fun LookoutStage(session: Session, terrain: RoomTerrain, nodes: List<SpatialNodeSnapshot>) {
    val sites by LookoutRooms.sites.collectAsStateWithLifecycle()
    val index by LookoutRooms.index.collectAsStateWithLifecycle()
    val site = sites.getOrNull(index) ?: return
    var failed by remember(terrain) { mutableStateOf<LookoutSite?>(null) }
    if (failed == site) {
        LookoutUnavailable(session)
    } else {
        LookoutSiteGround(session, site, terrain, nodes) { failed = site }
    }
}

@Composable
private fun LookoutSiteGround(
    session: Session,
    site: LookoutSite,
    terrain: RoomTerrain,
    nodes: List<SpatialNodeSnapshot>,
    onFail: () -> Unit,
) {
    val fail by rememberUpdatedState(onFail)
    val compute = rememberXrDispatchers().default
    val ground by
        produceState<LookoutGround?>(null, site, terrain) {
            value = null
            value =
                terrainResult {
                    val bounds = DownloadedRegions.holding(site.coordinate, terrain.regionBounds()) ?: terrain.bounds()
                    bounds?.let {
                        withContext(compute) { lookoutGround(site, it, LookoutSampler(terrain.source())) }
                    }
                }
                    .getOrElse {
                        fail()
                        null
                    }
        }
    val shown = ground ?: return
    val glb by
        produceState<ByteArray?>(null, shown) {
            value = withContext(compute) { roomGlb(lookoutGroundMesh(shown), RoomMaterial(unlit = true)) }
        }
    val eye = Pose(Vector3(0f, CinemaAnchors.SEATED_EYE_HEIGHT, 0f))
    RoomModel(session, glb, "lookout ground", eye)
    LookoutMarkers(session, shown, nodes, terrain)
}

/** Steps the lookout room to its next site, with which one it is on. */
@Composable
internal fun LookoutSiteChooser() {
    val sites by LookoutRooms.sites.collectAsStateWithLifecycle()
    val index by LookoutRooms.index.collectAsStateWithLifecycle()
    if (sites.size < 2) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.xr_room_site_of, index + 1, sites.size))
        FilledTonalIconButton(
            onClick = { LookoutRooms.index.value = (index + 1) % sites.size },
            modifier = Modifier.size(XrTargetSize),
        ) {
            Icon(MeshtasticIcons.ChevronRight, contentDescription = stringResource(Res.string.xr_room_next_site))
        }
    }
}

/** A line in front of the seat saying the terrain could not be read, in place of an empty room. */
@Composable
private fun LookoutUnavailable(session: Session) {
    val pose = Pose(Vector3(0f, CinemaAnchors.SEATED_EYE_HEIGHT, -UNAVAILABLE_DISTANCE))
    RoomPanel(session, "lookout unavailable", pose, UNAVAILABLE_WIDTH, UNAVAILABLE_HEIGHT) {
        Surface(shape = MaterialTheme.shapes.large) {
            Text(
                stringResource(Res.string.xr_room_terrain_unavailable),
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

/** [block]'s result, a failure when reading the terrain failed; cancellation still propagates. */
internal suspend fun <T> terrainResult(block: suspend () -> T): Result<T> = safeCatching {
    block()
}
    .onFailure { Logger.w(it) { "Lookout terrain unavailable" } }

private const val UNAVAILABLE_DISTANCE = 1.5f
private const val UNAVAILABLE_WIDTH = 0.8f
private const val UNAVAILABLE_HEIGHT = 0.2f

private suspend fun findSites(
    kind: LookoutSiteKind,
    terrain: RoomTerrain,
    file: File,
    compute: CoroutineDispatcher,
): List<LookoutSite> {
    val (regions, source) = terrain.snapshot()
    if (regions.isEmpty()) return emptyList()
    val key = LookoutSiteCache.key(regions)
    val kept = withContext(ioDispatcher) { readOrNull(file) }?.let { LookoutSiteCache.decode(it, key) }
    return kept
        ?: search(kind, regions, source, compute).also { found ->
            if (found.isNotEmpty()) {
                withContext(ioDispatcher) {
                    try {
                        file.writeText(LookoutSiteCache.encode(key, found))
                    } catch (e: IOException) {
                        Logger.w(e) { "Lookout site cache not written" }
                    }
                }
            }
        }
}

private suspend fun search(
    kind: LookoutSiteKind,
    regions: List<GeoBounds>,
    source: ElevationTileSource,
    compute: CoroutineDispatcher,
): List<LookoutSite> = withContext(compute) {
    when (kind) {
        LookoutSiteKind.SUMMIT -> DownloadedRegions.summits(regions, source)
        LookoutSiteKind.COAST -> DownloadedRegions.headlands(regions, source)
    }
}

/** The lookout rooms' sites and which one the room stands on; the orbiter's chooser steps through them. */
internal object LookoutRooms {
    val sites = MutableStateFlow<List<LookoutSite>>(emptyList())
    val index = MutableStateFlow(0)
}
