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

/**
 * Scales the local meters frame into the model: the box fits a footprint of about a meter and relief is exaggerated so
 * a tabletop model still reads as hills.
 */
class SpatialModelTransform(
    val frame: SpatialFrame,
    /** Meters above sea level that sit at y = 0. */
    val baseElevation: Double,
    maxElevation: Double,
    verticalExaggeration: Double = DEFAULT_EXAGGERATION,
    modelSize: Vec3 = DEFAULT_MODEL_SIZE,
) {
    /** Model units per ground meter. */
    val scale: Double

    /** Effective exaggeration after capping to the model height. */
    val verticalExaggeration: Double

    /** x and z extents of the ground in model units. */
    val footprint: Vec2

    init {
        val width = max(frame.widthMeters, 1.0)
        val depth = max(frame.depthMeters, 1.0)
        scale = min(modelSize.x / width, modelSize.z / depth)
        val relief = max(maxElevation - baseElevation, 0.0) * scale
        val cap = if (relief > 0) modelSize.y / relief else verticalExaggeration
        this.verticalExaggeration = max(min(verticalExaggeration, cap), MIN_EXAGGERATION)
        footprint = Vec2((width * scale).toFloat(), (depth * scale).toFloat())
    }

    /** Radius of the round map, the circle inscribed in the footprint, in model units. */
    val diskRadius: Float
        get() = min(footprint.x, footprint.y) / 2

    fun height(altitude: Double): Float = ((altitude - baseElevation) * verticalExaggeration * scale).toFloat()

    fun altitude(height: Float): Double = height / (verticalExaggeration * scale) + baseElevation

    fun position(coordinate: LatLon, altitude: Double): Vec3 {
        val meters = frame.localPosition(coordinate, 0.0)
        return Vec3((meters.x * scale).toFloat(), height(altitude), (meters.z * scale).toFloat())
    }

    fun coordinate(x: Float, z: Float): LatLon = frame.coordinate((x / scale).toFloat(), (z / scale).toFloat())

    private companion object {
        const val DEFAULT_EXAGGERATION = 1.5
        const val MIN_EXAGGERATION = 0.01
        val DEFAULT_MODEL_SIZE = Vec3(1f, 0.3f, 1f)
    }
}

/** The buffers of a mesh drawn over the terrain. Positions and normals are xyz triples, uvs are uv pairs. */
class SpatialOverlayMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
)

/**
 * The terrain mesh plus the height field it was built from, in model units. The mesh is a disk inscribed in the box: a
 * regular grid with the vertices outside the circle moved onto it, and a round skirt below the edge so the model reads
 * as a solid table. Buffers are flat: [positions] and [normals] hold xyz triples, [textureCoordinates] uv pairs.
 */
class SpatialTerrainGeometry(
    source: SpatialHeightGrid,
    val transform: SpatialModelTransform,
    skirtDepth: Float = DEFAULT_SKIRT_DEPTH,
) {
    val columns: Int
    val rows: Int

    /** Row-major ground heights in model units (y). */
    val groundHeights: FloatArray
    val covered: BooleanArray
    val hasAnyTerrain: Boolean
    val positions: FloatArray
    val normals: FloatArray
    val textureCoordinates: FloatArray
    val indices: IntArray
    val surfaceTriangleCount: Int

    /** Vertices on the top of the skirt, copies of the surface's edge; the same number again sit below them. */
    val skirtRingCount: Int

    /** Height of the highest point on the map's edge, in model units, so the bezel can stand above it. */
    val rimTop: Float

    init {
        val grid = source.upsampled(MINIMUM_GRID_SIZE)
        columns = grid.columns
        rows = grid.rows
        covered = grid.covered
        hasAnyTerrain = grid.hasAnyTerrain
        val builder = TerrainMeshBuilder(grid, transform)
        val parts = builder.build(skirtDepth)
        groundHeights = builder.heights
        surfaceTriangleCount = parts.surfaceTriangleCount
        skirtRingCount = parts.skirtRingCount
        rimTop = parts.rimTop
        positions = parts.positions
        normals = parts.normals
        textureCoordinates = parts.uvs
        indices = parts.indices
    }

    /** Ground height (model units) under a coordinate, clamped to the box. */
    fun groundHeight(coordinate: LatLon): Float {
        val bounds = transform.frame.bounds
        val u = (coordinate.longitude - bounds.west) / (bounds.east - bounds.west)
        val v = (bounds.north - coordinate.latitude) / (bounds.north - bounds.south)
        return SpatialHeightGrid(columns, rows, groundHeights, covered, 0f, 0f).height(u, v)
    }

    /** Where to put something that sits on the ground at a coordinate. */
    fun surfacePosition(coordinate: LatLon, clearance: Float = 0f): Vec3 {
        val p = transform.position(coordinate, transform.baseElevation)
        return Vec3(p.x, groundHeight(coordinate) + clearance, p.z)
    }

    /**
     * The top surface alone, raised by [lift], for an overlay drawn over the terrain with the same texture coordinates.
     * The skirt's vertices and triangles come after the surface's, so the first `columns * rows` vertices and
     * [surfaceTriangleCount] triangles are the surface.
     */
    fun overlaySurface(lift: Float = OVERLAY_LIFT): SpatialOverlayMesh {
        val count = columns * rows
        val lifted = positions.copyOf(count * MESH_XYZ)
        for (i in 0 until count) lifted[i * MESH_XYZ + 1] += lift
        return SpatialOverlayMesh(
            lifted,
            normals.copyOf(count * MESH_XYZ),
            textureCoordinates.copyOf(count * 2),
            indices.copyOf(surfaceTriangleCount * MESH_XYZ),
        )
    }

    companion object {
        /** The north edge is v = 1 for renderers that sample textures with v = 0 at the bottom of the image. */
        const val FLIP_TEXTURE_V = true

        /** Coarser grids are resampled to this many vertices across, so the edge still has enough to look round. */
        const val MINIMUM_GRID_SIZE = 97

        /** How far the skirt hangs below y = 0, in model units. */
        const val DEFAULT_SKIRT_DEPTH = 0.02f

        /** How far an overlay floats over the ground, in model units: a couple of millimeters on the table. */
        const val OVERLAY_LIFT = 0.003f

        /** How far the rain clouds' lowest sheet floats over the ground: clear of the shadow and the coverage. */
        const val CLOUD_LIFT = 0.01f

    }
}
