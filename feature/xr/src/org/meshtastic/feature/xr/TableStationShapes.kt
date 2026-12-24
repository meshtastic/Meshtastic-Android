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

import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.cross
import org.meshtastic.feature.map.terrain.spatial.dot
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.normalized
import org.meshtastic.feature.map.terrain.spatial.plus
import org.meshtastic.feature.map.terrain.spatial.times
import org.meshtastic.feature.map.terrain.spatial.unaryMinus
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A box round [center] along three square-on half-extent vectors, so it can lie at any angle. */
internal fun MeshAccumulator.stationBox(center: Vec3, a: Vec3, b: Vec3, c: Vec3, paint: StationPaint) {
    for ((n, u, v) in listOf(Triple(a, b, c), Triple(b, c, a), Triple(c, a, b))) {
        for (out in listOf(-n, n)) {
            val low = center + out - v
            val high = center + out + v
            val corners = listOf(low - u, low + u, high + u, high - u)
            val turned = (corners[1] - corners[0]).cross(corners[2] - corners[0]).dot(out) < 0
            val normal = out.normalized()
            val ordered = if (turned) corners.asReversed() else corners
            quad(ordered.map { it.xyz() }, normal.x, normal.y, normal.z, paint.facing(normal))
        }
    }
}

/** A box square to the axes. */
internal fun MeshAccumulator.stationBlock(block: StationBlock, paint: StationPaint) {
    val half = block.half
    stationBox(block.center, Vec3(half.x, 0f, 0f), Vec3(0f, half.y, 0f), Vec3(0f, 0f, half.z), paint)
}

/** A square bar from [a] to [b], [width] across. The open ends are too small to see. */
internal fun MeshAccumulator.stationStrut(a: Vec3, b: Vec3, width: Float, paint: StationPaint) {
    val axis = (b - a).normalized()
    val helper = if (abs(axis.y) < STEEP) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
    val u = axis.cross(helper).normalized()
    val v = axis.cross(u)
    // Corners sit half the width times root two from the axis, so the sides are `width` wide.
    val reach = width / 2 * sqrt(2f)

    fun out(corner: Int): Vec3 {
        val angle = PI.toFloat() * (2 * corner + 1) / STRUT_SIDES
        return u * cos(angle) + v * sin(angle)
    }
    for (corner in 0 until STRUT_SIDES) {
        val here = out(corner) * reach
        val next = out(corner + 1) * reach
        val normal = (here + next).normalized()
        val corners = listOf(a + here, a + next, b + next, b + here)
        quad(corners.map { it.xyz() }, normal.x, normal.y, normal.z, paint.facing(normal))
    }
}

/** A flat-sided tube or cone, capped at both ends, its corners turned the way a frustum stood on end would be. */
internal fun MeshAccumulator.stationTube(run: StationRun, paint: StationPaint) {
    val axis = (run.to - run.from).normalized()
    // The shortest turn from +y onto the axis, applied to x and z.
    val hinge = Vec3(axis.z, 0f, -axis.x)

    fun turned(v: Vec3): Vec3 = v * axis.y + hinge.cross(v) + hinge * (hinge.dot(v) / (1 + axis.y))
    val flipped = axis.y < -1 + ANTIPARALLEL
    val u = if (flipped) Vec3(1f, 0f, 0f) else turned(Vec3(1f, 0f, 0f))
    val w = if (flipped) Vec3(0f, 0f, -1f) else turned(Vec3(0f, 0f, 1f))

    fun ring(center: Vec3, radius: Float) = List(run.sides) {
        val angle = 2 * PI.toFloat() * it / run.sides
        center + u * (cos(angle) * radius) + w * (sin(angle) * radius)
    }
    val bottom = ring(run.from, run.radius)
    val top = ring(run.to, run.endRadius)
    for (i in 0 until run.sides) {
        val next = (i + 1) % run.sides
        val corners = listOf(bottom[i], top[i], top[next], bottom[next])
        val normal = (corners[1] - corners[0]).cross(corners[2] - corners[0]).normalized()
        quad(corners.map { it.xyz() }, normal.x, normal.y, normal.z, paint.facing(normal))
    }
    stationCap(top.asReversed(), axis, paint)
    stationCap(bottom, -axis, paint)
}

/** A ball in bands, each face flat and shaded by where it looks. */
internal fun MeshAccumulator.stationBall(center: Vec3, radius: Float, paint: StationPaint) {
    fun point(ring: Int, segment: Int): Vec3 {
        val polar = PI.toFloat() * ring / BALL_RINGS
        val around = 2 * PI.toFloat() * segment / BALL_SEGMENTS
        return Vec3(sin(polar) * cos(around), cos(polar), sin(polar) * sin(around))
    }
    for (ring in 0 until BALL_RINGS) {
        for (segment in 0 until BALL_SEGMENTS) {
            val corners = buildList {
                add(point(ring, segment))
                // The poles' bands have a corner twice over, so they are triangles.
                if (ring > 0) add(point(ring, segment + 1))
                if (ring < BALL_RINGS - 1) add(point(ring + 1, segment + 1))
                add(point(ring + 1, segment))
            }
            val normal = corners.reduce { sum, p -> sum + p }.normalized()
            stationCap(corners.map { center + it * radius }, normal, paint)
        }
    }
}

/** A flat-shaded slab: a convex [outline] in x and z, in any order, from [bottom] up to [top]. */
internal fun MeshAccumulator.stationPrism(outline: List<Vec3>, bottom: Float, top: Float, paint: StationPaint) {
    val middle = outline.reduce { sum, p -> sum + p } * (1f / outline.size)
    val ordered = outline.sortedBy { atan2(it.z - middle.z, it.x - middle.x) }
    val low = ordered.map { Vec3(it.x, bottom, it.z) }
    val high = ordered.map { Vec3(it.x, top, it.z) }
    stationCap(high.asReversed(), Vec3(0f, 1f, 0f), paint)
    stationCap(low, Vec3(0f, -1f, 0f), paint)
    for (i in ordered.indices) {
        val next = (i + 1) % ordered.size
        val edge = ordered[next] - ordered[i]
        val normal = Vec3(edge.z, 0f, -edge.x).normalized()
        val corners = listOf(low[next], low[i], high[i], high[next])
        quad(corners.map { it.xyz() }, normal.x, normal.y, normal.z, paint.facing(normal))
    }
}

/** A convex flat face filled as a fan from its first corner. */
private fun MeshAccumulator.stationCap(corners: List<Vec3>, normal: Vec3, paint: StationPaint) {
    val fan = IntArray((corners.size - 2) * TRIANGLE) { if (it % TRIANGLE == 0) 0 else it / TRIANGLE + it % TRIANGLE }
    face(corners.map { it.xyz() }, fan, normal.x, normal.y, normal.z, paint.facing(normal))
}

private fun Vec3.xyz() = floatArrayOf(x, y, z)

/** A part's color. The table's material is unlit, so the light is baked in, except on a part that [glows]. */
internal class StationPaint(private val color: Rgb, private val glows: Boolean = false) {
    fun facing(normal: Vec3): Rgb = if (glows) color else color.scaled(bakedLight(normal.x, normal.y, normal.z))
}

/** A box square to the axes: its middle and half extents. */
internal class StationBlock(val center: Vec3, val half: Vec3)

/** A tube from [from] to [to], [radius] round at the first end and [endRadius] at the second. */
internal class StationRun(
    val from: Vec3,
    val to: Vec3,
    val radius: Float,
    val endRadius: Float = radius,
    val sides: Int = TUBE_SIDES,
)

private const val TUBE_SIDES = 14
private const val STRUT_SIDES = 4
private const val TRIANGLE = 3
private const val BALL_RINGS = 7
private const val BALL_SEGMENTS = 12
private const val STEEP = 0.9f
private const val ANTIPARALLEL = 1e-6f
