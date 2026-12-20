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

import org.meshtastic.feature.map.terrain.cinema.CityBuilding
import org.meshtastic.feature.map.terrain.cinema.Meters
import org.meshtastic.feature.map.terrain.spatial.Vec2

/**
 * The city round a rooftop as one mesh in the room's meters: x east, y up from the seated eye, z south, origin at the
 * eye. Each wall is cut into its [CityBuilding.walls] grid so no flat piece cuts inside the room's sphere.
 */
internal object RooftopCityMesh {
    private val WALLS = Rgb(0.6f, 0.61f, 0.63f)

    /** Null with no buildings to draw. */
    fun meshData(buildings: List<CityBuilding>, eyeMeters: Double): TerrainMeshData? {
        val acc = MeshAccumulator()
        for (building in buildings) {
            val bottom = (building.bottomMeters - eyeMeters).toFloat()
            val top = (building.topMeters - eyeMeters).toFloat()
            acc.roof(building.outline, top)
            for (i in building.outline.indices) {
                val p = building.outline[i]
                val q = building.outline[(i + 1) % building.outline.size]
                acc.wall(
                    p,
                    q,
                    bottom,
                    top,
                    building.walls.getOrNull(i)?.across ?: 1,
                    building.walls.getOrNull(i)?.up ?: 1,
                )
            }
        }
        return acc.build().takeIf { it.vertexCount > 0 }
    }

    private fun MeshAccumulator.roof(outline: List<Meters>, top: Float) {
        // Counterclockwise east-north runs clockwise in x-z; reversed it is the order triangulate expects.
        val corners = outline.reversed().map { Vec2(it.east.toFloat(), -it.north.toFloat()) }
        val roof = TerrainBuildings.triangulate(corners)
        val turned =
            IntArray(roof.size) {
                val corner = it % TRIANGLE
                roof[it - corner + if (corner == 0) 0 else TRIANGLE - corner]
            }
        face(corners.map { floatArrayOf(it.x, top, it.y) }, turned, 0f, 1f, 0f, WALLS.scaled(bakedLight(0f, 1f, 0f)))
    }

    /** The wall from [p] to [q] of a counterclockwise outline, facing out to the right of its direction. */
    private fun MeshAccumulator.wall(p: Meters, q: Meters, bottom: Float, top: Float, across: Int, up: Int) {
        val length = (q - p).length
        if (length == 0.0) return
        val nx = ((q.north - p.north) / length).toFloat()
        val nz = ((q.east - p.east) / length).toFloat()
        val color = WALLS.scaled(bakedLight(nx, 0f, nz))
        fun at(t: Float, y: Float): FloatArray {
            val e = p.east + (q.east - p.east) * t
            val n = p.north + (q.north - p.north) * t
            return floatArrayOf(e.toFloat(), y, -n.toFloat())
        }
        for (i in 0 until across) {
            val t0 = i.toFloat() / across
            val t1 = (i + 1).toFloat() / across
            for (j in 0 until up) {
                val y0 = bottom + (top - bottom) * j / up
                val y1 = bottom + (top - bottom) * (j + 1) / up
                quad(listOf(at(t0, y0), at(t1, y0), at(t1, y1), at(t0, y1)), nx, 0f, nz, color)
            }
        }
    }
}

private const val TRIANGLE = 3
