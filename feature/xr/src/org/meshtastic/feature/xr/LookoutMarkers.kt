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
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.LookoutCardPlacement
import org.meshtastic.feature.map.terrain.cinema.LookoutMarkerGrouping
import org.meshtastic.feature.map.terrain.cinema.LookoutMarkerGrouping.ViewPoint
import org.meshtastic.feature.map.terrain.cinema.LookoutSampler
import org.meshtastic.feature.map.terrain.cinema.LookoutView
import org.meshtastic.feature.map.terrain.spatial.LocalFrame
import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.DEGREES
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.xr.scene.scenePose
import kotlin.math.atan2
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
    val frame = LocalFrame(site)
    val outer = ground.distances.last()
    val heading = lookoutHeading(ground.site)
    return nodes
        .mapNotNull { node ->
            val north = frame.north(node.coordinate.latitude)
            val east = frame.east(node.coordinate.longitude)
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

/** A marker over each group of nodes in view, in the nearest node's direction: its short name and the group's size. */
@Composable
internal fun LookoutMarkers(
    frame: RoomFrame,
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
        val facing = Quat.aroundY(atan2(-position.x, -position.z))
        key(first.node.id) {
            RoomPanel(
                frame,
                "marker ${first.node.id}",
                scenePose(position, facing),
                width,
                width / 2,
                dpPerMeter = MARKER_WIDTH_DP / width,
            ) {
                LookoutMarkerLabel(first.node.markerName(), marker.members.size)
            }
        }
    }
}

/** The node's short name, or for a node without one firmware's default: the end of its id. */
private fun SpatialNodeSnapshot.markerName(): String = shortName.ifBlank {
    NodeAddress.numToDefaultId(id.toInt()).takeLast(DEFAULT_NAME_LENGTH)
}

@Composable
private fun LookoutMarkerLabel(name: String, count: Int) {
    Surface(Modifier.fillMaxSize(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Box(contentAlignment = Alignment.Center) {
            Text(name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (count > 1) {
                Text(
                    "$count",
                    Modifier.align(Alignment.TopEnd).padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

// Outside the windows, as apple's markers are, so the panels on the walls stand in front of them.
private const val MARKER_DISTANCE = 6f

// Apple's marker is 112 points across whatever its distance.
private const val MARKER_WIDTH_DP = 112f
private const val DEFAULT_NAME_LENGTH = 4

/** A node seen from the lookout: its place in the view and its distance. */
internal data class LookoutSighting(val node: SpatialNodeSnapshot, val point: ViewPoint, val distance: Double)
