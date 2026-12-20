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
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.XYZ
import org.meshtastic.feature.map.terrain.spatial.Vec2
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** An index line seen from above, x east and y south: the elevation it follows and its points in order. */
internal class ContourLine(val elevationMeters: Double, val points: List<Vec2>)

/**
 * The sizes elevation labels are set by, in the units of the lines: the text's [height] and the width of one of its
 * characters, the clear space each side of a label in its line, the distance along a line between its labels, and the
 * least distance between any two labels.
 */
internal class ContourLabelMetrics(
    val height: Float,
    val charWidth: Float,
    val gap: Float,
    val spacing: Float,
    val clearance: Float,
) {
    companion object {
        /** For a round table of [diskRadius]: a printed map's proportions, the numbers small beside the ground. */
        fun forTable(diskRadius: Float, grow: Float = 1f): ContourLabelMetrics {
            val unit = 2 * diskRadius / LabelLayout.TABLE_UNITS
            return ContourLabelMetrics(
                LabelLayout.HEIGHT * unit * grow,
                LabelLayout.CHAR_WIDTH * unit * grow,
                LabelLayout.GAP * unit,
                LabelLayout.SPACING * unit,
                LabelLayout.CLEARANCE * unit * grow,
            )
        }

        /**
         * How much to grow the labels of a table [tableMeters] across, seen from [viewingMeters], so they follow the
         * user's [fontScale] and never read below 14 dp: the factor [forTable] takes.
         */
        fun grow(tableMeters: Float, viewingMeters: Float, fontScale: Float): Float {
            val glyph = forTable(1f).height / 2 * tableMeters * ContourLabelImage.TEXT_SHARE
            return labelScale(glyph, viewingMeters, fontScale)
        }
    }
}

/**
 * An elevation set in its line, seen from above: [center] on the line, the unit direction [along] it the text reads in,
 * and the text's size.
 */
internal class ContourLabel(
    val text: String,
    val center: Vec2,
    val along: Vec2,
    val width: Float,
    val height: Float,
    private val margin: Float,
) {
    /** The way the top of the text points: north for text that reads east. */
    val up: Vec2
        get() = Vec2(along.y, -along.x)

    // How far the box and its clear space reach from the center east and west, and north and south.
    private val reachX = abs(along.x) * (width / 2 + margin) + abs(along.y) * (height / 2 + margin)
    private val reachY = abs(along.y) * (width / 2 + margin) + abs(along.x) * (height / 2 + margin)

    /** The point [s] half widths along the text from its center and [t] half heights up. */
    fun point(s: Float, t: Float): Vec2 = Vec2(
        center.x + s * along.x * width / 2 + t * up.x * height / 2,
        center.y + s * along.y * width / 2 + t * up.y * height / 2,
    )

    /** The corners of the text's box: bottom left, bottom right, top right, top left. */
    fun corners(): List<Vec2> = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (s, t) -> point(s, t) }

    /**
     * The part of the straight run from [a] to [b] inside the label's box and the clear space round it, as fractions of
     * the way from [a]; null when the run misses it.
     */
    fun gap(a: Vec2, b: Vec2): ClosedFloatingPointRange<Float>? = if (wideOf(a, b)) null else clip(a, b)

    /** Whether the run from [a] to [b] lies wholly east, west, north or south of the box and its clear space. */
    private fun wideOf(a: Vec2, b: Vec2): Boolean = max(a.x, b.x) < center.x - reachX ||
        min(a.x, b.x) > center.x + reachX ||
        max(a.y, b.y) < center.y - reachY ||
        min(a.y, b.y) > center.y + reachY

    private fun clip(a: Vec2, b: Vec2): ClosedFloatingPointRange<Float>? {
        var enter = 0f
        var exit = 1f
        for ((axis, half) in listOf(along to width / 2 + margin, up to height / 2 + margin)) {
            val from = (a.x - center.x) * axis.x + (a.y - center.y) * axis.y
            val run = (b.x - a.x) * axis.x + (b.y - a.y) * axis.y
            if (abs(run) < TINY) {
                if (abs(from) > half) return null
                continue
            }
            val one = (-half - from) / run
            val other = (half - from) / run
            enter = max(enter, min(one, other))
            exit = min(exit, max(one, other))
        }
        return if (enter < exit) enter..exit else null
    }

    private companion object {
        const val TINY = 1e-9f
    }
}

/** Elevations for the index lines, set along the line now and then as a printed topographic map does. */
internal object ContourLabels {
    /** The most labels on the table, so the map stays a map and not a page of numbers. */
    const val MAX_LABELS = 24

    /** A straight run under a label is at least this share of the label's length along the line. */
    private const val STRAIGHT_SHARE = 0.8f

    /** A candidate spot every this share of the spacing. */
    private const val CANDIDATE_SHARE = 0.25f

    /** A label runs close to north and south when it goes east or west less than this share of its length. */
    private const val NORTH_SOUTH_SHARE = 0.2f
    private const val FOOT_METERS = 0.3048

    /** The number set in an index line: round meters or feet, as the lines are spaced, with no unit and no grouping. */
    fun text(elevationMeters: Double, units: ContourUnits): String {
        val value = if (units == ContourUnits.Metric) elevationMeters else elevationMeters / FOOT_METERS
        return NumberFormatter.formatInvariant(value, 0)
    }

    /**
     * Where the elevations go: on the longest lines first, where a line runs nearly straight for the length of its
     * number, a spacing apart along a line and a clearance from every other label, wholly within [reach] of the middle.
     */
    fun place(
        lines: List<ContourLine>,
        units: ContourUnits,
        metrics: ContourLabelMetrics,
        reach: Float,
    ): List<ContourLabel> {
        val placed = ArrayList<ContourLabel>()
        val taken = ArrayList<Box>()
        val tracks =
            lines.filter { it.points.size >= 2 }.map { it to Track(it.points) }.sortedByDescending { it.second.length }
        for ((line, track) in tracks) {
            if (placed.size >= MAX_LABELS) break
            val text = text(line.elevationMeters, units)
            val width = text.length * metrics.charWidth
            val half = width / 2 + metrics.gap
            var last = Float.NEGATIVE_INFINITY
            var along = max(half, min(track.length / 2, metrics.spacing / 2))
            // A placed label puts the next one a whole spacing on.
            while (along <= track.length - half && placed.size < MAX_LABELS) {
                val label =
                    track
                        .takeIf { along - last >= metrics.spacing }
                        ?.label(text, along, width, metrics)
                        ?.takeIf { fits(it, reach) }
                val box = label?.let { Box(it.corners()).grown(metrics.clearance / 2) }
                if (label != null && box != null && taken.none { it.meets(box) }) {
                    placed += label
                    taken += box
                    last = along
                }
                along += metrics.spacing * CANDIDATE_SHARE
            }
        }
        return placed
    }

    private fun fits(label: ContourLabel, reach: Float) = label.corners().all { hypot(it.x, it.y) <= reach }

    /** The label at [along] the track, null where the line bends too much under it to carry a number. */
    private fun Track.label(text: String, along: Float, width: Float, metrics: ContourLabelMetrics): ContourLabel? {
        val half = width / 2 + metrics.gap
        val start = at(along - half)
        val end = at(along + half)
        val chord = hypot(end.x - start.x, end.y - start.y)
        if (
            chord < STRAIGHT_SHARE * 2 * half ||
            stray(along - half, along + half) > metrics.height / LabelLayout.MAX_STRAY_SHARE
        ) {
            return null
        }
        // Read from the table's south edge before it turns: west to east, or south to north on a line close to
        // north and south, so neighboring lines there read the same way.
        val dx = end.x - start.x
        val dy = end.y - start.y
        val backward = if (abs(dx) < NORTH_SOUTH_SHARE * chord) dy > 0 else dx < 0
        val sign = if (backward) -1 else 1
        val direction = Vec2(sign * dx / chord, sign * dy / chord)
        return ContourLabel(text, at(along), direction, width, metrics.height, metrics.gap)
    }

    /** A line with the distance along it to each of its points. */
    private class Track(private val points: List<Vec2>) {
        private val lengths =
            points.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) }.runningFold(0f) { sum, step -> sum + step }
        val length: Float = lengths.last()

        fun at(distance: Float): Vec2 {
            val after = lengths.indexOfFirst { it >= distance }
            if (after <= 0) return if (after == 0) points.first() else points.last()
            val span = lengths[after] - lengths[after - 1]
            val t = if (span > 0) (distance - lengths[after - 1]) / span else 0f
            val a = points[after - 1]
            val b = points[after]
            return Vec2(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        }

        /** The farthest the line's points between two distances along it lie from the straight run between them. */
        fun stray(from: Float, to: Float): Float {
            val start = at(from)
            val end = at(to)
            val chord = hypot(end.x - start.x, end.y - start.y)
            if (chord <= 0) return Float.POSITIVE_INFINITY
            return points.indices
                .filter { lengths[it] > from && lengths[it] < to }
                .maxOfOrNull {
                    abs((end.x - start.x) * (start.y - points[it].y) - (start.x - points[it].x) * (end.y - start.y)) /
                        chord
                } ?: 0f
        }
    }

    /** A box square to the axes. */
    private class Box(val minX: Float, val minY: Float, val maxX: Float, val maxY: Float) {
        constructor(
            points: List<Vec2>,
        ) : this(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })

        fun grown(by: Float) = Box(minX - by, minY - by, maxX + by, maxY + by)

        fun meets(other: Box) = minX < other.maxX && other.minX < maxX && minY < other.maxY && other.minY < maxY
    }
}

/**
 * The labels as one mesh with one image over it: each distinct number has a cell of the image, [columns] to a row, and
 * every label showing it is a patch of quads over that cell.
 */
internal class ContourLabelSheet(
    val mesh: TerrainMeshData,
    val texts: List<String>,
    val columns: Int,
    val color: Rgb,
) {
    val rows: Int
        get() = (texts.size + columns - 1) / columns

    companion object {
        const val COLUMNS = 4

        /** The longest number a cell holds at full size: 29029 feet. */
        const val CELL_CHARS = 5

        /** Twice the contour lines' own lift, so a number lies over the ends of its line. */
        const val LIFT = 2 * TerrainContours.LIFT

        /**
         * [labels] lying on [geometry]'s ground, in [color]; null with none. Each label is cut into quads about a grid
         * cell on a side, every corner on the drawn ground, so a label bends with the ground under it.
         */
        fun of(labels: List<ContourLabel>, geometry: SpatialTerrainGeometry, color: Rgb): ContourLabelSheet? {
            if (labels.isEmpty()) return null
            val texts = labels.map { it.text }.distinct()
            val rows = (texts.size + COLUMNS - 1) / COLUMNS
            val footprint = geometry.transform.footprint
            val step = min(footprint.x / (geometry.columns - 1), footprint.y / (geometry.rows - 1))
            val positions = ArrayList<Float>()
            val uvs = ArrayList<Float>()
            val indices = ArrayList<Int>()
            for (label in labels) {
                val cell = texts.indexOf(label.text)
                val share = min(label.text.length.toFloat() / CELL_CHARS, 1f)
                val left = (cell % COLUMNS + LabelLayout.MIDDLE - share / 2) / COLUMNS
                val right = (cell % COLUMNS + LabelLayout.MIDDLE + share / 2) / COLUMNS
                // An image's first row is the top.
                val top = (cell / COLUMNS).toFloat() / rows
                val bottom = (cell / COLUMNS + 1).toFloat() / rows
                val across = max(1, (label.width / step).roundToInt())
                val down = max(1, (label.height / step).roundToInt())
                val first = positions.size / XYZ
                for (t in 0..down) {
                    for (s in 0..across) {
                        val fs = s.toFloat() / across
                        val ft = t.toFloat() / down
                        val p = label.point(2 * fs - 1, 2 * ft - 1)
                        positions += listOf(p.x, geometry.drawnHeight(p.x, p.y) + LIFT, p.y)
                        uvs += listOf(left + (right - left) * fs, bottom + (top - bottom) * ft)
                    }
                }
                for (t in 0 until down) {
                    for (s in 0 until across) {
                        val bottomLeft = first + t * (across + 1) + s
                        val topLeft = bottomLeft + across + 1
                        indices += listOf(bottomLeft, bottomLeft + 1, topLeft + 1, bottomLeft, topLeft + 1, topLeft)
                    }
                }
            }
            val mesh =
                TerrainMeshData(
                    positions = positions.toFloatArray(),
                    normals = FloatArray(positions.size) { if (it % XYZ == 1) 1f else 0f },
                    colors = FloatArray(positions.size / XYZ * LabelLayout.RGBA) { 1f },
                    indices = indices.toIntArray(),
                    uvs = uvs.toFloatArray(),
                )
            return ContourLabelSheet(mesh, texts, COLUMNS, color)
        }
    }
}

/**
 * The height of the drawn ground at model [x], [z]: the grid triangle there, each cell split from its north-east corner
 * to its south-west one as the terrain mesh splits it.
 */
private fun SpatialTerrainGeometry.drawnHeight(x: Float, z: Float): Float {
    val bounds = transform.frame.bounds
    val coordinate = transform.coordinate(x, z)
    val gx = ((coordinate.longitude - bounds.west) / (bounds.east - bounds.west)).coerceIn(0.0, 1.0) * (columns - 1)
    val gy = ((bounds.north - coordinate.latitude) / (bounds.north - bounds.south)).coerceIn(0.0, 1.0) * (rows - 1)
    val i = min(gx.toInt(), columns - 2)
    val j = min(gy.toInt(), rows - 2)
    val tx = (gx - i).toFloat()
    val ty = (gy - j).toFloat()
    val nw = groundHeights[j * columns + i]
    val ne = groundHeights[j * columns + i + 1]
    val sw = groundHeights[(j + 1) * columns + i]
    val se = groundHeights[(j + 1) * columns + i + 1]
    return if (tx + ty <= 1) nw + tx * (ne - nw) + ty * (sw - nw) else se + (1 - tx) * (sw - se) + (1 - ty) * (ne - se)
}

/** [sheet] as a model: its mesh under its image, clear between the numbers. */
internal fun contourLabelGlb(sheet: ContourLabelSheet): ByteArray =
    terrainGlb(sheet.mesh, ContourLabelImage.draw(sheet), "image/png", cutout = true)

/** A label sheet's image: each number in its cell, outlined so it reads over the lines and the ground. */
internal object ContourLabelImage {
    // A cell is as much wider than high as the longest number's quad.
    private const val CELL_HEIGHT = 60
    private const val CELL_WIDTH = 160

    /** The share of a label's height its digits fill. */
    const val TEXT_SHARE = 0.7f
    private const val HALO_SHARE = 0.16f
    private const val FIT = 0.92f

    /** The image as PNG, [ContourLabelSheet.columns] cells to a row. */
    fun draw(sheet: ContourLabelSheet): ByteArray {
        val bitmap = Bitmap.createBitmap(sheet.columns * CELL_WIDTH, sheet.rows * CELL_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val fill =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
                color =
                    Color.rgb(
                        (sheet.color.r * LabelLayout.CHANNEL_MAX).toInt(),
                        (sheet.color.g * LabelLayout.CHANNEL_MAX).toInt(),
                        (sheet.color.b * LabelLayout.CHANNEL_MAX).toInt(),
                    )
            }
        val halo =
            Paint(fill).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                color = if (ChipImage.isLight(sheet.color)) Color.BLACK else Color.WHITE
            }
        sheet.texts.forEachIndexed { cell, text ->
            // The quad over this cell is as wide as the text's share of the longest number.
            val room = CELL_WIDTH * FIT * min(text.length, ContourLabelSheet.CELL_CHARS) / ContourLabelSheet.CELL_CHARS
            fill.textSize = CELL_HEIGHT * TEXT_SHARE
            fill.textSize *= min(1f, room / fill.measureText(text))
            halo.textSize = fill.textSize
            halo.strokeWidth = fill.textSize * HALO_SHARE
            val x = (cell % sheet.columns + LabelLayout.MIDDLE) * CELL_WIDTH
            val y = (cell / sheet.columns + LabelLayout.MIDDLE) * CELL_HEIGHT - (fill.descent() + fill.ascent()) / 2
            canvas.drawText(text, x, y, halo)
            canvas.drawText(text, x, y, fill)
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, LabelLayout.PNG_QUALITY, out)
        bitmap.recycle()
        return out.toByteArray()
    }
}

/** Label proportions on a table [TABLE_UNITS] across, as a printed map sets them, and the label image's layout. */
private object LabelLayout {
    const val TABLE_UNITS = 2048
    const val HEIGHT = 30
    const val CHAR_WIDTH = 16
    const val GAP = 6
    const val SPACING = 640
    const val CLEARANCE = 140

    /** A label's line strays from straight by at most this fraction of its height. */
    const val MAX_STRAY_SHARE = 3

    /** The middle of a cell, as a share of it. */
    const val MIDDLE = 0.5f
    const val RGBA = 4
    const val CHANNEL_MAX = 255
    const val PNG_QUALITY = 100
}
