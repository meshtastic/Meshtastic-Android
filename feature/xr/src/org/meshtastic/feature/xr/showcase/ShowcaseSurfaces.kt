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

import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.node.showcase.ShowcaseAnchor
import org.meshtastic.feature.node.showcase.ShowcasePose
import org.meshtastic.feature.node.showcase.ShowcaseRoomGeometry
import org.meshtastic.feature.node.showcase.ShowcaseRotation
import org.meshtastic.feature.node.showcase.ShowcaseVec3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** What kind of real surface the headset found. */
enum class ShowcaseSurfaceKind {
    TABLE,
    WALL,
}

/**
 * A real surface in the showcase room's space (floor under the viewer, viewer facing -Z). [width] runs along the
 * surface's local X; [depth] along its local Z on a table and up the wall on a wall. [yaw] turns +Z to the surface's
 * local +Z on a table and to the wall's normal, into the room, on a wall.
 */
data class ShowcaseSurface(
    val kind: ShowcaseSurfaceKind,
    val center: ShowcaseVec3,
    val width: Float,
    val depth: Float,
    val yaw: Float,
)

/** The anchors real surfaces took, and how long each maker's row may be on them. */
data class ShowcaseSurfacePlan(
    val found: Map<ShowcaseAnchor, ShowcasePose>,
    val rowLength: Float = ShowcaseRoomGeometry.TABLE_LENGTH,
)

/**
 * Puts the five maker rows on the biggest real desk in reach, front row nearest the viewer, and the rack on the wall
 * that faces the viewer most squarely. An anchor no surface fits is left out, for the fallback room to supply.
 */
object ShowcaseSurfaces {
    const val DESK_REACH = 3f
    const val WALL_REACH = 5f
    const val MIN_DESK_WIDTH = 0.4f
    const val MIN_DESK_DEPTH = 0.3f
    const val MIN_WALL_WIDTH = ShowcaseRoomGeometry.RACK_WIDTH
    const val EDGE_MARGIN = 0.05f
    const val WALL_STANDOFF = 0.01f
    private const val RACK_TOP_HEIGHT = 2.2f
    private const val SIDES = 4
    private const val HALF = 0.5f
    private const val QUARTER_TURN = (PI / 2).toFloat()

    /** The plan for [surfaces]; empty when none fits. */
    fun plan(surfaces: List<ShowcaseSurface>): ShowcaseSurfacePlan {
        val desk =
            surfaces
                .filter { it.kind == ShowcaseSurfaceKind.TABLE }
                .mapNotNull(::facingSeat)
                .filter {
                    it.width >= MIN_DESK_WIDTH && it.depth >= MIN_DESK_DEPTH && reach(it.center) <= DESK_REACH
                }
                .maxByOrNull { it.width * it.depth }
        val wall = surfaces.filter { it.kind == ShowcaseSurfaceKind.WALL && fitsRack(it) }.maxByOrNull { facing(it) }
        val found = buildMap {
            desk?.let { putAll(rows(it)) }
            wall?.let { put(ShowcaseAnchor.WALL_RACK, rack(it)) }
        }
        val length = desk?.let { min(ShowcaseRoomGeometry.TABLE_LENGTH, it.width - 2 * EDGE_MARGIN) }
        return ShowcaseSurfacePlan(found, length ?: ShowcaseRoomGeometry.TABLE_LENGTH)
    }

    /** A turn of [yaw] radians about +Y. */
    fun yawRotation(yaw: Float): ShowcaseRotation = Quat.aroundY(yaw).let { ShowcaseRotation(it.x, it.y, it.z, it.w) }

    private fun reach(at: ShowcaseVec3): Float = hypot(at.x, at.z)

    // A desk has four sides; the one facing the viewer is its front, and its width runs along that side.
    private fun facingSeat(desk: ShowcaseSurface): ShowcaseSurface? {
        val distance = reach(desk.center)
        if (distance == 0f) return null
        val toSeatX = -desk.center.x / distance
        val toSeatZ = -desk.center.z / distance
        val turn =
            (0 until SIDES).maxBy { k ->
                val yaw = desk.yaw + k * QUARTER_TURN
                sin(yaw) * toSeatX + cos(yaw) * toSeatZ
            }
        val swapped = turn % 2 == 1
        return desk.copy(
            width = if (swapped) desk.depth else desk.width,
            depth = if (swapped) desk.width else desk.depth,
            yaw = desk.yaw + turn * QUARTER_TURN,
        )
    }

    private fun rows(desk: ShowcaseSurface): Map<ShowcaseAnchor, ShowcasePose> {
        val tables = ShowcaseRoomGeometry.TABLES
        val pitch = desk.depth / tables.size
        val orientation = yawRotation(desk.yaw)
        return tables.withIndex().associate { (i, anchor) ->
            val local = ShowcaseVec3(0f, 0f, desk.depth / 2 - pitch * (i + HALF))
            anchor to ShowcasePose(desk.center + orientation.rotate(local), orientation)
        }
    }

    private fun fitsRack(wall: ShowcaseSurface): Boolean = wall.width >= MIN_WALL_WIDTH &&
        wall.depth >= ShowcaseRoomGeometry.RACK_HEIGHT &&
        reach(wall.center) <= WALL_REACH &&
        facing(wall) > 0f &&
        rackHeight(wall) - ShowcaseRoomGeometry.RACK_HEIGHT / 2 >= wall.center.y - wall.depth / 2

    // How squarely the wall's normal points back at the viewer, 1 when straight at them.
    private fun facing(wall: ShowcaseSurface): Float {
        val distance = reach(wall.center).takeIf { it > 0f } ?: return 0f
        return (sin(wall.yaw) * -wall.center.x + cos(wall.yaw) * -wall.center.z) / distance
    }

    private fun rack(wall: ShowcaseSurface): ShowcasePose {
        val orientation = yawRotation(wall.yaw)
        val out = orientation.rotate(ShowcaseVec3(0f, 0f, WALL_STANDOFF))
        val position = ShowcaseVec3(wall.center.x + out.x, rackHeight(wall), wall.center.z + out.z)
        return ShowcasePose(position, orientation)
    }

    // The rack's middle: hung from the wall's top, no higher than the rack height cap.
    private fun rackHeight(wall: ShowcaseSurface): Float =
        min(RACK_TOP_HEIGHT, wall.center.y + wall.depth / 2 - ShowcaseRoomGeometry.RACK_HEIGHT / 2)

    /** The yaw that turns +Z toward ([x], [z]). */
    fun yawToward(x: Float, z: Float): Float = atan2(x, z)
}
