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

import org.meshtastic.feature.xr.di.rememberXrAccessors
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.xr.runtime.Session
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_room_show_rooftop
import org.meshtastic.core.resources.xr_room_show_tower
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.CityFootprint
import org.meshtastic.feature.map.terrain.cinema.Rooftop
import org.meshtastic.feature.map.terrain.cinema.RooftopCity
import org.meshtastic.feature.map.terrain.cinema.RooftopSite
import org.meshtastic.feature.map.terrain.cinema.RooftopSites
import org.meshtastic.feature.map.terrain.cinema.SkyDeck
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.DEG
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.xr.di.rememberXrDispatchers
import org.meshtastic.feature.xr.scene.scenePose

/**
 * The city rooftop ([skyDeck] false) or the sky deck: the city round the tallest building in the downloaded basemap,
 * extruded from its footprints on the ground the 3D map reads. Nothing shows without a basemap with buildings.
 */
@Composable
internal fun RooftopRoom(session: Session, skyDeck: Boolean, terrain: RoomTerrain) {
    val xr = rememberXrAccessors()
    val rooms = xr.rooftopRooms
    val source by xr.rooftopFeed.source.collectAsStateWithLifecycle()
    val compute = rememberXrDispatchers().default
    val city by
        produceState<Pair<RooftopSite, ByteArray>?>(null, source, skyDeck, terrain) {
            value = null
            rooms.site.value = null
            val rooftops = source ?: return@produceState
            value =
                try {
                    buildCity(rooftops, skyDeck, terrain, compute)
                } catch (e: CancellationException) {
                    throw e
                } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                    Logger.w(e) { "Cinema city failed to build" }
                    null
                }
            rooms.site.value = value?.first
        }
    val (site, glb) = city ?: return
    // The room's front faces a sky deck's way out; turned about +y, a bearing f east of north lands on -z.
    val turn = Quat.aroundY(((site.facing ?: 0.0) * DEG).toFloat())
    RoomModel(session, glb, "city", scenePose(Vec3(0f, CinemaAnchors.SEATED_EYE_HEIGHT, 0f), turn))
}

/** Show Rooftop on the rooftop, Show Tower on the sky deck: opens the 3D map on the building. */
@Composable
internal fun RooftopShowButton() {
    val xr = rememberXrAccessors()
    val site by xr.rooftopRooms.site.collectAsStateWithLifecycle()
    val shown = site ?: return
    FilledTonalButton(onClick = { xr.rooftopFeed.show(shown) }, modifier = Modifier.heightIn(min = XrTargetSize)) {
        Text(stringResource(if (shown.isSkyDeck) Res.string.xr_room_show_tower else Res.string.xr_room_show_rooftop))
    }
}

private suspend fun buildCity(
    rooftops: RooftopSource,
    skyDeck: Boolean,
    terrain: RoomTerrain,
    compute: CoroutineDispatcher,
): Pair<RooftopSite, ByteArray>? {
    val search = rooftops.rooftops(null) ?: return null
    val roof = search.tallest.firstOrNull()
    val deck = roof?.takeIf { skyDeck }?.let { RooftopSites.deck(it, search.neighbors) }
    return if (roof == null || (skyDeck && deck == null)) null else cityRound(rooftops, roof, deck, terrain, compute)
}

private suspend fun cityRound(
    rooftops: RooftopSource,
    roof: Rooftop,
    deck: SkyDeck?,
    terrain: RoomTerrain,
    compute: CoroutineDispatcher,
): Pair<RooftopSite, ByteArray>? {
    val coordinate = deck?.coordinate ?: roof.coordinate
    val ground = terrain.elevations(listOf(coordinate)).single() ?: 0.0
    val site = RooftopSite(coordinate, ground, roof.heightMeters, deck?.facing)
    val footprints = rooftops.city(site)
    val grounds = terrain.elevations(footprints.map { it.middle() })
    return withContext(compute) {
        val buildings = RooftopCity.select(site, footprints, grounds)
        RooftopCityMesh.meshData(buildings, site.eyeElevationMeters)?.let {
            site to roomGlb(it, RoomMaterial(unlit = true))
        }
    }
}

private fun CityFootprint.middle(): LatLon =
    LatLon(outline.sumOf { it.latitude } / outline.size, outline.sumOf { it.longitude } / outline.size)

/** The site the city rooftop or sky deck stands on now, for Show Rooftop and Show Tower. */
@SingleIn(AppScope::class)
@Inject
class RooftopRooms {
    val site = MutableStateFlow<RooftopSite?>(null)
}
