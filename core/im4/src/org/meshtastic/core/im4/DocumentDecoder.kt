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
@file:Suppress("MagicNumber", "TooManyFunctions")

package org.meshtastic.core.im4

import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sqrt

private const val OP_END = 0
private const val OP_SET_FILL = 1
private const val OP_SET_STROKE = 2
private const val OP_SET_STROKE_WIDTH = 3
private const val OP_DOT = 4
private const val OP_LINE = 5
private const val OP_RECT = 6
private const val OP_ELLIPSE = 7
private const val OP_RECT_AXIS_ALIGNED = 8
private const val OP_PATH_ABSOLUTE = 9
private const val OP_PATH_DELTA = 10
private const val OP_WAVE = 11
private const val OP_REPEAT_LAST = 12
private const val OP_ELLIPSE_AXIS_ALIGNED = 13
private const val OP_REPEAT_SHORT = 14
private const val OP_EXTENDED = 15

private const val EXT_LINE_DELTA = 0
private const val EXT_LINE_AXIS_DELTA = 1
private const val EXT_AREA_DELTA = 2
private const val EXT_WAVE_DELTA = 3
private const val EXT_PATH_ORTHOGONAL = 4
private const val EXT_PATH_BOUNDS = 5
private const val EXT_PATH_BOUNDS_DELTA = 6
private const val EXT_LINE_AXIS_ABSOLUTE = 7
private const val EXT_ELLIPSE_DEPTH = 8
private const val EXT_REPEAT_BACK = 9
private const val EXT_DOT_RUN = 10
private const val EXT_SET_STYLE = 11
private const val EXT_REPEAT_COLOR_RUN = 12
private const val EXT_GROUP = 13
private const val EXT_RASTER_LAYER = 14
private const val EXT_ESCAPE = 15

private const val ESCAPE_TEXT = 0
private const val ESCAPE_SET_FONT = 1

private const val OP_BITS = 4
private const val MAX_RUN_FIGURES = 1L shl 16

/**
 * Points a document may expand to. Repeats copy whole figures and groups without reading more bits, so nested ones grow
 * exponentially: without a total, one packet can ask for more memory than any device has.
 */
private const val MAX_POINTS = 1 shl 18

/** Pixels in all raster layers together, or 16 of the largest: a few bytes can ask for a full-size one. */
private const val MAX_PIXELS = 1 shl 20

/** Groups inside groups, which recurse here and in anything that walks the result. */
private const val MAX_GROUP_DEPTH = 16

private fun margin(size: Int) = ((size + 7) / 8).coerceIn(1, 16)

private fun inRange(value: Int, size: Int) = value >= -margin(size) && value < size + margin(size)

private fun coordinateBits(size: Int) = bitLength(size + margin(size) * 2 - 1)

private fun unZigZag(value: Int) = if (value and 1 == 0) value shr 1 else -((value + 1) shr 1)

private data class TextState(val align: Im4Align, val fontSize: Int, val font: Im4Font)

/** The drawing state a run of commands reads and changes. */
private class State(var style: Im4Style, var text: TextState, val history: MutableList<Im4Figure.Styled>)

internal class DocumentDecoder(private val r: DocumentBits) {
    private lateinit var profile: Im4Profile
    private var width = 0
    private var height = 0
    private var xBits = 0
    private var yBits = 0
    private var scalarBits = 0
    private var points = 0
    private var pixels = 0
    private var groupDepth = 0
    private val palette = mutableListOf<Int>()

    fun decode(): Im4Document {
        var mode = r.bits(2)
        val extendedHeader = mode == 3
        if (extendedHeader) mode = r.bits(2)
        if (mode > 1) unsupported("Unsupported mode")
        val mixed = mode == 1
        val profileIndex = if (extendedHeader) 16 + r.compactUint() else r.bits(4).toLong()
        if (profileIndex >= Im4Profile.entries.size) unsupported("Unsupported palette profile")
        profile = Im4Profile.entries[profileIndex.toInt()]
        r.dimensions().let { (w, h) ->
            width = w
            height = h
        }
        xBits = coordinateBits(width)
        yBits = coordinateBits(height)
        scalarBits = maxOf(1, bitLength(maxOf(width, height) - 1))

        val white = paletteIndex(profile.whiteEntry)
        val background = if (r.bit()) optionalColor() else white
        val initialStyle = Im4Style(fill = null, stroke = paletteIndex(profile.blackEntry), strokeWidth = 1)
        val text = TextState(Im4Align.Left, maxOf(1, width * 12 / 100), Im4Font())
        val state = State(initialStyle, text, mutableListOf())
        val figures = mutableListOf<Im4Figure>()
        // Fewer bits than an opcode is an implied end.
        while (r.remaining >= OP_BITS) {
            val op = r.bits(OP_BITS)
            if (op == OP_END) break
            for (figure in command(op, state, allowRaster = mixed)) {
                validate(figure)
                if (figure is Im4Figure.Styled) state.history += figure
                figures += figure
            }
        }
        if (mixed && figures.none { it is Im4Figure.Raster }) invalid("Mixed document has no raster layers")
        r.finish()
        return Im4Document(width, height, profile, palette, background, initialStyle, figures)
    }

    /** Runs one command, updating [state] except its history, and returns the figures it draws. */
    private fun command(op: Int, state: State, allowRaster: Boolean): List<Im4Figure> = when (op) {
        OP_SET_FILL -> noFigures { state.style = state.style.copy(fill = optionalColor()) }

        OP_SET_STROKE -> noFigures { state.style = state.style.copy(stroke = optionalColor()) }

        OP_SET_STROKE_WIDTH -> noFigures { state.style = state.style.copy(strokeWidth = scalar()) }

        OP_REPEAT_LAST,
        OP_REPEAT_SHORT,
        -> {
            val last = state.history.lastOrNull() ?: invalid("Repeat has no previous figure")
            listOf(last.repeated(repeatDelta(short = op == OP_REPEAT_SHORT), state.style))
        }

        OP_EXTENDED -> extended(state, allowRaster)

        else -> listOf(figure(op, state.style))
    }

    private inline fun noFigures(change: () -> Unit): List<Im4Figure> {
        change()
        return emptyList()
    }

    private fun figure(op: Int, style: Im4Style): Im4Figure.Styled = when (op) {
        OP_DOT -> Im4Figure.Dot(style, point())

        OP_LINE -> Im4Figure.Line(style, point(), point())

        OP_RECT,
        OP_ELLIPSE,
        -> Im4Figure.Area(style, op == OP_ELLIPSE, point(), point(), point())

        OP_RECT_AXIS_ALIGNED,
        OP_ELLIPSE_AXIS_ALIGNED,
        -> {
            val swapped = r.bit()
            val first = point()
            val second = point()
            val third = if (swapped) Im4Point(second.x, first.y) else Im4Point(first.x, second.y)
            Im4Figure.Area(style, op == OP_ELLIPSE_AXIS_ALIGNED, first, second, third)
        }

        OP_PATH_ABSOLUTE,
        OP_PATH_DELTA,
        -> path(style, delta = op == OP_PATH_DELTA)

        OP_WAVE -> {
            val closed = r.bit()
            Im4Figure.Wave(style, point(), point(), signedScalar(), closed)
        }

        else -> invalid("Unknown opcode")
    }

    @Suppress("CyclomaticComplexMethod")
    private fun extended(state: State, allowRaster: Boolean): List<Im4Figure> {
        val style = state.style
        return when (r.bits(OP_BITS)) {
            EXT_SET_STYLE -> {
                setStyle(state)
                emptyList()
            }

            EXT_LINE_DELTA -> deltaPoints(2).let { (a, b) -> listOf(Im4Figure.Line(style, a, b)) }

            EXT_LINE_AXIS_DELTA -> {
                val vertical = r.bit()
                val bits = deltaBits()
                val start = point()
                val delta = unZigZag(r.bits(bits))
                val end = checked(if (vertical) start.moved(0, delta) else start.moved(delta, 0))
                listOf(Im4Figure.Line(style, start, end))
            }

            EXT_LINE_AXIS_ABSOLUTE -> {
                if (r.bit()) {
                    val x = coordinate(xBits, width)
                    val start = Im4Point(x, coordinate(yBits, height))
                    listOf(Im4Figure.Line(style, start, Im4Point(x, coordinate(yBits, height))))
                } else {
                    val y = coordinate(yBits, height)
                    val start = Im4Point(coordinate(xBits, width), y)
                    listOf(Im4Figure.Line(style, start, Im4Point(coordinate(xBits, width), y)))
                }
            }

            EXT_AREA_DELTA -> {
                val ellipse = r.bit()
                deltaPoints(3).let { (a, b, c) -> listOf(Im4Figure.Area(style, ellipse, a, b, c)) }
            }

            EXT_WAVE_DELTA -> {
                val closed = r.bit()
                val depth = signedScalar()
                deltaPoints(2).let { (a, b) -> listOf(Im4Figure.Wave(style, a, b, depth, closed)) }
            }

            EXT_ELLIPSE_DEPTH -> listOf(ellipseByDepth(style))

            EXT_REPEAT_BACK -> {
                val distance = r.bits(3) + 1
                if (distance < 2 || distance > state.history.size) invalid("Repeat back has no matching figure")
                val source = state.history[state.history.size - distance]
                listOf(source.repeated(repeatDelta(short = r.bit()), style))
            }

            EXT_REPEAT_COLOR_RUN -> colorRun(state)

            EXT_DOT_RUN -> dotRun(style)

            EXT_PATH_ORTHOGONAL -> listOf(orthogonalPath(style))

            EXT_PATH_BOUNDS -> listOf(boundsPath(style, delta = false))

            EXT_PATH_BOUNDS_DELTA -> listOf(boundsPath(style, delta = true))

            EXT_ESCAPE ->
                when (r.bits(4)) {
                    ESCAPE_TEXT -> listOf(text(state))

                    ESCAPE_SET_FONT -> {
                        val family = r.bits(2)
                        if (family > 2) unsupported("Unknown font family")
                        state.text = state.text.copy(font = Im4Font(Im4FontFamily.entries[family], r.bit(), r.bit()))
                        emptyList()
                    }

                    else -> unsupported("Unknown extended command")
                }

            EXT_RASTER_LAYER -> {
                if (!allowRaster) invalid("Raster layer outside a mixed document")
                listOf(rasterLayer())
            }

            EXT_GROUP -> listOf(group(state))

            else -> error("Four bits name every extended opcode")
        }
    }

    private fun setStyle(state: State) {
        val mask = r.bits(3)
        if (mask == 0) invalid("Empty style change")
        if (mask and 1 != 0) state.style = state.style.copy(fill = optionalColor())
        if (mask and 2 != 0) state.style = state.style.copy(stroke = optionalColor())
        if (mask and 4 != 0) state.style = state.style.copy(strokeWidth = scalar())
    }

    private fun group(outer: State): Im4Figure.Group {
        if (++groupDepth > MAX_GROUP_DEPTH) invalid("Groups are nested too deeply")
        val count = r.compactUint() + 1
        val state = State(outer.style, outer.text, mutableListOf())
        while (state.history.size < count) {
            val op = r.bits(OP_BITS)
            if (op == OP_END) invalid("End inside a group")
            val drawn = command(op, state, allowRaster = false).map { it as Im4Figure.Styled }
            if (state.history.size + drawn.size > count) invalid("Group contains too many figures")
            state.history += drawn
        }
        groupDepth--
        return Im4Figure.Group(outer.style, state.history)
    }

    private fun colorRun(state: State): List<Im4Figure.Styled> {
        var previous = state.history.lastOrNull() ?: invalid("Color run has no previous figure")
        val strokes = r.bit()
        val delta = repeatDelta(short = r.bit())
        val count = r.compactUint() + 2
        val changesColor = r.bit()
        if (count > MAX_RUN_FIGURES) invalid("Color run is too long")
        val base = state.style
        val run = mutableListOf<Im4Figure.Styled>()
        for (i in 0 until count.toInt()) {
            if (i > 0 && changesColor) {
                val color = optionalColor()
                state.style = if (strokes) base.copy(stroke = color) else base.copy(fill = color)
            }
            previous = previous.repeated(delta, state.style)
            run += previous
        }
        return run
    }

    private fun Im4Figure.Styled.repeated(delta: Im4Point, style: Im4Style): Im4Figure.Styled {
        val (dx, dy) = delta
        return when (this) {
            is Im4Figure.Dot -> copy(style, point.moved(dx, dy)).also { charge(1) }

            is Im4Figure.Line -> copy(style, start.moved(dx, dy), end.moved(dx, dy)).also { charge(2) }

            is Im4Figure.Area -> {
                charge(3)
                copy(style, ellipse, first.moved(dx, dy), second.moved(dx, dy), third.moved(dx, dy))
            }

            is Im4Figure.Path -> {
                charge(points.size)
                copy(style, points.map { it.moved(dx, dy) })
            }

            is Im4Figure.Wave -> copy(style, start.moved(dx, dy), end.moved(dx, dy)).also { charge(2) }

            is Im4Figure.Text -> copy(style, origin.moved(dx, dy)).also { charge(1) }

            is Im4Figure.Group -> {
                charge(1)
                // A group keeps its figures' own styles unless its style changes.
                val restyled = style != this.style
                copy(style, figures.map { it.repeated(delta, if (restyled) style else it.style) })
            }
        }
    }

    private fun charge(count: Int) {
        points += count
        if (points > MAX_POINTS) invalid("Document expands to too many points")
    }

    private fun repeatDelta(short: Boolean): Im4Point = if (short) {
        val bits = deltaBits()
        Im4Point(unZigZag(r.bits(bits)), unZigZag(r.bits(bits)))
    } else {
        Im4Point(unZigZag(r.bits(xBits + 1)), unZigZag(r.bits(yBits + 1)))
    }

    private fun path(style: Im4Style, delta: Boolean): Im4Figure.Path {
        val closed = r.bit()
        val bits = if (delta) deltaBits() else 0
        val count = pathCount(closed)
        val points = mutableListOf(point())
        while (points.size < count) {
            val previous = points.last()
            points +=
                if (delta) {
                    val x = pathComponent(previous.x, bits, xBits, width)
                    Im4Point(x, pathComponent(previous.y, bits, yBits, height))
                } else {
                    point()
                }
        }
        return Im4Figure.Path(style, points, closed)
    }

    private fun pathComponent(previous: Int, shortBits: Int, absoluteBits: Int, size: Int): Int {
        if (r.bit()) return coordinate(absoluteBits, size)
        val value = previous + unZigZag(r.bits(shortBits))
        if (!inRange(value, size)) invalid("Path coordinate is out of range")
        return value
    }

    private fun orthogonalPath(style: Im4Style): Im4Figure.Path {
        val closed = r.bit()
        val bits = deltaBits()
        val count = pathCount(closed)
        val points = mutableListOf(point())
        while (points.size < count) {
            val vertical = r.bit()
            val delta = unZigZag(r.bits(bits))
            points += checked(if (vertical) points.last().moved(0, delta) else points.last().moved(delta, 0))
        }
        return Im4Figure.Path(style, points, closed)
    }

    private fun boundsPath(style: Im4Style, delta: Boolean): Im4Figure.Path {
        val closed = r.bit()
        val bits = if (delta) deltaBits() else 0
        val count = pathCount(closed)
        val origin = point()
        val boundsWidth = r.bits(xBits) + 1
        val boundsHeight = r.bits(yBits) + 1
        checked(origin.moved(boundsWidth - 1, boundsHeight - 1))
        val localX = maxOf(1, bitLength(boundsWidth - 1))
        val localY = maxOf(1, bitLength(boundsHeight - 1))
        var local = Im4Point(0, 0)
        val points = mutableListOf<Im4Point>()
        while (points.size < count) {
            local =
                if (delta && points.isNotEmpty()) {
                    local.moved(unZigZag(r.bits(bits)), unZigZag(r.bits(bits)))
                } else {
                    Im4Point(r.bits(localX), r.bits(localY))
                }
            if (local.x !in 0 until boundsWidth || local.y !in 0 until boundsHeight) invalid("Path leaves its bounds")
            points += origin.moved(local.x, local.y)
        }
        return Im4Figure.Path(style, points, closed)
    }

    private fun pathCount(closed: Boolean): Long = r.compactUint() + if (closed) 3 else 2

    private fun dotRun(style: Im4Style): List<Im4Figure.Dot> {
        val delta = r.bit()
        val bits = if (delta) deltaBits() else 0
        val count = r.compactUint() + 2
        val points = mutableListOf(point())
        while (points.size < count) {
            points +=
                if (delta) {
                    checked(points.last().moved(unZigZag(r.bits(bits)), unZigZag(r.bits(bits))))
                } else {
                    point()
                }
        }
        return points.map { Im4Figure.Dot(style, it) }
    }

    /** The third point sits [signedScalar] cells off the middle of the first two, and must land on a cell. */
    private fun ellipseByDepth(style: Im4Style): Im4Figure.Area {
        val first = point()
        val second = point()
        val depth = signedScalar()
        val dx = (second.x - first.x).toDouble()
        val dy = (second.y - first.y).toDouble()
        val length = sqrt(dx * dx + dy * dy)
        if (length == 0.0) invalid("Invalid ellipse depth")
        val x = (first.x + second.x) / 2.0 - dy / length * depth
        val y = (first.y + second.y) / 2.0 + dx / length * depth
        if (abs(x - round(x)) > 1e-9 || abs(y - round(y)) > 1e-9) invalid("Invalid ellipse depth")
        return Im4Figure.Area(style, ellipse = true, first, second, Im4Point(round(x).toInt(), round(y).toInt()))
    }

    private fun text(state: State): Im4Figure.Text {
        val origin = point()
        val mask = r.bits(3)
        val areaWidth = if (mask and 1 != 0) r.bits(xBits) + 1 else null
        var next = state.text
        if (mask and 2 != 0) {
            val align = r.bits(2)
            if (align > 2) invalid("Invalid text alignment")
            next = next.copy(align = Im4Align.entries[align])
        }
        if (mask and 4 != 0) next = next.copy(fontSize = scalar())
        val length = r.compactUint()
        if (length > r.remaining) invalid("Text runs past the document")
        val text = TextDecoder(BooleanArray(length.toInt()) { r.bit() }).decode()
        state.text = next
        return Im4Figure.Text(state.style, origin, areaWidth, next.fontSize, next.align, text, next.font)
    }

    private fun rasterLayer(): Im4Figure.Raster {
        val origin = point()
        val flags = r.bits(4)
        val length = r.compactUint()
        if (length < 2) invalid("Raster layer is too short")
        if (length > r.remaining / 8) invalid("Raster layer runs past the document")
        val body = ByteArray(length.toInt() + 1)
        body[0] = (flags shl 4).toByte()
        for (i in 1 until body.size) body[i] = r.bits(8).toByte()
        val image = RasterDecoder(RasterBits(body), profile).decode(flags)
        pixels += image.pixels.size
        if (pixels > MAX_PIXELS) invalid("Raster layers hold too many pixels")
        return Im4Figure.Raster(origin.x, origin.y, image.width, image.height, image.pixels, image.transparent)
    }

    private fun deltaBits(): Int = 3 + r.bits(2)

    private fun scalar(): Int = r.bits(scalarBits) + 1

    private fun signedScalar(): Int {
        val negative = r.bit()
        return if (negative) -scalar() else scalar()
    }

    private fun optionalColor(): Int? {
        if (!r.bit()) return null
        return paletteIndex(profile.entryOfRef(r.bits(profile.colorBits)) ?: invalid("Color is outside the profile"))
    }

    private fun paletteIndex(entry: Int): Int {
        val known = palette.indexOf(entry)
        if (known >= 0) return known
        palette += entry
        return palette.lastIndex
    }

    private fun coordinate(bits: Int, size: Int): Int {
        val value = r.bits(bits) - margin(size)
        if (!inRange(value, size)) invalid("Coordinate is out of range")
        return value
    }

    private fun point() = Im4Point(coordinate(xBits, width), coordinate(yBits, height))

    private fun deltaPoints(count: Int): List<Im4Point> {
        val bits = deltaBits()
        val points = mutableListOf(point())
        while (points.size < count) {
            points += checked(points.last().moved(unZigZag(r.bits(bits)), unZigZag(r.bits(bits))))
        }
        return points
    }

    private fun checked(point: Im4Point): Im4Point {
        if (!inRange(point.x, width) || !inRange(point.y, height)) invalid("Coordinate is out of range")
        return point
    }

    /** Checks what a repeat can break: positions, and styles its figure never had when first drawn. */
    private fun validate(figure: Im4Figure) {
        if (figure is Im4Figure.Styled && figure.style.strokeWidth > maxOf(width, height)) {
            invalid("Invalid stroke width")
        }
        when (figure) {
            is Im4Figure.Dot -> {
                checked(figure.point)
                if (figure.style.stroke == null) invalid("Dot has no stroke color")
            }

            is Im4Figure.Line -> listOf(figure.start, figure.end).forEach(::checked)

            is Im4Figure.Area -> {
                val corners = listOf(figure.first, figure.second, figure.third)
                corners.forEach(::checked)
                if (corners.toSet().size < 3) invalid("Area has duplicate points")
            }

            is Im4Figure.Path -> figure.points.forEach(::checked)

            is Im4Figure.Wave -> {
                listOf(figure.start, figure.end).forEach(::checked)
                if (abs(figure.depth) > maxOf(width, height)) invalid("Invalid wave depth")
            }

            is Im4Figure.Text -> {
                checked(figure.origin)
                if ((figure.width ?: 0) > width) invalid("Invalid text width")
                if (figure.fontSize > maxOf(width, height)) invalid("Invalid font size")
            }

            is Im4Figure.Raster -> {
                checked(Im4Point(figure.x, figure.y))
                if (figure.pixels.size != figure.width * figure.height) invalid("Invalid raster layer pixels")
            }

            is Im4Figure.Group -> figure.figures.forEach(::validate)
        }
    }
}
