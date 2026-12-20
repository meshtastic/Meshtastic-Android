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
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import co.touchlab.kermit.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_room_next_site
import org.meshtastic.core.resources.xr_room_site_of
import org.meshtastic.core.ui.icon.ChevronRight
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.LookoutSampler
import org.meshtastic.feature.map.terrain.cinema.LookoutSearch
import org.meshtastic.feature.map.terrain.cinema.LookoutSite
import org.meshtastic.feature.map.terrain.cinema.LookoutSiteCache
import org.meshtastic.feature.map.terrain.cinema.LookoutSiteKind
import org.meshtastic.feature.map.terrain.spatial.ElevationTileSource
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import java.io.File
import java.io.IOException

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
    LaunchedEffect(kind, terrain) {
        LookoutRooms.sites.value = emptyList()
        LookoutRooms.index.value = 0
        LookoutRooms.sites.value =
            findSites(kind, terrain, File(context.cacheDir, "cinema_${kind.name.lowercase()}.txt"))
    }
    val sites by LookoutRooms.sites.collectAsState()
    val index by LookoutRooms.index.collectAsState()
    val site = sites.getOrNull(index) ?: return
    val ground by
        produceState<LookoutGround?>(null, site, terrain) {
            value = null
            val bounds = terrain.bounds() ?: return@produceState
            value = withContext(Dispatchers.Default) { lookoutGround(site, bounds, LookoutSampler(terrain.source())) }
        }
    val shown = ground ?: return
    val glb by
        produceState<ByteArray?>(null, shown) {
            value = withContext(Dispatchers.Default) { roomGlb(lookoutGroundMesh(shown), RoomMaterial(unlit = true)) }
        }
    val eye = Pose(Vector3(0f, CinemaAnchors.SEATED_EYE_HEIGHT, 0f))
    RoomModel(session, glb, "lookout ground", eye)
    LookoutMarkers(session, shown, nodes, terrain)
}

/** Steps the lookout room to its next site, with which one it is on. */
@Composable
internal fun LookoutSiteChooser() {
    val sites by LookoutRooms.sites.collectAsState()
    val index by LookoutRooms.index.collectAsState()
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

private suspend fun findSites(kind: LookoutSiteKind, terrain: RoomTerrain, file: File): List<LookoutSite> {
    val bounds = terrain.bounds() ?: return emptyList()
    val key = LookoutSiteCache.key(terrain.regionBounds())
    val kept = withContext(Dispatchers.IO) { readOrNull(file) }?.let { LookoutSiteCache.decode(it, key) }
    return kept
        ?: search(kind, bounds, terrain.source()).also { found ->
            if (found.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    try {
                        file.writeText(LookoutSiteCache.encode(key, found))
                    } catch (e: IOException) {
                        Logger.w(e) { "Lookout site cache not written" }
                    }
                }
            }
        }
}

private suspend fun search(kind: LookoutSiteKind, bounds: GeoBounds, source: ElevationTileSource): List<LookoutSite> =
    withContext(Dispatchers.Default) {
        when (kind) {
            LookoutSiteKind.SUMMIT -> LookoutSearch.summits(bounds, source)
            LookoutSiteKind.COAST -> LookoutSearch.headlands(bounds, source)
        }
    }

/** The lookout rooms' sites and which one the room stands on; the orbiter's chooser steps through them. */
internal object LookoutRooms {
    val sites = MutableStateFlow<List<LookoutSite>>(emptyList())
    val index = MutableStateFlow(0)
}
