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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.MeshEntity
import kotlinx.coroutines.withContext
import org.meshtastic.feature.map.terrain.spatial.SpatialStation
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.NANOS_PER_SECOND
import org.meshtastic.feature.xr.di.rememberXrDispatchers

/** Where the station is drawn on the wheel: its middle at [x], [y], [z], turned [yaw] radians, at [scale]. */
internal data class StationPlace(val x: Float, val y: Float, val z: Float, val yaw: Float, val scale: Float)

/**
 * Where the station floats at [angle] on its orbit over [ground], with the table at [zoom]: over the highest ground or
 * roof, as far out as a share of the table's radius, and bigger as the table zooms in.
 */
internal fun stationPlace(angle: Double, zoom: Double, ground: Ground): StationPlace {
    val scale = SpatialStation.growth(zoom)
    val height = SpatialStation.height(ground.terrainTop, ground.roofTop, scale)
    val orbit = SpatialStation.orbitPosition(angle, SpatialStation.orbitRadius(TABLE_DISK_RADIUS, scale))
    return StationPlace(orbit.x * scale, height, orbit.z * scale, angle.toFloat(), scale)
}

/** The highest point of [mesh], null when it is empty. */
internal fun highestPoint(mesh: TerrainMeshData): Float? =
    (0 until mesh.vertexCount).maxOfOrNull { mesh.positions[it * XYZ + 1] }

/**
 * The space station turning slowly over the table while the space station is the room, as apple's map has it. Reduce
 * Motion holds it where it is.
 */
internal object TableStation : TableOverlay {
    @Composable override fun parts(): TableOverlayParts = parts(null)

    @Composable
    override fun parts(input: TableInput?): TableOverlayParts = TableOverlayParts(
        chip = {},
        entities = { stage, ground -> if (input?.station == true) StationEntity(stage, ground, input.zoom) },
    )
}

@Composable
private fun StationEntity(stage: TableStage?, ground: Ground?, zoom: TableZoomControl) {
    val session = LocalSession.current ?: return
    val compute = rememberXrDispatchers().default
    // Read each frame: a zoom rebuilds the ground, and the station carries on round its orbit over the new one.
    val land by rememberUpdatedState(ground)
    val control by rememberUpdatedState(zoom)
    val still by rememberUpdatedState(rememberReduceMotion())
    val orbit = remember { StationOrbit() }
    LaunchedEffect(session, stage) {
        val table = stage ?: return@LaunchedEffect
        val data = withContext(compute) { stationMeshData() }
        if (table.isGone) return@LaunchedEffect
        // Nothing suspends between the mesh and the try: a cancel in between would leave it with nothing to close it.
        val mesh = createMesh(session, data)
        val entity = MeshEntity.create(session, mesh, listOf(table.material), 0, Pose.Identity, table.wheel)
        entity.setEnabled(false)
        table.hang(entity)
        try {
            var shown: StationPlace? = null
            while (!table.isGone) {
                withFrameNanos { now ->
                    val place = land?.let { stationPlace(orbit.at(now, still), control.zoom, it) }
                    if (!table.isGone && place != shown) {
                        shown = place
                        entity.setEnabled(place != null)
                        if (place != null) {
                            entity.setPose(Pose(Vector3(place.x, place.y, place.z), yawRotation(place.yaw)))
                            entity.setScale(place.scale)
                        }
                    }
                }
            }
        } finally {
            table.letGo(entity)
            destroy(emptyList(), listOf(mesh))
        }
    }
}

/** The station's angle round its orbit, kept while the entity is remade so it never jumps back to the start. */
private class StationOrbit {
    private var angle = 0.0
    private var last = 0L

    /** The angle at frame time [nanos], on from the last frame unless [still]. */
    fun at(nanos: Long, still: Boolean): Double {
        val seconds = if (last == 0L) 0.0 else (nanos - last) / NANOS_PER_SECOND
        last = nanos
        angle = SpatialStation.advance(angle, seconds, still)
        return angle
    }
}

private const val XYZ = 3
