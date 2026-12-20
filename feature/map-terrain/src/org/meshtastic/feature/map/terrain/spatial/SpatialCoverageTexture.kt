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

import org.meshtastic.core.common.util.Geodesy
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A coverage drape image: `0xAARRGGBB` pixels with straight alpha, row-major from the north-west corner. It is laid out
 * like the terrain's map image, so an overlay mesh can wear it with the terrain's own texture coordinates.
 */
class SpatialCoverageImage(val width: Int, val height: Int, val argb: IntArray)

/** What the table drapes: the image and the legend for the estimates in it. */
class SpatialCoverageDrape(val image: SpatialCoverageImage, val legend: List<SpatialCoverageLegendEntry>)

/** Draws estimates into a [SpatialCoverageImage]. */
object SpatialCoverageTexture {
    /**
     * The "no signal" shade over the computed range, under the bands. Ground the planner found no signal for shows
     * through as this dark tint, so a ridge reads as a hole in the color.
     */
    const val SHADOW_ARGB = 0x73000000

    /** How much darker the outline of the weakest band is than its fill. */
    const val OUTLINE_SHADE = 0.6

    /** Where a coordinate lands in an image of [frame]'s box, x from the west edge and y from the north edge. */
    fun canvasPoint(coordinate: LatLon, frame: SpatialFrame, width: Int, height: Int): Pair<Double, Double> {
        val (u, v) = frame.mercatorFraction(coordinate.latitude, coordinate.longitude)
        return u * width to v * height
    }

    /** A closed ring [radiusMeters] around [center], flat-earth in the same frame the model uses. */
    fun rangeRing(center: LatLon, radiusMeters: Double, segments: Int = RING_SEGMENTS): List<LatLon> {
        val metersPerDegreeLongitude = Geodesy.METERS_PER_DEGREE_LATITUDE * cos(center.latitude * PI / HALF_TURN)
        return (0..segments).map { index ->
            val angle = (index % segments).toDouble() / segments * 2 * PI
            LatLon(
                latitude = center.latitude + radiusMeters * sin(angle) / Geodesy.METERS_PER_DEGREE_LATITUDE,
                longitude = center.longitude + radiusMeters * cos(angle) / metersPerDegreeLongitude,
            )
        }
    }

    /**
     * The drape image: transparent except where an estimate reaches. Older estimates first, so the newest is on top
     * where two overlap. Null when there is nothing to draw.
     */
    fun render(
        estimates: List<SpatialCoverageEstimate>,
        frame: SpatialFrame,
        width: Int,
        height: Int,
    ): SpatialCoverageImage? {
        if (estimates.isEmpty() || width <= 0 || height <= 0) return null
        val canvas = CoverageCanvas(frame, width, height)
        for (estimate in estimates.sortedBy { it.createdMillis }) {
            val range = estimate.rangeMeters
            if (range != null && range > 0) {
                canvas.fill(listOf(SpatialCoveragePolygon(rangeRing(estimate.transmitter, range))), SHADOW_ARGB)
            }
            // Weakest first, so each stronger band paints over the one below it, nested or not.
            for (band in estimate.bands) canvas.fill(band.polygons, OPAQUE or band.rgb)
            estimate.bands.firstOrNull()?.let { weakest -> canvas.outline(weakest.polygons, shaded(weakest.rgb)) }
        }
        return SpatialCoverageImage(width, height, canvas.pixels)
    }

    /**
     * The drape for [frame]'s box under [mode], or null when no estimate shows there. Pass the terrain map image's
     * pixel size so the drape is as sharp as the ground under it.
     */
    fun drape(
        all: List<SpatialCoverageEstimate>,
        mode: SpatialCoverageMode,
        selected: Int?,
        frame: SpatialFrame,
        width: Int,
        height: Int,
    ): SpatialCoverageDrape? {
        val visible = SpatialCoverageVisibility.visible(all, mode, selected, frame.bounds)
        val image = render(visible, frame, width, height) ?: return null
        return SpatialCoverageDrape(image, SpatialCoverageLegend.entries(visible))
    }

    private fun shaded(rgb: Int): Int {
        fun channel(shift: Int) = (((rgb shr shift) and CHANNEL_MAX) * OUTLINE_SHADE).roundToInt() shl shift
        return OPAQUE or channel(RED_SHIFT) or channel(GREEN_SHIFT) or channel(0)
    }

    private const val RING_SEGMENTS = 128
    private const val HALF_TURN = 180
}

private class CanvasPoint(val x: Double, val y: Double)

/** A software canvas: even-odd polygon fills sampled at pixel centers, and square-stamped lines. */
private class CoverageCanvas(private val frame: SpatialFrame, private val width: Int, private val height: Int) {
    val pixels = IntArray(width * height)

    private fun point(coordinate: LatLon): CanvasPoint {
        val (x, y) = SpatialCoverageTexture.canvasPoint(coordinate, frame, width, height)
        return CanvasPoint(x, y)
    }

    /** Each polygon on its own with the even-odd rule, so its holes stay open. */
    fun fill(polygons: List<SpatialCoveragePolygon>, color: Int) {
        for (polygon in polygons) {
            val rings = (listOf(polygon.outer) + polygon.holes).filter { it.size >= MIN_RING }.map { it.map(::point) }
            if (rings.isEmpty()) continue
            val top = rings.minOf { ring -> ring.minOf { it.y } }
            val bottom = rings.maxOf { ring -> ring.maxOf { it.y } }
            val firstRow = max(ceil(top - PIXEL_CENTER).toInt(), 0)
            val lastRow = min(ceil(bottom - PIXEL_CENTER).toInt() - 1, height - 1)
            for (row in firstRow..lastRow) fillRow(rings, row, color)
        }
    }

    private fun fillRow(rings: List<List<CanvasPoint>>, row: Int, color: Int) {
        val y = row + PIXEL_CENTER
        val crossings = mutableListOf<Double>()
        for (ring in rings) {
            for (index in ring.indices) {
                val a = ring[index]
                val b = ring[(index + 1) % ring.size]
                if ((a.y <= y) != (b.y <= y)) crossings += a.x + (y - a.y) / (b.y - a.y) * (b.x - a.x)
            }
        }
        crossings.sort()
        for (pair in 0 until crossings.size / 2) {
            val from = max(ceil(crossings[pair * 2] - PIXEL_CENTER).toInt(), 0)
            val until = min(ceil(crossings[pair * 2 + 1] - PIXEL_CENTER).toInt(), width)
            for (column in from until until) paint(row * width + column, color)
        }
    }

    /** Strokes each polygon's outer ring, a pixel wide per [REFERENCE_SIZE] pixels of image. */
    fun outline(polygons: List<SpatialCoveragePolygon>, color: Int) {
        val thickness = max(1, (max(width, height) / REFERENCE_SIZE).roundToInt())
        for (polygon in polygons) {
            if (polygon.outer.size < MIN_RING) continue
            val ring = polygon.outer.map(::point)
            for (index in ring.indices) line(ring[index], ring[(index + 1) % ring.size], thickness, color)
        }
    }

    private fun line(a: CanvasPoint, b: CanvasPoint, thickness: Int, color: Int) {
        val steps = max(1, ceil(max(abs(b.x - a.x), abs(b.y - a.y)) * 2).toInt())
        val inset = (thickness - 1) / 2.0
        for (step in 0..steps) {
            val t = step.toDouble() / steps
            val left = floor(a.x + (b.x - a.x) * t - inset).toInt()
            val top = floor(a.y + (b.y - a.y) * t - inset).toInt()
            for (row in max(top, 0) until min(top + thickness, height)) {
                for (column in max(left, 0) until min(left + thickness, width)) pixels[row * width + column] = color
            }
        }
    }

    /** Source-over with straight alpha. */
    private fun paint(index: Int, color: Int) {
        val alpha = color ushr ALPHA_SHIFT
        if (alpha == CHANNEL_MAX) {
            pixels[index] = color
            return
        }
        val under = pixels[index]
        val underWeight = (under ushr ALPHA_SHIFT) * (CHANNEL_MAX - alpha)
        val total = alpha * CHANNEL_MAX + underWeight
        if (total == 0) return
        fun channel(shift: Int): Int {
            val over = ((color shr shift) and CHANNEL_MAX) * alpha * CHANNEL_MAX
            return (over + ((under shr shift) and CHANNEL_MAX) * underWeight + total / 2) / total shl shift
        }
        val outAlpha = (total + CHANNEL_MAX / 2) / CHANNEL_MAX
        pixels[index] = (outAlpha shl ALPHA_SHIFT) or channel(RED_SHIFT) or channel(GREEN_SHIFT) or channel(0)
    }

    private companion object {
        const val MIN_RING = 3
        const val PIXEL_CENTER = 0.5
        const val REFERENCE_SIZE = 1024.0
    }
}

private const val OPAQUE = 0xFF shl 24
private const val ALPHA_SHIFT = 24
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val CHANNEL_MAX = 0xFF
