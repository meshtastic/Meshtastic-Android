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
package org.meshtastic.feature.xr.showcase

import org.meshtastic.feature.node.showcase.ShowcaseAnchor
import org.meshtastic.feature.node.showcase.ShowcaseAnchors
import org.meshtastic.feature.node.showcase.ShowcaseRoomGeometry
import org.meshtastic.feature.node.showcase.ShowcaseVec3
import org.meshtastic.feature.xr.MeshAccumulator
import org.meshtastic.feature.xr.Rgb
import org.meshtastic.feature.xr.TerrainMeshData

/** Where giant Chirpy stands, on the clear right side of the room. */
internal val CHIRPY_SPOT = ShowcaseVec3(1.2f, 0f, -1.6f)
internal const val CHIRPY_HEIGHT = 1.15f

/**
 * The fallback room, built only for what no real surface took: the floor and back wall when no desk was found, each
 * missing table as a stepped block from the floor to its top, the rack's frame when no wall was found, and Chirpy's
 * pedestal with the room.
 */
internal fun showcaseRoomMesh(anchors: ShowcaseAnchors): TerrainMeshData? {
    val missingTables = ShowcaseRoomGeometry.TABLES.filter { it in anchors.missing }
    val missingRack = ShowcaseAnchor.WALL_RACK in anchors.missing
    if (missingTables.isEmpty() && !missingRack) return null
    val acc = MeshAccumulator()
    val halfWidth = ShowcaseRoomGeometry.WIDTH / 2
    if (missingTables.size == ShowcaseRoomGeometry.TABLES.size) {
        val back = ShowcaseRoomGeometry.BACK_WALL_Z
        val front = FLOOR_FRONT_Z
        acc.box(0f, -SLAB / 2, (back + front) / 2, halfWidth, SLAB / 2, (front - back) / 2, FLOOR)
        acc.box(
            0f,
            ShowcaseRoomGeometry.HEIGHT / 2,
            back - SLAB / 2,
            halfWidth,
            ShowcaseRoomGeometry.HEIGHT / 2,
            SLAB / 2,
            WALL,
        )
        acc.box(
            CHIRPY_SPOT.x,
            CHIRPY_PEDESTAL_HEIGHT / 2,
            CHIRPY_SPOT.z,
            PEDESTAL_HALF_WIDTH,
            CHIRPY_PEDESTAL_HEIGHT / 2,
            PEDESTAL_HALF_DEPTH,
            FRAME,
        )
    }
    missingTables.forEach { anchor ->
        val top = anchors.poses.getValue(anchor).position
        val halfLength = ShowcaseRoomGeometry.TABLE_LENGTH / 2 + TABLE_OVERHANG
        acc.box(top.x, top.y / 2, top.z, halfLength, top.y / 2, ShowcaseRoomGeometry.TABLE_DEPTH / 2, WOOD)
    }
    if (missingRack) {
        val rack = anchors.poses.getValue(ShowcaseAnchor.WALL_RACK).position
        acc.box(
            rack.x,
            rack.y,
            rack.z - FRAME_DEPTH / 2 - FRAME_GAP,
            ShowcaseRoomGeometry.RACK_WIDTH / 2 + FRAME_BORDER,
            ShowcaseRoomGeometry.RACK_HEIGHT / 2 + FRAME_BORDER,
            FRAME_DEPTH / 2,
            FRAME,
        )
    }
    return acc.build()
}

private const val SLAB = 0.04f
private const val FLOOR_FRONT_Z = 1f
private const val TABLE_OVERHANG = 0.05f
private const val FRAME_DEPTH = 0.03f
private const val FRAME_GAP = 0.002f
private const val FRAME_BORDER = 0.04f
internal const val CHIRPY_PEDESTAL_HEIGHT = 0.8f
private const val PEDESTAL_HALF_WIDTH = 0.375f
private const val PEDESTAL_HALF_DEPTH = 0.2f
private val FLOOR = Rgb(0.80f, 0.78f, 0.74f)
private val WALL = Rgb(0.404f, 0.918f, 0.580f)
private val WOOD = Rgb(0.84f, 0.70f, 0.52f)
private val FRAME = Rgb(0.17f, 0.18f, 0.24f)
