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
package org.meshtastic.feature.map.terrain.cinema

import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.cross
import org.meshtastic.feature.map.terrain.spatial.get
import org.meshtastic.feature.map.terrain.spatial.length
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.plus
import org.meshtastic.feature.map.terrain.spatial.times
import org.meshtastic.feature.map.terrain.spatial.unaryMinus

/** The boards in a cinema room that the app draws live panels on, by their key in `<room>_anchors.json`. */
enum class CinemaBoard(val key: String) {
    /** The board behind the viewer's left shoulder: the team roster. */
    TeamStatus("teamStatus"),

    /** The print on the right wall: the latest trace route's share card. */
    TraceRoute("traceRoute"),

    /** The second board, beside the screen: the nodes' status messages. */
    NodeStatus("nodeStatus"),

    /** The front wall's screen that shows the app. Only an anchor: nothing is baked there. */
    Screen("screen"),
}

/** How the viewer is in the room: seated where the room was rendered from, or standing. */
enum class CinemaPosture(val rise: Float) {
    Seated(0f),

    /** Apple's showcase raises the panels it puts at the viewer's reach by 0.3 m for a standing viewer. */
    Standing(STANDING_RISE),
}

private const val STANDING_RISE = 0.3f

/** Where a panel goes: its center in the room's floor-origin frame, its turn, and its size, all in meters. */
data class CinemaBoardPose(val position: Vec3, val orientation: Quat, val width: Float, val height: Float)

/**
 * One board as the room's render script wrote it: its center in meters from the render camera, its size, and the turn
 * that lays a panel (+x its right, +y its up, +z its front) on it.
 */
data class CinemaBoardAnchor(val center: Vec3, val width: Float, val height: Float, val orientation: Quat) {
    /** The board's front, toward the seat. */
    val normal: Vec3
        get() = orientation.rotate(Vec3(0f, 0f, 1f))
}

/** A room's `<room>_anchors.json`: the render camera's height above the floor, and its boards by key. */
data class CinemaAnchors(val eyeHeight: Float, val boards: Map<String, CinemaBoardAnchor>) {
    fun board(board: CinemaBoard): CinemaBoardAnchor? = boards[board.key]

    /**
     * Where [board]'s panel goes in the room frame: the seat on the floor at its origin, +Y up, -Z toward the screen,
     * which is the environment glTF's own frame, not the activity space. Anchor positions are from a camera [eyeHeight]
     * above the floor, so each is raised by [eyeHeight]. Baked boards stay on their prints in either posture; the
     * screen, baked as plain wall, rises with [posture]. Each panel stands [BOARD_CLEARANCE] in front of its anchor,
     * clear of a print the bake lifted 2 mm off its backing.
     */
    fun pose(board: CinemaBoard, posture: CinemaPosture = CinemaPosture.Seated): CinemaBoardPose? =
        board(board)?.let { anchor ->
            val rise = if (board == CinemaBoard.Screen) posture.rise else 0f
            CinemaBoardPose(
                position = anchor.center + anchor.normal * BOARD_CLEARANCE + Vec3(0f, eyeHeight + rise, 0f),
                orientation = anchor.orientation,
                width = anchor.width,
                height = anchor.height,
            )
        }

    companion object {
        /** The eye height every room is rendered from, for a room whose anchors don't load. */
        const val SEATED_EYE_HEIGHT = 1.15f

        /** How far in front of its anchor a panel stands. */
        const val BOARD_CLEARANCE = 0.01f

        /** The anchors in a `<room>_anchors.json`, or null when the text is not one the room's script writes. */
        fun parse(json: String): CinemaAnchors? = try {
            fromDocument(CinemaJsonReader.read(json))
        } catch (expected: IllegalArgumentException) {
            null
        }

        private fun fromDocument(document: Any?): CinemaAnchors {
            val root = requireNotNull(document as? Map<*, *>) { "Expected an object" }
            val boards = requireNotNull(root["boards"] as? Map<*, *>) { "Expected boards" }
            return CinemaAnchors(
                eyeHeight = number(root["eyeHeight"]),
                boards =
                boards.entries.associate { (key, value) ->
                    requireNotNull(key as? String) to
                        board(requireNotNull(value as? Map<*, *>) { "Expected a board" })
                },
            )
        }

        private fun board(fields: Map<*, *>): CinemaBoardAnchor {
            val size = numbers(fields["size"], 2)
            val right = unit(vector(fields["right"]))
            val normal = unit(vector(fields["normal"]))
            val up = unit(normal.cross(right))
            return CinemaBoardAnchor(
                center = vector(fields["center"]),
                width = size[0],
                height = size[1],
                orientation = Quat.fromBasis(up.cross(normal), up, normal),
            )
        }

        private fun vector(value: Any?): Vec3 = numbers(value, VECTOR_SIZE).let { Vec3(it[0], it[1], it[2]) }

        private fun numbers(value: Any?, count: Int): List<Float> {
            val list = requireNotNull(value as? List<*>) { "Expected a list" }
            require(list.size == count) { "Expected $count numbers" }
            return list.map(::number)
        }

        private fun number(value: Any?): Float {
            val number = requireNotNull(value as? Double) { "Expected a number" }.toFloat()
            require(number.isFinite()) { "Expected a finite number" }
            return number
        }

        private fun unit(v: Vec3): Vec3 {
            val length = v.length()
            require(length > MIN_LENGTH) { "Expected a direction" }
            return v * (1f / length)
        }

        private const val MIN_LENGTH = 1e-4f
        private const val VECTOR_SIZE = 3
    }
}
