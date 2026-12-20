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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.xr.runtime.Session
import org.meshtastic.core.common.util.Geodesy
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.CinemaQuat
import org.meshtastic.feature.map.terrain.cinema.DownloadedRegions
import org.meshtastic.feature.map.terrain.cinema.LookoutCardPlacement
import org.meshtastic.feature.map.terrain.cinema.LookoutMarkerGrouping
import org.meshtastic.feature.map.terrain.cinema.LookoutMarkerGrouping.ViewPoint
import org.meshtastic.feature.map.terrain.cinema.LookoutSampler
import org.meshtastic.feature.map.terrain.cinema.LookoutView
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.tan

/**
 * The nodes in [ground]'s view, nearest first: each at its true bearing from the room's front and its angle above level
 * from the seated eye, Earth's curve taken off. Nodes past the ground's edge are left out.
 */
internal suspend fun lookoutSightings(
    ground: LookoutGround,
    nodes: List<SpatialNodeSnapshot>,
    sampler: LookoutSampler,
): List<LookoutSighting> {
    val site = ground.site.coordinate
    val perLatitude = Geodesy.METERS_PER_DEGREE_LATITUDE
    val perLongitude = perLatitude * cos(site.latitude * DEG)
    val outer = ground.distances.last()
    val heading = lookoutHeading(ground.site)
    return nodes
        .mapNotNull { node ->
            val north = (node.coordinate.latitude - site.latitude) * perLatitude
            val east = DownloadedRegions.wrappedDegrees(node.coordinate.longitude - site.longitude) * perLongitude
            val distance = hypot(north, east)
            if (distance > outer || distance < LookoutView.INNER_RADIUS) return@mapNotNull null
            val bearing = atan2(east, north) * DEGREES
            val groundAt =
                sampler.elevation(node.coordinate, LookoutView.zoom(distance))?.toDouble() ?: ground.lowest.toDouble()
            val toward = LookoutView.direction(bearing, distance, groundAt - ground.eye, heading)
            val azimuth = atan2(toward.x.toDouble(), -toward.z.toDouble()) * DEGREES
            val elevation = atan2(toward.y.toDouble(), hypot(toward.x.toDouble(), toward.z.toDouble())) * DEGREES
            LookoutSighting(node, ViewPoint(azimuth, elevation), distance)
        }
        .sortedBy { it.distance }
}

/** A marker over each group of nodes in view: their short names on a panel in the node's direction. */
@Composable
internal fun LookoutMarkers(
    session: Session,
    ground: LookoutGround,
    nodes: List<SpatialNodeSnapshot>,
    terrain: RoomTerrain,
) {
    val sightings by
        produceState(emptyList<LookoutSighting>(), ground, nodes) {
            value =
                terrainResult { lookoutSightings(ground, nodes, LookoutSampler(terrain.source())) }
                    .getOrDefault(emptyList())
        }
    val markers = LookoutMarkerGrouping.markers(sightings.map { it.point })
    val width = (2 * MARKER_DISTANCE * tan(LookoutMarkerGrouping.MARKER_WIDTH_DEGREES / 2 / DEGREES)).toFloat()
    markers.forEach { marker ->
        val first = sightings[marker.members.first()]
        val toward = LookoutCardPlacement.direction(first.point.azimuth, marker.center)
        val position =
            Vec3(
                toward.x * MARKER_DISTANCE,
                CinemaAnchors.SEATED_EYE_HEIGHT + toward.y * MARKER_DISTANCE,
                toward.z * MARKER_DISTANCE,
            )
        // Turned about +y to face the seat, as the model stand is.
        val facing = CinemaQuat.aroundY(atan2(-position.x, -position.z))
        key(first.node.id) {
            RoomPanel(session, "marker ${first.node.id}", roomPose(position, facing), width, width / 2) {
                LookoutMarkerLabel(marker.members.map { sightings[it].node.shortName })
            }
        }
    }
}

@Composable
private fun LookoutMarkerLabel(names: List<String>) {
    Surface(Modifier.fillMaxSize(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                names.joinToString(" "),
                style = MaterialTheme.typography.displaySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// Past the rooms' 1.5 m clear zone and in front of the walls: a panel behind room geometry is hidden.
private const val MARKER_DISTANCE = 1.8f
private const val DEGREES = 180 / PI

private const val DEG = PI / 180

/** A node seen from the lookout: its place in the view and its distance. */
internal data class LookoutSighting(val node: SpatialNodeSnapshot, val point: ViewPoint, val distance: Double)
