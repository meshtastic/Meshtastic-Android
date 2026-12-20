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

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Floats per xyz triple, and indices per triangle, in the terrain mesh's buffers. */
internal const val MESH_XYZ = 3

/** Cell triangles thinner than this share of a cell's area are folded flat and left out. */
private const val MIN_TRIANGLE_AREA_SHARE = 1e-3f
private const val INDICES_PER_CELL = 6

/** The buffers [TerrainMeshBuilder] makes for a [SpatialTerrainGeometry]. */
internal class TerrainMeshParts(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
    val surfaceTriangleCount: Int,
    val skirtRingCount: Int,
    val rimTop: Float,
)

/** Builds a [SpatialTerrainGeometry]'s disk-shaped surface and its skirt from a height grid. */
internal class TerrainMeshBuilder(private val grid: SpatialHeightGrid, private val transform: SpatialModelTransform) {
    private val columns = grid.columns
    private val rows = grid.rows
    private val count = columns * rows
    private val frame = transform.frame
    private val bounds = frame.bounds
    private val lonSpan = bounds.east - bounds.west
    private val latSpan = bounds.north - bounds.south
    private val dx = transform.footprint.x / (columns - 1)
    private val dz = transform.footprint.y / (rows - 1)

    /** Row-major ground heights in model units. */
    val heights = FloatArray(count) { transform.height(grid.heights[it].toDouble()) }
    private val gridNormals = gridNormals()
    private val pos = FloatArray(count * MESH_XYZ)
    private val nrm = gridNormals.copyOf()
    private val uv = FloatArray(count * 2)
    private val moved = BooleanArray(count)
    private val tri = ArrayList<Int>((columns - 1) * (rows - 1) * INDICES_PER_CELL)

    fun build(skirtDepth: Float): TerrainMeshParts {
        placeVertices()
        val kept = triangulate()
        val surfaceTriangles = tri.size / MESH_XYZ
        val skirt = if (skirtDepth > 0) skirt(kept, skirtDepth) else null
        val rim = skirt?.rim ?: ((0 until count).filter { moved[it] }.maxOfOrNull { pos[it * MESH_XYZ + 1] } ?: 0f)
        return TerrainMeshParts(
            positions = pos + (skirt?.positions ?: FloatArray(0)),
            normals = nrm + (skirt?.normals ?: FloatArray(0)),
            uvs = uv + (skirt?.uvs ?: FloatArray(0)),
            indices = tri.toIntArray(),
            surfaceTriangleCount = surfaceTriangles,
            skirtRingCount = skirt?.ringCount ?: 0,
            rimTop = rim,
        )
    }

    /** Surface normals from the height field: (-dh/dx, 1, -dh/dz), one-sided at the edges. */
    private fun gridNormals(): FloatArray {
        val out = FloatArray(count * MESH_XYZ)
        for (j in 0 until rows) {
            for (i in 0 until columns) {
                val left = heights[j * columns + max(i - 1, 0)]
                val right = heights[j * columns + min(i + 1, columns - 1)]
                val north = heights[max(j - 1, 0) * columns + i]
                val south = heights[min(j + 1, rows - 1) * columns + i]
                val spanX = (min(i + 1, columns - 1) - max(i - 1, 0)) * dx
                val spanZ = (min(j + 1, rows - 1) - max(j - 1, 0)) * dz
                normalizeInto(out, j * columns + i, -(right - left) / spanX, 1f, -(south - north) / spanZ)
            }
        }
        return out
    }

    private fun placeVertices() {
        val radius = transform.diskRadius
        for (j in 0 until rows) {
            val latitude = bounds.north - latSpan * j / (rows - 1)
            val v = frame.mercatorFraction(latitude, bounds.west).second
            for (i in 0 until columns) {
                val longitude = bounds.west + lonSpan * i / (columns - 1)
                val index = j * columns + i
                val p = transform.position(LatLon(latitude, longitude), grid.heights[index].toDouble())
                val distance = sqrt(p.x * p.x + p.z * p.z)
                if (distance > radius) {
                    // Outside the circle: onto it at the same angle, with the ground found there.
                    surfacePoint(index, p.x * radius / distance, p.z * radius / distance)
                    moved[index] = true
                } else {
                    pos[index * MESH_XYZ] = p.x
                    pos[index * MESH_XYZ + 1] = p.y
                    pos[index * MESH_XYZ + 2] = p.z
                    uv[index * 2] = i.toFloat() / (columns - 1)
                    uv[index * 2 + 1] = textureV(v)
                }
            }
        }
    }

    private fun textureV(v: Double): Float =
        if (SpatialTerrainGeometry.FLIP_TEXTURE_V) (1 - v).toFloat() else v.toFloat()

    /**
     * A point on the ground at a model x/z, written to vertex [index]: height and normal read bilinearly off the grid,
     * texture coordinate from its coordinate in the Mercator image.
     */
    private fun surfacePoint(index: Int, x: Float, z: Float) {
        val coordinate = transform.coordinate(x, z)
        val u = (coordinate.longitude - bounds.west) / lonSpan
        val v = (bounds.north - coordinate.latitude) / latSpan
        val gx = u.coerceIn(0.0, 1.0) * (columns - 1)
        val gy = v.coerceIn(0.0, 1.0) * (rows - 1)
        val x0 = min(gx.toInt(), columns - 2)
        val y0 = min(gy.toInt(), rows - 2)
        val tx = (gx - x0).toFloat()
        val ty = (gy - y0).toFloat()
        val i00 = y0 * columns + x0
        val i10 = i00 + 1
        val i01 = i00 + columns
        val i11 = i01 + 1
        val w00 = (1 - tx) * (1 - ty)
        val w10 = tx * (1 - ty)
        val w01 = (1 - tx) * ty
        val w11 = tx * ty
        val height = heights[i00] * w00 + heights[i10] * w10 + heights[i01] * w01 + heights[i11] * w11
        fun blend(axis: Int) = gridNormals[i00 * MESH_XYZ + axis] * w00 +
            gridNormals[i10 * MESH_XYZ + axis] * w10 +
            gridNormals[i01 * MESH_XYZ + axis] * w01 +
            gridNormals[i11 * MESH_XYZ + axis] * w11
        pos[index * MESH_XYZ] = x
        pos[index * MESH_XYZ + 1] = height
        pos[index * MESH_XYZ + 2] = z
        normalizeInto(nrm, index, blend(0), blend(1), blend(2))
        val mercatorV = frame.mercatorFraction(coordinate.latitude, coordinate.longitude).second
        uv[index * 2] = u.toFloat()
        uv[index * 2 + 1] = textureV(mercatorV)
    }

    /**
     * Two counter-clockwise (seen from above) triangles per cell. Triangles squeezed onto the edge (every corner moved)
     * or folded flat by the move are left out. Returns which were kept: [cell * 2] is a-c-b, [cell * 2 + 1] is b-c-d.
     */
    private fun triangulate(): BooleanArray {
        val minimumArea = dx * dz * MIN_TRIANGLE_AREA_SHARE
        val kept = BooleanArray((columns - 1) * (rows - 1) * 2)
        for (j in 0 until rows - 1) {
            for (i in 0 until columns - 1) {
                val a = j * columns + i
                val b = a + 1
                val c = a + columns
                val d = c + 1
                val cell = j * (columns - 1) + i
                kept[cell * 2] = addTriangle(a, c, b, minimumArea)
                kept[cell * 2 + 1] = addTriangle(b, c, d, minimumArea)
            }
        }
        return kept
    }

    private fun addTriangle(a: Int, b: Int, c: Int, minimumArea: Float): Boolean {
        val keep = !(moved[a] && moved[b] && moved[c]) && doubleArea(a, b, c) > minimumArea
        if (keep) {
            tri.add(a)
            tri.add(b)
            tri.add(c)
        }
        return keep
    }

    private fun doubleArea(a: Int, b: Int, c: Int): Float {
        val ax = pos[a * MESH_XYZ]
        val az = pos[a * MESH_XYZ + 2]
        return (pos[b * MESH_XYZ + 2] - az) * (pos[c * MESH_XYZ] - ax) -
            (pos[b * MESH_XYZ] - ax) * (pos[c * MESH_XYZ + 2] - az)
    }

    private class Skirt(
        val positions: FloatArray,
        val normals: FloatArray,
        val uvs: FloatArray,
        val ringCount: Int,
        val rim: Float,
    )

    private fun skirt(kept: BooleanArray, skirtDepth: Float): Skirt {
        val edges = boundaryEdges(kept)
        val ring = IntArray(count) { -1 }
        val ringVertices = ArrayList<Int>()
        for (v in edges) {
            if (ring[v] == -1) {
                ring[v] = ringVertices.size
                ringVertices.add(v)
            }
        }
        val n = ringVertices.size
        val positions = FloatArray(n * 2 * MESH_XYZ)
        val normals = FloatArray(n * 2 * MESH_XYZ)
        val uvs = FloatArray(n * 2 * 2)
        for (layer in 0..1) {
            for ((k, v) in ringVertices.withIndex()) {
                val o = layer * n + k
                val px = pos[v * MESH_XYZ]
                val pz = pos[v * MESH_XYZ + 2]
                normalizeInto(normals, o, px, 0f, pz)
                uvs[o * 2] = uv[v * 2]
                uvs[o * 2 + 1] = uv[v * 2 + 1]
                positions[o * MESH_XYZ] = px
                positions[o * MESH_XYZ + 1] = if (layer == 1) -skirtDepth else pos[v * MESH_XYZ + 1]
                positions[o * MESH_XYZ + 2] = pz
            }
        }
        for (e in 0 until edges.size / 2) {
            val pTop = count + ring[edges[e * 2]]
            val qTop = count + ring[edges[e * 2 + 1]]
            val pBelow = pTop + n
            val qBelow = qTop + n
            tri.addAll(listOf(qTop, pTop, qBelow, pTop, pBelow, qBelow))
        }
        val rim = ringVertices.maxOfOrNull { pos[it * MESH_XYZ + 1] } ?: 0f
        return Skirt(positions, normals, uvs, n, rim)
    }

    /** The surface's open edges, in the order their triangle lists them: counter-clockwise seen from above. */
    private fun boundaryEdges(kept: BooleanArray): List<Int> {
        fun isKept(i: Int, j: Int, second: Int): Boolean =
            i >= 0 && j >= 0 && i < columns - 1 && j < rows - 1 && kept[(j * (columns - 1) + i) * 2 + second]
        val edges = ArrayList<Int>()
        fun edge(p: Int, q: Int, open: Boolean) {
            if (!open) return
            edges.add(p)
            edges.add(q)
        }
        for (j in 0 until rows - 1) {
            for (i in 0 until columns - 1) {
                val a = j * columns + i
                val b = a + 1
                val c = a + columns
                val d = c + 1
                if (isKept(i, j, 0)) {
                    edge(a, c, !isKept(i - 1, j, 1))
                    edge(c, b, !isKept(i, j, 1))
                    edge(b, a, !isKept(i, j - 1, 1))
                }
                if (isKept(i, j, 1)) {
                    edge(b, c, !isKept(i, j, 0))
                    edge(c, d, !isKept(i, j + 1, 0))
                    edge(d, b, !isKept(i + 1, j, 0))
                }
            }
        }
        return edges
    }
}

private fun normalizeInto(buffer: FloatArray, index: Int, x: Float, y: Float, z: Float) {
    val length = sqrt(x * x + y * y + z * z).takeIf { it > 0f } ?: 1f
    buffer[index * MESH_XYZ] = x / length
    buffer[index * MESH_XYZ + 1] = y / length
    buffer[index * MESH_XYZ + 2] = z / length
}
