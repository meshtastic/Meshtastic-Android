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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.PlaceKind
import org.meshtastic.feature.map.terrain.spatial.PlaceLabel
import org.meshtastic.feature.map.terrain.spatial.PlaceStyle
import org.meshtastic.feature.map.terrain.spatial.PlacedLabel
import org.meshtastic.feature.map.terrain.spatial.SpatialPlaceLabels
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.Vec2
import java.io.ByteArrayOutputStream
import kotlin.math.ceil

/**
 * Where the terrain map gets its place names.
 *
 * @param attribution plain text, shown while names are up
 * @param available whether there are any to offer, asked each time the map opens
 * @param labels the names in a box, in any order
 */
class TerrainPlaceSource(
    val attribution: String,
    val available: suspend () -> Boolean,
    val labels: suspend (GeoBounds) -> List<PlaceLabel>,
)

/** The place names of one ground build: flat quads over the terrain and the image they are cut from, as PNG. */
internal class PlacesLayer(val mesh: TerrainMeshData, val image: ByteArray)

/** A name's cell in the image, in pixels. */
internal data class AtlasCell(val left: Int, val top: Int, val width: Int, val height: Int)

/** Place names printed flat on the terrain, north up, as one mesh built with the ground. */
internal object TerrainPlaces {
    /** Above the contour lines, so a name is not struck through. */
    const val LIFT = 0.0014f

    const val ATLAS_WIDTH = 1024

    /** Image pixels to the canvas point. */
    const val PIXELS_PER_POINT = 3f

    /** Room round each name in the image for its outline, in points: less than the layout's padding. */
    private const val MARGIN_POINTS = 2f

    /** The outline's width as a share of the text size. */
    private const val HALO_SHARE = 0.18f
    private const val HALO = 0xFF141414.toInt()
    private const val TEXT = 0xFFE6E6E6.toInt()
    private const val QUIET_TEXT = 0xFFA8A8A8.toInt()
    private const val WATER_TEXT = 0xFF8CB3E6.toInt()

    /** The names that fit on [geometry]'s table, drawn and laid on the ground. Null with none to print. */
    fun layer(labels: List<PlaceLabel>, geometry: SpatialTerrainGeometry): PlacesLayer? {
        val transform = geometry.transform
        val pointsPerUnit = SpatialPlaceLabels.CANVAS_POINTS / (2 * transform.diskRadius)
        val widest = ATLAS_WIDTH / PIXELS_PER_POINT - 2 * MARGIN_POINTS
        val placed =
            SpatialPlaceLabels.place(
                labels = labels,
                zoom = SpatialPlaceLabels.styleZoom(transform.frame.bounds),
                radius = SpatialPlaceLabels.CANVAS_POINTS / 2,
                point = {
                    val p = transform.position(it, transform.baseElevation)
                    Vec2(p.x * pointsPerUnit, p.z * pointsPerUnit)
                },
                measure = { text, style ->
                    val paint = paint(style)
                    Vec2(
                        paint.measureText(text) / PIXELS_PER_POINT,
                        (paint.descent() - paint.ascent()) / PIXELS_PER_POINT,
                    )
                },
                maxWidth = widest,
            )
        if (placed.isEmpty()) return null
        val margin = (MARGIN_POINTS * PIXELS_PER_POINT).toInt()
        val sizes = placed.map {
            ceil(it.width * PIXELS_PER_POINT).toInt() + 2 * margin to
                ceil(it.height * PIXELS_PER_POINT).toInt() + 2 * margin
        }
        val cells = shelves(sizes, ATLAS_WIDTH)
        val height = cells.maxOf { it.top + it.height }
        return PlacesLayer(
            mesh = meshData(placed, cells, height, geometry),
            image = draw(placed, cells, height, margin),
        )
    }

    /** Cells of the given sizes packed left to right in rows of [width], each row as tall as its tallest cell. */
    fun shelves(sizes: List<Pair<Int, Int>>, width: Int): List<AtlasCell> {
        var left = 0
        var top = 0
        var rowHeight = 0
        return sizes.map { (w, h) ->
            if (left > 0 && left + w > width) {
                top += rowHeight
                left = 0
                rowHeight = 0
            }
            AtlasCell(left, top, w, h).also {
                left += w
                rowHeight = maxOf(rowHeight, h)
            }
        }
    }

    /**
     * One level quad a name, the size of its cell at [PIXELS_PER_POINT], at the highest ground under it so a slope does
     * not cut through the text. The top of the text is north.
     */
    fun meshData(
        placed: List<PlacedLabel>,
        cells: List<AtlasCell>,
        atlasHeight: Int,
        geometry: SpatialTerrainGeometry,
    ): TerrainMeshData {
        val transform = geometry.transform
        val pointsPerUnit = SpatialPlaceLabels.CANVAS_POINTS / (2 * transform.diskRadius)
        val pixelsPerUnit = pointsPerUnit * PIXELS_PER_POINT
        val count = placed.size
        val positions = FloatArray(count * QUAD_VECTOR_FLOATS)
        val normals = FloatArray(count * QUAD_VECTOR_FLOATS)
        val uvs = FloatArray(count * QUAD_UV_FLOATS)
        val indices = IntArray(count * QUAD_INDEX_COUNT)
        placed.forEachIndexed { i, label ->
            val cell = cells[i]
            val x = label.centerX / pointsPerUnit
            val z = label.centerY / pointsPerUnit
            val halfWidth = cell.width / pixelsPerUnit / 2
            val halfDepth = cell.height / pixelsPerUnit / 2
            // South-west, south-east, north-east, north-west: counterclockwise from above, so the quad faces up.
            val corners =
                listOf(
                    Vec2(x - halfWidth, z + halfDepth),
                    Vec2(x + halfWidth, z + halfDepth),
                    Vec2(x + halfWidth, z - halfDepth),
                    Vec2(x - halfWidth, z - halfDepth),
                )
            val ground = (corners + Vec2(x, z)).maxOf { geometry.groundHeight(transform.coordinate(it.x, it.y)) }
            val u0 = cell.left.toFloat() / ATLAS_WIDTH
            val u1 = (cell.left + cell.width).toFloat() / ATLAS_WIDTH
            // An image's first row is the top.
            val v0 = cell.top.toFloat() / atlasHeight
            val v1 = (cell.top + cell.height).toFloat() / atlasHeight
            val cornerUvs = floatArrayOf(u0, v1, u1, v1, u1, v0, u0, v0)
            corners.forEachIndexed { k, corner ->
                val v = i * QUAD_CORNERS + k
                positions[v * VECTOR_COMPONENTS] = corner.x
                positions[v * VECTOR_COMPONENTS + 1] = ground + LIFT
                positions[v * VECTOR_COMPONENTS + 2] = corner.y
                normals[v * VECTOR_COMPONENTS + 1] = 1f
                uvs[v * 2] = cornerUvs[k * 2]
                uvs[v * 2 + 1] = cornerUvs[k * 2 + 1]
            }
            intArrayOf(0, 1, 2, 0, 2, QUAD_LAST_CORNER).forEachIndexed { k, corner ->
                indices[i * QUAD_INDEX_COUNT + k] = i * QUAD_CORNERS + corner
            }
        }
        return TerrainMeshData(positions, normals, FloatArray(count * QUAD_COLOR_FLOATS) { 1f }, indices, uvs)
    }

    /** Light text with a dark outline, which reads over imagery and over the elevation colors alike. */
    private fun draw(placed: List<PlacedLabel>, cells: List<AtlasCell>, height: Int, margin: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(ATLAS_WIDTH, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        placed.forEachIndexed { i, label ->
            val cell = cells[i]
            val text = paint(SpatialPlaceLabels.style(label.label.kind))
            val halo =
                Paint(text).apply {
                    style = Paint.Style.STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeWidth = textSize * HALO_SHARE
                    color = HALO
                }
            text.color = color(label.label.kind)
            val x = (cell.left + margin).toFloat()
            val baseline = cell.top + margin - text.ascent()
            canvas.drawText(label.text, x, baseline, halo)
            canvas.drawText(label.text, x, baseline, text)
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun paint(style: PlaceStyle): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = style.sizePoints * PIXELS_PER_POINT
        letterSpacing = style.kernPoints / style.sizePoints
        typeface =
            when {
                style.italic -> Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
                style.weight >= BOLD_FROM -> Typeface.DEFAULT_BOLD
                style.weight >= MEDIUM_FROM -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
                else -> Typeface.DEFAULT
            }
    }

    private fun color(kind: PlaceKind): Int = when (kind) {
        PlaceKind.Water -> WATER_TEXT

        PlaceKind.Region,
        PlaceKind.Suburb,
        PlaceKind.Neighborhood,
        -> QUIET_TEXT

        else -> TEXT
    }

    private const val BOLD_FROM = 600
    private const val MEDIUM_FROM = 500
}

private const val QUAD_CORNERS = 4
private const val QUAD_LAST_CORNER = 3
private const val VECTOR_COMPONENTS = 3
private const val QUAD_VECTOR_FLOATS = 12
private const val QUAD_UV_FLOATS = 8
private const val QUAD_COLOR_FLOATS = 16
private const val QUAD_INDEX_COUNT = 6
private const val PNG_QUALITY = 100
