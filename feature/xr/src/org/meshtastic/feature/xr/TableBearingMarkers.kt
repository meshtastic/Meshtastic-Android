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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.MeshEntity
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_marker_room
import org.meshtastic.core.resources.xr_marker_table
import org.meshtastic.feature.map.terrain.spatial.BearingMarker
import org.meshtastic.feature.map.terrain.spatial.BearingMarkerGate
import org.meshtastic.feature.map.terrain.spatial.SpatialBearingMarkers
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.sqrt

/**
 * Nodes past the table's edge at their real bearing from the connected radio: a ring around the table, or, as an
 * experiment, out in the room. The map's north is -z on the wheel, so once the table is turned to match the room the
 * room markers point at the real nodes.
 */
internal object TableBearingMarkers : TableOverlay {
    @Composable override fun parts(): TableOverlayParts = parts(null)

    @Composable
    override fun parts(input: TableInput?): TableOverlayParts {
        var onTable by rememberSaveable { mutableStateOf(false) }
        var inRoom by rememberSaveable { mutableStateOf(false) }
        val nodes = input?.nodes.orEmpty()
        val markers =
            remember(nodes, onTable, inRoom) {
                if (!onTable && !inRoom) {
                    emptyList()
                } else {
                    val inputs = bearingInputs(nodes)
                    SpatialBearingMarkers.markers(inputs.own, inputs.nodes, northYaw = 0f)
                }
            }
        return TableOverlayParts(
            chip = {
                if (input != null) {
                    ToggleChip(stringResource(Res.string.xr_marker_table), onTable) {
                        onTable = !onTable
                        if (onTable) inRoom = false
                    }
                    ToggleChip(stringResource(Res.string.xr_marker_room), inRoom) {
                        inRoom = !inRoom
                        if (inRoom) onTable = false
                    }
                }
            },
            entities = { stage, _ -> if (stage != null) BearingEntities(stage, markers, inRoom) },
        )
    }
}

@Composable
private fun BearingEntities(stage: TableStage, markers: List<BearingMarker>, inRoom: Boolean) {
    val session = LocalSession.current ?: return
    val shown by rememberUpdatedState(markers to inRoom)
    LaunchedEffect(session, stage) {
        val mesh = createMesh(session, MeshAccumulator().apply { sphere(0f, 0f, 0f, DOT_RADIUS, DOT_COLOR) }.build())
        val dots =
            List(BearingMarkerGate().maxMarkers) {
                MeshEntity.create(session, mesh, listOf(stage.material), 0, Pose.Identity, stage.wheel).also {
                    it.setEnabled(false)
                    stage.hang(it)
                }
            }
        try {
            snapshotFlow { shown }
                .collect { (placed, room) ->
                    if (!stage.isGone) place(dots, placed, room)
                }
        } finally {
            dots.forEach(stage::letGo)
            destroy(emptyList(), listOf(mesh))
        }
    }
}

private fun place(dots: List<Entity>, markers: List<BearingMarker>, inRoom: Boolean) {
    dots.forEachIndexed { index, dot ->
        val marker = markers.getOrNull(index)
        if (marker == null) {
            dot.setEnabled(false)
        } else {
            val at = if (inRoom) roomPosition(marker) else ringPosition(marker)
            dot.setPose(Pose(Vector3(at.x, at.y, at.z)))
            dot.setScale(if (inRoom) ROOM_DOT_SCALE else 1f)
            dot.setEnabled(true)
        }
    }
}

/** On a flat ring just past the table's rim, whatever the node's elevation. */
internal fun ringPosition(marker: BearingMarker): Vec3 {
    val d = marker.direction
    val flat = sqrt(d.x * d.x + d.z * d.z).takeIf { it > 0f } ?: return Vec3(0f, RING_HEIGHT, -RING_RADIUS)
    return Vec3(d.x / flat * RING_RADIUS, RING_HEIGHT, d.z / flat * RING_RADIUS)
}

private fun roomPosition(marker: BearingMarker): Vec3 = marker.position(Vec3(0f, RING_HEIGHT, 0f), ROOM_RADIUS)

private const val RING_RADIUS = TABLE_DISK_RADIUS + 0.04f
private const val RING_HEIGHT = 0.02f
private const val ROOM_RADIUS = 2.5f
private const val ROOM_DOT_SCALE = 4f
private const val DOT_RADIUS = 0.008f
private val DOT_COLOR = Rgb(r = 1f, g = 0.8f, b = 0.3f)
