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
package org.meshtastic.feature.node.showcase

import kotlin.math.sqrt

/** A point or offset in the showcase room, in meters: +X to the viewer's right, +Y up, the viewer facing -Z. */
data class ShowcaseVec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(other: ShowcaseVec3) = ShowcaseVec3(x + other.x, y + other.y, z + other.z)

    /** The straight-line distance to [other]. */
    fun distanceTo(other: ShowcaseVec3): Float {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}

/** A point on a flat surface, in meters: +X to the viewer's right, +Y up. */
data class ShowcaseVec2(val x: Float, val y: Float)

/** A rotation as a unit quaternion. */
data class ShowcaseRotation(val x: Float, val y: Float, val z: Float, val w: Float) {
    /** [v] turned by this rotation. */
    fun rotate(v: ShowcaseVec3): ShowcaseVec3 {
        val cx = y * v.z - z * v.y
        val cy = z * v.x - x * v.z
        val cz = x * v.y - y * v.x
        return ShowcaseVec3(
            v.x + 2 * (w * cx + y * cz - z * cy),
            v.y + 2 * (w * cy + z * cx - x * cz),
            v.z + 2 * (w * cz + x * cy - y * cx),
        )
    }

    companion object {
        val IDENTITY = ShowcaseRotation(0f, 0f, 0f, 1f)
    }
}

/** Where an anchor sits in the room, from the floor under the viewer. Local +Z points out of the surface. */
data class ShowcasePose(val position: ShowcaseVec3, val orientation: ShowcaseRotation = ShowcaseRotation.IDENTITY) {
    /** The direction the anchor faces, into the room. */
    val forward: ShowcaseVec3
        get() = orientation.rotate(ShowcaseVec3(0f, 0f, 1f))

    /** A point given in the anchor's own space, in the room's. */
    fun toRoom(local: ShowcaseVec3): ShowcaseVec3 = position + orientation.rotate(local)
}

/** The places the showcase puts things at: the display tables, numbered from the viewer, and the wall rack. */
enum class ShowcaseAnchor {
    TABLE_1,
    TABLE_2,
    TABLE_3,
    TABLE_4,
    TABLE_5,
    WALL_RACK,
}

/** Every anchor's pose, and the anchors that fell back to the room's default. */
data class ShowcaseAnchors(val poses: Map<ShowcaseAnchor, ShowcasePose>, val missing: List<ShowcaseAnchor>)

/** The fallback room's measurements, used for every anchor no real surface was found for. */
object ShowcaseRoomGeometry {
    const val WIDTH = 3.4f
    const val HEIGHT = 2.8f

    /** Inner face of the back wall, in front of the viewer. */
    const val BACK_WALL_Z = -2.6f

    /** The display tables' usable length, inside their legs. */
    const val TABLE_LENGTH = 1.8f
    const val TABLE_DEPTH = 0.35f
    const val TABLE_THICKNESS = 0.05f

    /** Each table top is one slab thickness plus a gap of four thirds of one above the table in front. */
    const val TABLE_STEP = TABLE_THICKNESS * 7 / 3
    const val BACK_TABLE_TOP = 1.42f

    /** The back table's back edge, just in front of the rack frame. */
    const val TABLES_BACK_EDGE_Z = -2.56f

    /** The tables sit left of the room's middle, leaving the right side clear. */
    const val TABLES_CENTER_X = -0.25f
    const val RACK_WIDTH = 2.8f
    const val RACK_HEIGHT = 0.9f

    /** Every display table, front to back. */
    val TABLES: List<ShowcaseAnchor> =
        listOf(
            ShowcaseAnchor.TABLE_1,
            ShowcaseAnchor.TABLE_2,
            ShowcaseAnchor.TABLE_3,
            ShowcaseAnchor.TABLE_4,
            ShowcaseAnchor.TABLE_5,
        )

    val FRONT_TABLE_TOP: Float = BACK_TABLE_TOP - TABLE_STEP * (TABLES.size - 1)

    /** Eye height for someone sitting at the origin. */
    val SEATED_EYE = ShowcaseVec3(0f, 1.2f, 0f)

    private val WALL_RACK = ShowcaseVec3(0f, 2.2f, -2.555f)

    /** Where [anchor] is in the fallback room: the middle of a table's top, or the middle of the rack's face. */
    fun defaultPose(anchor: ShowcaseAnchor): ShowcasePose {
        val index = TABLES.indexOf(anchor)
        val position =
            if (index < 0) {
                WALL_RACK
            } else {
                val fromBack = TABLES.size - 1 - index
                ShowcaseVec3(
                    TABLES_CENTER_X,
                    FRONT_TABLE_TOP + TABLE_STEP * index,
                    TABLES_BACK_EDGE_Z + TABLE_DEPTH / 2 + TABLE_DEPTH * fromBack,
                )
            }
        return ShowcasePose(position)
    }

    /** Every anchor, taking the pose in [found] where there is one and the room's default otherwise. */
    fun resolve(found: Map<ShowcaseAnchor, ShowcasePose>): ShowcaseAnchors {
        val missing = ShowcaseAnchor.entries.filter { it !in found }
        return ShowcaseAnchors(ShowcaseAnchor.entries.associateWith { found[it] ?: defaultPose(it) }, missing)
    }
}
