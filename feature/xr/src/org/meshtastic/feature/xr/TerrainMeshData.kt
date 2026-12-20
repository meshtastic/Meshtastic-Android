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

import org.meshtastic.feature.map.terrain.spatial.SpatialBezelMesh
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialWheelLayout
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A vertex-colored triangle mesh: position and normal xyz, color rgba, three indices per triangle. */
internal class TerrainMeshData(
    val positions: FloatArray,
    val normals: FloatArray,
    val colors: FloatArray,
    val indices: IntArray,
    val uvs: FloatArray = FloatArray(positions.size / VECTOR_COMPONENTS * 2),
) {
    val vertexCount: Int
        get() = positions.size / 3

    /** Interleaved position and normal floats, then color as four normalized bytes: [BYTES_PER_VERTEX] bytes each. */
    fun vertexBuffer(): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(vertexCount * BYTES_PER_VERTEX).order(ByteOrder.nativeOrder())
        for (i in 0 until vertexCount) {
            for (k in 0 until VECTOR_COMPONENTS) buffer.putFloat(positions[i * VECTOR_COMPONENTS + k])
            for (k in 0 until VECTOR_COMPONENTS) buffer.putFloat(normals[i * VECTOR_COMPONENTS + k])
            for (k in 0 until RGBA_CHANNELS) {
                buffer.put((colors[i * RGBA_CHANNELS + k].coerceIn(0f, 1f) * MAX_BYTE).roundToInt().toByte())
            }
        }
        return buffer.also { it.flip() }
    }

    fun indexBuffer(): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(indices.size * Int.SIZE_BYTES).order(ByteOrder.nativeOrder())
        indices.forEach { buffer.putInt(it) }
        return buffer.also { it.flip() }
    }

    companion object {
        const val BYTES_PER_VERTEX = 28
        private const val MAX_BYTE = 255f
    }
}

/** Collects small solid pieces (boxes, spheres, flat strokes) into one [TerrainMeshData]. */
internal class MeshAccumulator {
    private val positions = ArrayList<Float>()
    private val normals = ArrayList<Float>()
    private val colors = ArrayList<Float>()
    private val indices = ArrayList<Int>()

    private val count: Int
        get() = positions.size / 3

    fun vertex(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, color: Rgb) {
        positions.addAll(listOf(x, y, z))
        normals.addAll(listOf(nx, ny, nz))
        colors.addAll(listOf(color.r, color.g, color.b, 1f))
    }

    /** A quad from four corners counter-clockwise seen from the side [nx], [ny], [nz] points to. */
    fun quad(c: List<FloatArray>, nx: Float, ny: Float, nz: Float, color: Rgb) {
        val base = count
        c.forEach { vertex(it[0], it[1], it[2], nx, ny, nz, color) }
        indices.addAll(listOf(base, base + 1, base + 2, base, base + 2, base + QUAD_LAST_CORNER))
    }

    /** A flat face: [corners] as xyz, filled by [triangles] of corner indices, all facing [nx], [ny], [nz]. */
    fun face(corners: List<FloatArray>, triangles: IntArray, nx: Float, ny: Float, nz: Float, color: Rgb) {
        val base = count
        corners.forEach { vertex(it[0], it[1], it[2], nx, ny, nz, color) }
        triangles.forEach { indices.add(base + it) }
    }

    fun box(cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float, color: Rgb) {
        fun p(sx: Int, sy: Int, sz: Int) = floatArrayOf(cx + sx * hx, cy + sy * hy, cz + sz * hz)
        quad(listOf(p(-1, 1, 1), p(1, 1, 1), p(1, 1, -1), p(-1, 1, -1)), 0f, 1f, 0f, color)
        quad(listOf(p(-1, -1, -1), p(1, -1, -1), p(1, -1, 1), p(-1, -1, 1)), 0f, -1f, 0f, color)
        quad(listOf(p(-1, -1, 1), p(1, -1, 1), p(1, 1, 1), p(-1, 1, 1)), 0f, 0f, 1f, color)
        quad(listOf(p(1, -1, -1), p(-1, -1, -1), p(-1, 1, -1), p(1, 1, -1)), 0f, 0f, -1f, color)
        quad(listOf(p(1, -1, 1), p(1, -1, -1), p(1, 1, -1), p(1, 1, 1)), 1f, 0f, 0f, color)
        quad(listOf(p(-1, -1, -1), p(-1, -1, 1), p(-1, 1, 1), p(-1, 1, -1)), -1f, 0f, 0f, color)
    }

    /** A flat round slab about the y axis, from [bottom] to [top]. */
    fun disk(radius: Float, bottom: Float, top: Float, color: Rgb, segments: Int = 64) {
        fun at(i: Int, y: Float): FloatArray {
            val theta = 2 * PI.toFloat() * i / segments
            return floatArrayOf(radius * cos(theta), y, radius * sin(theta))
        }
        for (i in 0 until segments) {
            val a = at(i, top)
            val b = at(i + 1, top)
            val base = count
            vertex(0f, top, 0f, 0f, 1f, 0f, color)
            vertex(b[0], b[1], b[2], 0f, 1f, 0f, color)
            vertex(a[0], a[1], a[2], 0f, 1f, 0f, color)
            vertex(0f, bottom, 0f, 0f, -1f, 0f, color)
            vertex(a[0], bottom, a[2], 0f, -1f, 0f, color)
            vertex(b[0], bottom, b[2], 0f, -1f, 0f, color)
            indices.addAll(
                listOf(
                    base,
                    base + 1,
                    base + 2,
                    base + BOTTOM_CENTER_VERTEX,
                    base + BOTTOM_A_VERTEX,
                    base + BOTTOM_B_VERTEX,
                ),
            )
            val mid = 2 * PI.toFloat() * (i + SEGMENT_CENTER) / segments
            quad(listOf(at(i + 1, bottom), at(i, bottom), a, b), cos(mid), 0f, sin(mid), color)
        }
    }

    fun sphere(cx: Float, cy: Float, cz: Float, radius: Float, color: Rgb, rings: Int = 6, segments: Int = 10) {
        val base = count
        for (r in 0..rings) {
            val phi = PI.toFloat() * r / rings
            for (s in 0..segments) {
                val theta = 2 * PI.toFloat() * s / segments
                val nx = sin(phi) * cos(theta)
                val ny = cos(phi)
                val nz = sin(phi) * sin(theta)
                vertex(cx + nx * radius, cy + ny * radius, cz + nz * radius, nx, ny, nz, color)
            }
        }
        for (r in 0 until rings) {
            for (s in 0 until segments) {
                val a = base + r * (segments + 1) + s
                val b = a + segments + 1
                indices.addAll(listOf(a, a + 1, b, a + 1, b + 1, b))
            }
        }
    }

    /** Copies a bezel mesh in with one color. */
    fun append(bezel: SpatialBezelMesh, color: Rgb) {
        val base = count
        for (i in 0 until bezel.positions.size / VECTOR_COMPONENTS) {
            vertex(
                bezel.positions[i * VECTOR_COMPONENTS],
                bezel.positions[i * VECTOR_COMPONENTS + 1],
                bezel.positions[i * VECTOR_COMPONENTS + 2],
                bezel.normals[i * VECTOR_COMPONENTS],
                bezel.normals[i * VECTOR_COMPONENTS + 1],
                bezel.normals[i * VECTOR_COMPONENTS + 2],
                color,
            )
        }
        bezel.indices.forEach { indices.add(base + it) }
    }

    /** A compass letter drawn flat at ([cx], [cz]) on a surface at [y], its up toward ([ux], [uz]). */
    fun glyph(letter: Char, cx: Float, y: Float, cz: Float, ux: Float, uz: Float, size: Float, color: Rgb) {
        val strokes = GLYPHS[letter] ?: return
        val rx = -uz
        val rz = ux
        val half = size * STROKE
        for (s in strokes) {
            // Glyph space is x across (-0.3..0.3 of size) and y up (-0.5..0.5 of size).
            fun at(gx: Float, gy: Float): Pair<Float, Float> {
                val a = (gx - GLYPH_CENTER) * size * GLYPH_WIDTH
                val b = (gy - GLYPH_CENTER) * size
                return (cx + rx * a + ux * b) to (cz + rz * a + uz * b)
            }
            val (x0, z0) = at(s[0], s[1])
            val (x1, z1) = at(s[2], s[STROKE_END_Y])
            val dx = x1 - x0
            val dz = z1 - z0
            val length = max(sqrt(dx * dx + dz * dz), MIN_LENGTH)
            // Perpendicular, ordered so the quad faces up.
            val px = dz / length * half
            val pz = -dx / length * half
            quad(
                listOf(
                    floatArrayOf(x0 - px, y, z0 - pz),
                    floatArrayOf(x1 - px, y, z1 - pz),
                    floatArrayOf(x1 + px, y, z1 + pz),
                    floatArrayOf(x0 + px, y, z0 + pz),
                ),
                0f,
                1f,
                0f,
                color,
            )
        }
    }

    fun build() = TerrainMeshData(
        positions.toFloatArray(),
        normals.toFloatArray(),
        colors.toFloatArray(),
        indices.toIntArray(),
    )

    private companion object {
        const val STROKE = 0.07f
        val GLYPHS: Map<Char, List<FloatArray>> =
            mapOf(
                'N' to listOf(f(0, 0, 0, 1), f(0, 1, 1, 0), f(1, 0, 1, 1)),
                'E' to listOf(f(0, 0, 0, 1), f(0, 1, 1, 1), f(0, 0.5f, 0.8f, 0.5f), f(0, 0, 1, 0)),
                'S' to listOf(f(1, 1, 0, 1), f(0, 1, 0, 0.5f), f(0, 0.5f, 1, 0.5f), f(1, 0.5f, 1, 0), f(1, 0, 0, 0)),
                'W' to listOf(f(0, 1, 0.25f, 0), f(0.25f, 0, 0.5f, 0.6f), f(0.5f, 0.6f, 0.75f, 0), f(0.75f, 0, 1, 1)),
            )

        fun f(a: Number, b: Number, c: Number, d: Number) =
            floatArrayOf(a.toFloat(), b.toFloat(), c.toFloat(), d.toFloat())
    }
}

internal data class Rgb(val r: Float, val g: Float, val b: Float) {
    fun scaled(k: Float) = Rgb(min(r * k, 1f), min(g * k, 1f), min(b * k, 1f))

    fun mix(other: Rgb, t: Float) = Rgb(r + (other.r - r) * t, g + (other.g - g) * t, b + (other.b - b) * t)
}

/** The terrain surface and skirt as colored vertices, the light and the elevation ramp baked in. */
internal fun terrainMeshData(
    geometry: SpatialTerrainGeometry,
    lowest: Double,
    highest: Double,
    textured: Boolean = false,
): TerrainMeshData {
    val count = geometry.positions.size / VECTOR_COMPONENTS
    val surface = geometry.columns * geometry.rows
    val colors = FloatArray(count * RGBA_CHANNELS)
    val span = max(highest - lowest, 1.0)
    for (i in 0 until count) {
        val color =
            if (i >= surface) {
                SKIRT
            } else {
                val altitude = geometry.transform.altitude(geometry.positions[i * VECTOR_COMPONENTS + 1])
                val ground =
                    // With an image draped on, it carries the color and the vertex keeps only the light.
                    when {
                        textured -> WHITE
                        altitude <= WATER_LEVEL_METERS -> WATER
                        else -> ramp(((altitude - lowest) / span).toFloat())
                    }
                val nx = geometry.normals[i * VECTOR_COMPONENTS]
                val ny = geometry.normals[i * VECTOR_COMPONENTS + 1]
                val nz = geometry.normals[i * VECTOR_COMPONENTS + 2]
                ground.scaled(bakedLight(nx, ny, nz))
            }
        colors[i * RGBA_CHANNELS] = color.r
        colors[i * RGBA_CHANNELS + 1] = color.g
        colors[i * RGBA_CHANNELS + 2] = color.b
        colors[i * RGBA_CHANNELS + ALPHA_CHANNEL] = 1f
    }
    // The geometry puts north at v = 1; an image's first row is north, and glTF's v = 0 is that row.
    val source = geometry.textureCoordinates
    val uvs = FloatArray(count * 2) { if (it % 2 == 0) source[it] else 1f - source[it] }
    if (!textured) return TerrainMeshData(geometry.positions, geometry.normals, colors, geometry.indices, uvs)
    // The top alone: the skirt shares the edge's texture coordinates, so an image would run down it in streaks.
    return TerrainMeshData(
        geometry.positions.copyOf(surface * VECTOR_COMPONENTS),
        geometry.normals.copyOf(surface * VECTOR_COMPONENTS),
        colors.copyOf(surface * RGBA_CHANNELS),
        geometry.indices.copyOf(geometry.surfaceTriangleCount * TRIANGLE_CORNERS),
        uvs.copyOf(surface * 2),
    )
}

/** The table's side in one color, for a terrain whose top is drawn apart with an image on it. */
internal fun skirtMeshData(geometry: SpatialTerrainGeometry): TerrainMeshData? {
    val surface = geometry.columns * geometry.rows
    val count = geometry.positions.size / VECTOR_COMPONENTS - surface
    if (count == 0) return null
    val colors = FloatArray(count * RGBA_CHANNELS)
    for (i in 0 until count) {
        val at = (surface + i) * VECTOR_COMPONENTS
        val color = SKIRT.scaled(bakedLight(geometry.normals[at], geometry.normals[at + 1], geometry.normals[at + 2]))
        colors[i * RGBA_CHANNELS] = color.r
        colors[i * RGBA_CHANNELS + 1] = color.g
        colors[i * RGBA_CHANNELS + 2] = color.b
        colors[i * RGBA_CHANNELS + ALPHA_CHANNEL] = 1f
    }
    val first = geometry.surfaceTriangleCount * TRIANGLE_CORNERS
    return TerrainMeshData(
        geometry.positions.copyOfRange(surface * VECTOR_COMPONENTS, geometry.positions.size),
        geometry.normals.copyOfRange(surface * VECTOR_COMPONENTS, geometry.normals.size),
        colors,
        IntArray(geometry.indices.size - first) { geometry.indices[first + it] - surface },
    )
}

/**
 * The bezel ring, its compass letters and the eight handles, all in model units. Its top is level with the map's lowest
 * ground, so the terrain stands on the table and no wall hides low ground at the edge.
 */
internal fun bezelMeshData(diskRadius: Float): TerrainMeshData {
    val acc = MeshAccumulator()
    val top = BEZEL_TOP
    val middle = (top - TERRAIN_SKIRT) / 2
    acc.append(
        SpatialBezelMesh(
            innerRadius = diskRadius + SpatialWheelLayout.GAP,
            width = SpatialWheelLayout.BEZEL_WIDTH,
            bottom = -TERRAIN_SKIRT,
            top = top,
            chamfer = SpatialWheelLayout.CHAMFER,
        ),
        BEZEL,
    )
    val letterRadius = diskRadius + SpatialWheelLayout.GAP + SpatialWheelLayout.BEZEL_WIDTH / 2
    for (point in SpatialWheelLayout.compassPoints) {
        val p = SpatialWheelLayout.point(letterRadius, point.angle)
        val len = max(sqrt(p.x * p.x + p.y * p.y), MIN_LENGTH)
        acc.glyph(
            point.letter[0],
            p.x,
            top + LETTER_LIFT,
            p.y,
            p.x / len,
            p.y / len,
            SpatialWheelLayout.BEZEL_WIDTH * LETTER_SCALE,
            if (point.letter == "N") NORTH else LETTER,
        )
    }
    val knobDistance = SpatialWheelLayout.knobDistance(diskRadius)
    val spokeStart = diskRadius + SpatialWheelLayout.GAP + SpatialWheelLayout.BEZEL_WIDTH
    for (angle in SpatialWheelLayout.handleAngles) {
        val knob = SpatialWheelLayout.point(knobDistance, angle)
        // A row of small spheres from the bezel to the knob reads as a rod.
        for (step in 0..SPOKE_STEPS) {
            val along = spokeStart + (knobDistance - spokeStart) * step / SPOKE_STEPS
            val at = SpatialWheelLayout.point(along, angle)
            acc.sphere(at.x, middle, at.y, SpatialWheelLayout.SPOKE_RADIUS, BEZEL, rings = 4, segments = 6)
        }
        acc.sphere(knob.x, middle, knob.y, SpatialWheelLayout.KNOB_RADIUS, KNOB)
    }
    return acc.build()
}

/**
 * How far to stretch heights so the relief stands [TARGET_RELIEF] of the map's width tall. A mesh tens of kilometers
 * wide is otherwise a sheet of paper; the cap keeps plains from turning into spikes.
 */
internal fun reliefExaggeration(reliefMeters: Double, spanMeters: Double): Double {
    if (reliefMeters <= 0 || spanMeters <= 0) return MIN_EXAGGERATION
    return (TARGET_RELIEF * spanMeters / reliefMeters).coerceIn(MIN_EXAGGERATION, MAX_EXAGGERATION)
}

/** How bright a face with this normal is under the map's fixed light, which the unlit material cannot work out. */
internal fun bakedLight(nx: Float, ny: Float, nz: Float): Float =
    AMBIENT + (1 - AMBIENT) * max(0f, nx * LIGHT[0] + ny * LIGHT[1] + nz * LIGHT[2])

private fun ramp(t: Float): Rgb = when {
    t < LOWLAND_TOP -> LOWLAND.mix(MIDLAND, t / LOWLAND_TOP)
    t < MIDLAND_TOP -> MIDLAND.mix(HIGHLAND, (t - LOWLAND_TOP) / MIDLAND_SPAN)
    else -> HIGHLAND.mix(PEAK, (t - MIDLAND_TOP) / HIGHLAND_SPAN)
}

private const val WATER_LEVEL_METERS = 0.5
private const val AMBIENT = 0.45f
private const val BEZEL_TOP = 0f
private const val TERRAIN_SKIRT = 0.02f
private const val SPOKE_STEPS = 6
private const val LETTER_LIFT = 0.0006f
private const val LETTER_SCALE = 0.7f
private const val TARGET_RELIEF = 0.12
private const val MIN_EXAGGERATION = 1.5
private const val MAX_EXAGGERATION = 6.0

/** From the north-west and above, the way a printed relief map is lit, normalized. */
private val LIGHT = floatArrayOf(-0.5f, 0.75f, -0.43f)
private val WHITE = Rgb(1f, 1f, 1f)
private val WATER = Rgb(0.2f, 0.42f, 0.62f)
private val LOWLAND = Rgb(0.36f, 0.56f, 0.34f)
private val MIDLAND = Rgb(0.62f, 0.55f, 0.36f)
private val HIGHLAND = Rgb(0.55f, 0.47f, 0.42f)
private val PEAK = Rgb(0.95f, 0.95f, 0.97f)
private val SKIRT = Rgb(0.28f, 0.22f, 0.17f)
private val BEZEL = Rgb(0.16f, 0.17f, 0.2f)
private val KNOB = Rgb(0.7f, 0.72f, 0.76f)
private val LETTER = Rgb(0.92f, 0.92f, 0.94f)
private val NORTH = Rgb(0.95f, 0.45f, 0.2f)
private const val VECTOR_COMPONENTS = 3
private const val TRIANGLE_CORNERS = 3
private const val RGBA_CHANNELS = 4
private const val ALPHA_CHANNEL = 3
private const val QUAD_LAST_CORNER = 3
private const val BOTTOM_CENTER_VERTEX = 3
private const val BOTTOM_A_VERTEX = 4
private const val BOTTOM_B_VERTEX = 5
private const val SEGMENT_CENTER = 0.5f
private const val GLYPH_CENTER = 0.5f
private const val GLYPH_WIDTH = 0.6f
private const val STROKE_END_Y = 3
private const val MIN_LENGTH = 1e-6f
private const val LOWLAND_TOP = 0.35f
private const val MIDLAND_TOP = 0.75f
private const val MIDLAND_SPAN = 0.4f
private const val HIGHLAND_SPAN = 0.25f
