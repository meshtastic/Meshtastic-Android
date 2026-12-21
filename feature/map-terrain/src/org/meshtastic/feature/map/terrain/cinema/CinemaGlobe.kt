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

import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.dot
import org.meshtastic.feature.map.terrain.spatial.get
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.normalized
import org.meshtastic.feature.map.terrain.spatial.plus
import org.meshtastic.feature.map.terrain.spatial.times
import org.meshtastic.feature.map.terrain.spatial.unaryMinus
import kotlin.math.pow

/** The space station's globe and air shell as meshes and textures, laid out by [CinemaOrbit]. */
object CinemaGlobe {
    /** Where a coordinate falls on an equirectangular texture, as u from longitude -180 and v up from the south. */
    fun textureCoordinate(latitude: Double, longitude: Double): Pair<Float, Float> =
        ((longitude + HALF_TURN) / FULL_TURN).toFloat() to ((latitude + QUARTER_TURN) / HALF_TURN).toFloat()

    /** A globe of [radius] with an equirectangular texture laid over it and its triangles' fronts facing out. */
    fun sphere(radius: Float, segments: Int = SPHERE_SEGMENTS, rings: Int = SPHERE_RINGS): CinemaGlobeMesh {
        val row = segments + 1
        val count = row * (rings + 1)
        val positions = FloatArray(count * XYZ)
        val normals = FloatArray(count * XYZ)
        val coordinates = FloatArray(count * 2)
        for (ring in 0..rings) {
            val latitude = QUARTER_TURN - HALF_TURN * ring / rings
            for (segment in 0..segments) {
                val longitude = -HALF_TURN + FULL_TURN * segment / segments
                val vertex = ring * row + segment
                val normal = CinemaOrbit.surfacePoint(latitude, longitude)
                for (axis in 0..2) {
                    normals[vertex * XYZ + axis] = normal[axis]
                    positions[vertex * XYZ + axis] = normal[axis] * radius
                }
                val (u, v) = textureCoordinate(latitude, longitude)
                coordinates[vertex * 2] = u
                coordinates[vertex * 2 + 1] = v
            }
        }
        val indices = ArrayList<Int>(segments * (rings - 1) * INDICES_PER_QUAD)
        for (ring in 0 until rings) {
            for (segment in 0 until segments) {
                val a = ring * row + segment
                val b = a + row
                // Down a ring, then east: counterclockwise seen from outside. The rings at the poles are single fans.
                if (ring > 0) indices += listOf(a, b, a + 1)
                if (ring < rings - 1) indices += listOf(a + 1, b, b + 1)
            }
        }
        return CinemaGlobeMesh(positions, normals, coordinates, indices.toIntArray())
    }

    /**
     * The air's glow for the shell at [CinemaOrbit.airRadius], which does not turn: RGBA rows from the north, [width]
     * by half that, bright at the globe's edge as seen from the seat where the sun lights it, blue by day and red
     * toward night.
     */
    fun airGlow(side: CinemaEarthSide, width: Int = AIR_GLOW_WIDTH): ByteArray {
        val height = width / 2
        val center = CinemaOrbit.earthDirection * CinemaOrbit.GLOBE_DISTANCE
        val sun = CinemaOrbit.sunDirection(side)
        val blue = DAY_AIR
        val red = DUSK_AIR
        val pixels = ByteArray(width * height * RGBA)
        for (y in 0 until height) {
            val latitude = QUARTER_TURN - HALF_TURN * (y + PIXEL_CENTER) / height
            for (x in 0 until width) {
                val normal = CinemaOrbit.surfacePoint(latitude, -HALF_TURN + FULL_TURN * (x + PIXEL_CENTER) / width)
                val facing = normal.dot((-(center + normal * CinemaOrbit.airRadius)).normalized())
                val lit = smoothstep(TWILIGHT_START, TWILIGHT_END, normal.dot(sun))
                val amount = if (facing > 0) minOf((1 - facing).pow(EDGE_FALLOFF) * lit * GLOW_GAIN, 1f) else 0f
                if (amount <= MIN_GLOW) continue
                val color = red + (blue - red) * smoothstep(0f, BLUE_BY_LIGHT, lit)
                val i = (y * width + x) * RGBA
                for (channel in 0..2) pixels[i + channel] = (color[channel] * BYTE_MAX).toInt().toByte()
                pixels[i + ALPHA] = (amount * BYTE_MAX).toInt().toByte()
            }
        }
        return pixels
    }

    /**
     * The night's shade for a shell just over the ground, which does not turn: black RGBA rows from the north, [width]
     * by half that, clear where the sun is up and [NIGHT_SHADE] opaque past twilight, as apple's globe is lit by the
     * sun alone and dark at night.
     */
    fun nightShade(side: CinemaEarthSide, width: Int = AIR_GLOW_WIDTH): ByteArray {
        val height = width / 2
        val sun = CinemaOrbit.sunDirection(side)
        val pixels = ByteArray(width * height * RGBA)
        for (y in 0 until height) {
            val latitude = QUARTER_TURN - HALF_TURN * (y + PIXEL_CENTER) / height
            for (x in 0 until width) {
                val normal = CinemaOrbit.surfacePoint(latitude, -HALF_TURN + FULL_TURN * (x + PIXEL_CENTER) / width)
                val dark = 1 - smoothstep(TWILIGHT_START, TWILIGHT_END, normal.dot(sun))
                pixels[(y * width + x) * RGBA + ALPHA] = (dark * NIGHT_SHADE * BYTE_MAX).toInt().toByte()
            }
        }
        return pixels
    }

    private fun smoothstep(low: Float, high: Float, value: Float): Float {
        val t = ((value - low) / (high - low)).coerceIn(0f, 1f)
        return t * t * (SMOOTHSTEP_CUBIC - 2 * t)
    }
}

private const val HALF_TURN = 180.0
private const val FULL_TURN = 360.0
private const val QUARTER_TURN = 90.0
private const val SPHERE_SEGMENTS = 160
private const val SPHERE_RINGS = 80
private const val XYZ = 3
private const val INDICES_PER_QUAD = 6
private const val AIR_GLOW_WIDTH = 1024
private const val RGBA = 4
private const val ALPHA = 3
private const val PIXEL_CENTER = 0.5
private const val TWILIGHT_START = -0.25f
private const val TWILIGHT_END = 0.2f

/** How much of the room's light the night side keeps out: the city lights shine over it. */
internal const val NIGHT_SHADE = 0.85f
private const val EDGE_FALLOFF = 7
private const val GLOW_GAIN = 1.4f
private const val MIN_GLOW = 0.002f
private const val BLUE_BY_LIGHT = 0.6f
private const val BYTE_MAX = 255
private const val SMOOTHSTEP_CUBIC = 3
private val DAY_AIR = Vec3(0.3f, 0.55f, 1.0f)
private val DUSK_AIR = Vec3(0.95f, 0.4f, 0.15f)
