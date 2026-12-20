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
package org.meshtastic.feature.map.terrain.spatial

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns a sideways hand movement into a spin. A look-and-pinch drag moves the hand only a few centimeters, so following
 * its angle around the middle barely turned the map; this turns the map by the distance moved, in the direction that
 * carries the grabbed point along with the hand.
 */
object SpatialWheelSpin {
    /** Radians per meter of hand travel, per meter of disk radius: twice the rim's own arc. */
    const val GAIN = 2f

    private const val MIN_DISK_RADIUS = 0.1f

    /**
     * Yaw change for a drag that started at [start] and is now at [current] (table x/z, meters, +z toward the viewer).
     * Grabbing the near half and moving right turns the map the other way from grabbing the far half, the way a wheel
     * turns under the hand.
     */
    fun yawDelta(start: Vec2, current: Vec2, diskRadius: Float): Float {
        val dx = current.x - start.x
        if (!dx.isFinite()) return 0f
        val side = if (start.y >= 0) 1f else -1f
        return side * dx * GAIN / max(diskRadius, MIN_DISK_RADIUS)
    }
}

/** A drag that follows the hand around the middle of the table, like turning a wheel. */
class SpatialWheelDrag(val startYaw: Float, x: Float, z: Float) {
    private var lastAngle: Float? = angle(x, z)

    /** Total turn since the drag began, which can run past a full turn. */
    var turned: Float = 0f
        private set

    val yaw: Float
        get() = startYaw + turned

    /** Moves the drag to a new point and returns the yaw to show. */
    fun update(x: Float, z: Float): Float {
        val angle = angle(x, z) ?: return yaw
        lastAngle?.let { turned += wrapped(angle - it) }
        lastAngle = angle
        return yaw
    }

    companion object {
        /** Points closer to the center than this, in meters, give no usable angle and are skipped. */
        const val DEAD_ZONE = 0.03f

        /**
         * The angle of a point around the center that a yaw about +y adds to: turning the table by `yaw` moves a point
         * from angle `a` to `a + yaw`. Null inside the dead zone.
         */
        fun angle(x: Float, z: Float): Float? {
            if (!x.isFinite() || !z.isFinite() || x * x + z * z < DEAD_ZONE * DEAD_ZONE) return null
            return atan2(-z, x)
        }

        /** An angle brought into -π..π. */
        fun wrapped(angle: Float): Float {
            val twoPi = (2 * PI).toFloat()
            var a = angle % twoPi
            if (a > PI) a -= twoPi
            if (a <= -PI) a += twoPi
            return a
        }
    }
}

/** Sizes of the compass bezel and the handles around the disk, in meters. */
object SpatialWheelLayout {
    /** Gap between the disk's edge and the bezel. */
    const val GAP = 0.001f

    /** Radial width of the bezel. */
    const val BEZEL_WIDTH = 0.022f

    /** How far the bezel's top stands above the highest point of the map's edge. */
    const val BEZEL_LIFT = 0.005f

    /** Size of the chamfer on the bezel's top edges. */
    const val CHAMFER = 0.004f

    /** The bezel never stands taller than this above the table's zero height. */
    const val MAXIMUM_TOP = 0.03f
    const val HANDLE_COUNT = 8
    const val SPOKE_LENGTH = 0.03f
    const val SPOKE_RADIUS = 0.0035f
    const val KNOB_RADIUS = 0.009f

    /** Distance from the center to the middle of a knob. */
    fun knobDistance(diskRadius: Float): Float = diskRadius + GAP + BEZEL_WIDTH + SPOKE_LENGTH

    /** How far the whole wheel reaches past the disk's edge. */
    const val REACH = GAP + BEZEL_WIDTH + SPOKE_LENGTH + KNOB_RADIUS

    /** Handle angles in the yaw sense, set between the compass points so none sits under a letter. */
    val handleAngles: List<Float> = List(HANDLE_COUNT) { ((it + 0.5) * 2 * PI / HANDLE_COUNT).toFloat() }

    /** x/z of a point at a distance from the center at an angle in the yaw sense. */
    fun point(distance: Float, angle: Float): Vec2 = Vec2(distance * cos(angle), -distance * sin(angle))

    data class CompassPoint(val letter: String, val angle: Float)

    /** The compass points and where they sit on the bezel. North is -z on the map, east +x. */
    val compassPoints: List<CompassPoint> =
        listOf(
            CompassPoint("N", (PI / 2).toFloat()),
            CompassPoint("E", 0f),
            CompassPoint("S", (-PI / 2).toFloat()),
            CompassPoint("W", PI.toFloat()),
        )
}

/**
 * A raised ring with chamfered top edges: inner wall, inner chamfer, flat top, outer chamfer, outer wall. Each face has
 * its own vertices so the edges stay crisp.
 */
class SpatialBezelMesh(
    innerRadius: Float,
    width: Float,
    bottom: Float,
    top: Float,
    chamfer: Float,
    segments: Int = BezelGeometry.SEGMENTS,
) {
    val positions: FloatArray
    val normals: FloatArray
    val indices: IntArray

    private class Face(val ax: Float, val ay: Float, val bx: Float, val by: Float, val nx: Float, val ny: Float)

    init {
        val c = min(chamfer, min(width / BezelGeometry.CHAMFER_WIDTH_SHARE, max(top - bottom, 0f) / 2))
        val inner = innerRadius
        val outer = innerRadius + width
        val wallTop = top - c
        val diagonal = (1 / sqrt(2.0)).toFloat()
        val faces =
            listOf(
                Face(inner, wallTop, inner, bottom, -1f, 0f),
                Face(inner + c, top, inner, wallTop, -diagonal, diagonal),
                Face(outer - c, top, inner + c, top, 0f, 1f),
                Face(outer, wallTop, outer - c, top, diagonal, diagonal),
                Face(outer, bottom, outer, wallTop, 1f, 0f),
            )
        val n = max(segments, BezelGeometry.MIN_SEGMENTS)
        val pos = FloatArray(faces.size * (n + 1) * 2 * BezelGeometry.XYZ)
        val nrm = FloatArray(pos.size)
        val idx = IntArray(faces.size * n * BezelGeometry.INDICES_PER_QUAD)
        var v = 0
        var t = 0
        for (face in faces) {
            val base = v
            for (s in 0..n) {
                val angle = s.toFloat() / n * 2 * PI.toFloat()
                val dx = cos(angle)
                val dz = -sin(angle)
                for ((px, py) in listOf(face.ax to face.ay, face.bx to face.by)) {
                    val at = v * BezelGeometry.XYZ
                    pos[at] = dx * px
                    pos[at + 1] = py
                    pos[at + 2] = dz * px
                    nrm[at] = dx * face.nx
                    nrm[at + 1] = face.ny
                    nrm[at + 2] = dz * face.nx
                    v++
                }
            }
            // Front faces wind counter-clockwise seen from the side the normal points to.
            for (s in 0 until n) {
                val a0 = base + s * 2
                val b0 = a0 + 1
                val a1 = a0 + 2
                val b1 = a1 + 1
                intArrayOf(a0, a1, b0, a1, b1, b0).forEach { idx[t++] = it }
            }
        }
        positions = pos
        normals = nrm
        indices = idx
    }
}

/** The bezel mesh's vertex and index layout. */
private object BezelGeometry {
    const val SEGMENTS = 128
    const val MIN_SEGMENTS = 3
    const val XYZ = 3
    const val INDICES_PER_QUAD = 6

    /** The chamfer takes at most this share of the bezel's width. */
    const val CHAMFER_WIDTH_SHARE = 3
}
