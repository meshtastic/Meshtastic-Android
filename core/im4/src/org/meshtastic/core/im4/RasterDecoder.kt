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

private enum class Container {
    Block,
    CompactBlock,
    BoundsBlock,
    CompactBoundsBlock,
    Regions,
    CompactRegions,
    SolidBackground,
    SolidRects,
}

private enum class Algorithm {
    RawGlobal,
    RawLocal,
    CompactRle,
    CompactSparse,
    BiColorMask,
    RowRepeat,
    LzPixels,
    Quadtree,
    Bitplanes,
    AdaptiveBitplanes,
    DirectBitplanes,
    CompactRowDelta,
    DirectRowDelta,
    RowDelta,
    VarUintRle,
    VarUintSparse,
    ;

    /** Reads pixels in one fixed order, so its header has no scan. */
    val scanIndependent: Boolean
        get() = this == RawGlobal || this == RawLocal || this == BiColorMask

    val readsBackground: Boolean
        get() = this == CompactSparse || this == VarUintSparse || this == BiColorMask
}

/** Order pixels are stored in: rows, columns, or either one reversing direction every line. */
private enum class Scan {
    Rows,
    Columns,
    SerpentineRows,
    SerpentineColumns,
    ;

    fun lineLength(width: Int, height: Int) = if (this == Rows || this == SerpentineRows) width else height

    fun toRows(pixels: IntArray, width: Int, height: Int): IntArray {
        if (this == Rows) return pixels
        val byRows = this == SerpentineRows
        val length = lineLength(width, height)
        val result = IntArray(width * height)
        for (i in result.indices) {
            val line = i / length
            val along = if (this != Columns && line and 1 == 1) length - 1 - i % length else i % length
            result[if (byRows) line * width + along else along * width + line] = pixels[i]
        }
        return result
    }
}

private class Bounds(val x: Int, val y: Int, val width: Int, val height: Int)

internal class RasterImage(val width: Int, val height: Int, val pixels: IntArray, val transparent: Int?)

private fun indexBits(count: Int) = bitLength(count - 1)

internal class RasterDecoder(private val r: RasterBits, private val profile: Im4Profile) {
    fun decode(flags: Int): RasterImage {
        val scan = Scan.entries[flags and 3]
        val whiteBackground = flags and 4 != 0
        val (width, height) = r.dimensions()
        val header = r.bits(8)
        val container = Container.entries[header shr 5]
        val context = header and 31
        val isBlock = container <= Container.CompactBoundsBlock
        val algorithm = if (isBlock) algorithm(context) else Algorithm.RawGlobal
        if (container == Container.Block && algorithm.scanIndependent) invalid("Block must be compact")
        if (container == Container.CompactBlock && !algorithm.scanIndependent) invalid("Block cannot be compact")
        val rowsOnly =
            when (container) {
                Container.Block,
                Container.BoundsBlock,
                -> false

                Container.CompactBoundsBlock -> algorithm.scanIndependent

                else -> true
            }
        if (scan != Scan.Rows && (rowsOnly || algorithm == Algorithm.Quadtree)) invalid("Invalid scan")
        if (whiteBackground && container <= Container.CompactBlock && !algorithm.readsBackground) {
            invalid("Block reads no background")
        }
        val transparent = if (flags and 8 != 0) color() else null
        val pixels =
            when (container) {
                Container.Block,
                Container.CompactBlock,
                -> {
                    val background = if (algorithm.readsBackground) background(whiteBackground) else 0
                    scan.toRows(block(width, height, algorithm, scan, background, null), width, height)
                }

                Container.BoundsBlock,
                Container.CompactBoundsBlock,
                -> {
                    val background = background(whiteBackground)
                    val bounds = bounds(width, height, compact = container == Container.CompactBoundsBlock)
                    IntArray(width * height) { background }
                        .also { draw(it, width, bounds, algorithm, scan, background, null) }
                }

                Container.Regions,
                Container.CompactRegions,
                ->
                    regions(width, height, context + 1, container == Container.CompactRegions, whiteBackground)

                Container.SolidBackground -> {
                    val color = solidBackground(context, whiteBackground)
                    IntArray(width * height) { color }
                }

                Container.SolidRects -> solidRects(width, height, context, whiteBackground)
            }
        r.finish()
        return RasterImage(width, height, pixels, transparent)
    }

    private fun algorithm(id: Int) = Algorithm.entries.getOrNull(id) ?: invalid("Unknown raster algorithm")

    // Colors and palettes

    private fun entry(ref: Int): Int = profile.entryOfRef(ref) ?: invalid("Color is outside the profile")

    private fun color(): Int = entry(r.bits(profile.colorBits))

    private fun background(white: Boolean): Int = if (white) profile.whiteEntry else color()

    private fun solidBackground(context: Int, white: Boolean): Int {
        if (white) {
            if (context != 0) invalid("White background has a color")
            return profile.whiteEntry
        }
        val lowBits = minOf(profile.colorBits, 5)
        if (context shr lowBits != 0) invalid("Background color is out of range")
        return entry(context or (r.bits(profile.colorBits - lowBits) shl lowBits))
    }

    private fun palette(): IntArray {
        val length: Int
        if (profile.size <= 64) {
            if (r.bit()) return describedPalette()
            length = r.bits(profile.colorBits) + 1
        } else {
            length =
                when {
                    !r.bit() -> r.bits(6) + 1
                    !r.bit() -> r.bits(6) + 65
                    !r.bit() -> r.bits(8) + 129
                    !r.bit() -> r.bits(7) + 385
                    else -> return describedPalette()
                }
            // The two shortest forms are not checked against the profile; a repeated color fails them below.
            if (length > 128 && length > profile.size) invalid("Invalid palette size")
        }
        val colors = IntArray(length) { color() }
        if (colors.toSet().size != length) invalid("Duplicate palette color")
        return colors
    }

    private fun describedPalette(): IntArray {
        val refs =
            when (r.bits(2)) {
                0 -> (0 until profile.size).filter { r.bit() }

                1 -> sortedPalette()

                2 -> rangePalette()

                else -> {
                    if (profile != Im4Profile.DynamicGlobal512) invalid("Banked palette needs dynamicGlobal512")
                    if (r.bit()) orderedBankPalette() else bankBitmapPalette()
                }
            }
        if (refs.isEmpty() || refs.size > profile.size || refs.toSet().size != refs.size) invalid("Invalid palette")
        return IntArray(refs.size) { entry(refs[it]) }
    }

    private fun describedLength(): Int {
        if (profile.size <= 64) return r.bits(profile.colorBits) + 1
        if (!r.bit()) return r.bits(6) + 1
        if (!r.bit()) return r.bits(6) + 65
        if (profile.size <= 128) invalid("Invalid palette length")
        val length = r.bits(bitLength(profile.size - 129)) + 129
        if (length > profile.size) invalid("Invalid palette size")
        return length
    }

    private fun sortedPalette(): List<Int> {
        val count = describedLength()
        if (count > profile.size) invalid("Invalid palette size")
        val refs = mutableListOf(r.bits(profile.colorBits))
        while (refs.size < count) {
            val next = refs.last() + r.compactUint() + 1
            if (next >= profile.size) invalid("Palette color is out of range")
            refs += next.toInt()
        }
        return refs
    }

    private fun rangePalette(): List<Int> {
        val refs = mutableListOf<Int>()
        repeat(r.range(profile.size - 1) + 1) {
            val start = r.bits(profile.colorBits)
            val end = start + r.compactUint()
            if (start <= (refs.lastOrNull() ?: -1) || end >= profile.size) invalid("Invalid palette range")
            refs += start..end.toInt()
        }
        return refs
    }

    private fun bankBitmapPalette(): List<Int> {
        val mask = r.bits(8)
        return (0 until 8)
            .filter { mask shr it and 1 == 1 }
            .flatMap { bank ->
                (0 until 64).filter { r.bit() }.map { bank * 64 + it }.ifEmpty { invalid("Empty palette bank") }
            }
    }

    private fun orderedBankPalette(): List<Int> {
        val count = describedLength()
        if (!r.bit()) {
            if (count > 64) invalid("Too many colors for one bank")
            val bank = r.bits(3)
            return List(count) { bank * 64 + r.bits(6) }
        }
        val mask = r.bits(8)
        val banks = (0 until 8).filter { mask shr it and 1 == 1 }
        if (banks.size <= 1 || count > banks.size * 64) invalid("Invalid palette banks")
        val used = mutableSetOf<Int>()
        val refs =
            List(count) {
                val bank = banks.getOrNull(r.bits(indexBits(banks.size))) ?: invalid("Invalid palette bank")
                used += bank
                bank * 64 + r.bits(6)
            }
        if (used.size != banks.size) invalid("Unused palette bank")
        return refs
    }

    // Containers

    private fun bounds(imageWidth: Int, imageHeight: Int, compact: Boolean): Bounds {
        val x = r.bits(if (compact) indexBits(imageWidth) else 8)
        val y = r.bits(if (compact) indexBits(imageHeight) else 8)
        if (x >= imageWidth || y >= imageHeight) invalid("Invalid region origin")
        val width = r.bits(if (compact) indexBits(imageWidth - x) else 8) + 1
        val height = r.bits(if (compact) indexBits(imageHeight - y) else 8) + 1
        if (x + width > imageWidth || y + height > imageHeight) invalid("Invalid region")
        return Bounds(x, y, width, height)
    }

    private fun deltaBounds(previous: Bounds, imageWidth: Int, imageHeight: Int): Bounds {
        val x = previous.x + r.signed()
        val y = previous.y + r.signed()
        val width = previous.width + r.signed()
        val height = previous.height + r.signed()
        val fits = x >= 0 && y >= 0 && x + width <= imageWidth && y + height <= imageHeight
        if (!fits || width <= 0 || height <= 0) invalid("Invalid region")
        return Bounds(x.toInt(), y.toInt(), width.toInt(), height.toInt())
    }

    @Suppress("LongParameterList")
    private fun draw(
        image: IntArray,
        imageWidth: Int,
        at: Bounds,
        algorithm: Algorithm,
        scan: Scan,
        background: Int,
        palette: IntArray?,
    ) {
        val pixels = scan.toRows(block(at.width, at.height, algorithm, scan, background, palette), at.width, at.height)
        for (row in 0 until at.height) {
            val from = row * at.width
            pixels.copyInto(image, (at.y + row) * imageWidth + at.x, from, from + at.width)
        }
    }

    private fun regions(width: Int, height: Int, count: Int, compact: Boolean, white: Boolean): IntArray {
        val background = background(white)
        val commonHeader = compact && r.bit()
        val deltas = compact && r.bit()
        val sharesPalette = compact && r.bit()
        var overridable = false
        var common: Pair<Algorithm, Scan>? = null
        if (commonHeader) {
            val id = r.bits(5)
            overridable = id == 31
            common = regionHeader(if (overridable) r.bits(5) else id)
        }
        val shared = if (sharesPalette) palette() else null
        val image = IntArray(width * height) { background }
        var previous: Bounds? = null
        repeat(count) {
            val last = previous
            val at = if (deltas && last != null) deltaBounds(last, width, height) else bounds(width, height, compact)
            previous = at
            val inherited = common.takeUnless { overridable && r.bit() }
            val (algorithm, scan) = inherited ?: regionHeader(r.bits(5))
            draw(image, width, at, algorithm, scan, background, shared)
        }
        return image
    }

    private fun regionHeader(id: Int): Pair<Algorithm, Scan> {
        val algorithm = algorithm(id)
        return algorithm to if (algorithm.scanIndependent) Scan.Rows else Scan.entries[r.bits(2)]
    }

    private fun solidRects(width: Int, height: Int, context: Int, white: Boolean): IntArray {
        val background = background(white)
        val palette = palette()
        val count = context + (r.bits(1) shl 5) + 1
        val image = IntArray(width * height) { background }
        repeat(count) {
            val at = bounds(width, height, compact = true)
            val color = indexed(palette)
            for (row in at.y until at.y + at.height) {
                image.fill(color, row * width + at.x, row * width + at.x + at.width)
            }
        }
        return image
    }

    // Blocks

    private fun indexed(palette: IntArray): Int {
        val index = r.bits(indexBits(palette.size))
        if (index >= palette.size) invalid("Palette index is out of range")
        return palette[index]
    }

    private fun mapped(palette: IntArray, indices: IntArray): IntArray {
        for (i in indices.indices) {
            if (indices[i] >= palette.size) invalid("Palette index is out of range")
            indices[i] = palette[indices[i]]
        }
        return indices
    }

    /** Palette entries in scan order. [shared] is the palette a compact region stream gives all its regions. */
    @Suppress("CyclomaticComplexMethod", "LongParameterList")
    private fun block(
        width: Int,
        height: Int,
        algorithm: Algorithm,
        scan: Scan,
        background: Int,
        shared: IntArray?,
    ): IntArray {
        val count = width * height
        val line = scan.lineLength(width, height)
        return when (algorithm) {
            Algorithm.RawGlobal -> {
                if (shared != null) invalid("Algorithm cannot share a palette")
                IntArray(count) { color() }
            }

            Algorithm.DirectBitplanes -> {
                if (shared != null) invalid("Algorithm cannot share a palette")
                bitplanes(count, directPalette(), adaptive = true)
            }

            Algorithm.DirectRowDelta -> {
                if (shared != null) invalid("Algorithm cannot share a palette")
                val palette = directPalette()
                mapped(palette, CompactRowDelta(count, line, palette.size, profile.isGrayscale).read())
            }

            Algorithm.BiColorMask -> {
                val foreground = if (shared == null) color() else indexed(shared)
                if (shared != null && foreground == background) invalid("Mask foreground is the background")
                IntArray(count) { if (r.bit()) foreground else background }
            }

            Algorithm.RawLocal -> (shared ?: palette()).let { palette -> IntArray(count) { indexed(palette) } }

            Algorithm.CompactRle -> compactRle(shared ?: palette(), count)

            Algorithm.VarUintRle -> varUintRle(shared ?: palette(), count)

            Algorithm.CompactSparse -> compactSparse(sparsePalette(shared, background), background, count)

            Algorithm.VarUintSparse -> varUintSparse(sparsePalette(shared, background), background, count)

            Algorithm.RowRepeat -> rowRepeat(shared ?: palette(), count, line)

            Algorithm.LzPixels -> lz(shared ?: palette(), count)

            Algorithm.Quadtree -> {
                if (scan != Scan.Rows) invalid("Invalid scan")
                val palette = shared ?: palette()
                IntArray(count).also { quadtree(it, width, Bounds(0, 0, width, height), palette) }
            }

            Algorithm.Bitplanes -> bitplanes(count, shared ?: palette(), adaptive = false)

            Algorithm.AdaptiveBitplanes -> bitplanes(count, shared ?: palette(), adaptive = true)

            Algorithm.RowDelta -> (shared ?: palette()).let { mapped(it, RowDelta(count, line, it.size).read()) }

            Algorithm.CompactRowDelta ->
                (shared ?: palette()).let { mapped(it, CompactRowDelta(count, line, it.size, false).read()) }
        }
    }

    /** The whole profile, for the algorithms that name its colors without a palette. */
    private fun directPalette(): IntArray {
        if (!profile.isGrayscale && !profile.isDynamic) invalid("Algorithm needs a grayscale or dynamic profile")
        return IntArray(profile.size) { entry(it) }
    }

    private fun sparsePalette(shared: IntArray?, background: Int): IntArray =
        shared ?: palette().also { if (background in it) invalid("Sparse palette contains the background") }

    private fun sparseColor(palette: IntArray, background: Int): Int =
        indexed(palette).also { if (it == background) invalid("Sparse segment uses the background") }

    private fun varUintRle(palette: IntArray, count: Int): IntArray {
        val result = IntArray(count)
        var at = 0
        while (at < count) {
            val color = indexed(palette)
            val length = r.varUint()
            if (length <= 0 || length > count - at) invalid("Invalid run length")
            result.fill(color, at, at + length.toInt())
            at += length.toInt()
        }
        return result
    }

    /** The last run may overshoot by a few pixels (see [RasterBits.bounded]); the reference decoder keeps them. */
    private fun compactRle(palette: IntArray, count: Int): IntArray {
        val result = IntArray(count + 8)
        var at = 0
        while (at < count) {
            val color = indexed(palette)
            val end = at + r.bounded(count - at - 1) + 1
            result.fill(color, at, end)
            at = end
        }
        return result.copyOf(at)
    }

    private fun varUintSparse(palette: IntArray, background: Int, count: Int): IntArray {
        val segments = r.varUint()
        if (segments <= 0 || segments > count) invalid("Invalid segment count")
        val result = IntArray(count) { background }
        var at = 0
        repeat(segments.toInt()) {
            val skip = r.varUint()
            if (skip >= count - at) invalid("Invalid segment start")
            at += skip.toInt()
            val color = sparseColor(palette, background)
            val length = r.varUint()
            if (length <= 0 || length > count - at) invalid("Invalid segment length")
            result.fill(color, at, at + length.toInt())
            at += length.toInt()
        }
        return result
    }

    private fun compactSparse(palette: IntArray, background: Int, count: Int): IntArray {
        val result = IntArray(count) { background }
        var at = 0
        repeat(r.bounded(count - 1) + 1) {
            if (at >= count) invalid("Invalid segment count")
            at += r.bounded(count - at - 1)
            val color = sparseColor(palette, background)
            val length = r.bounded(count - at - 1) + 1
            if (length > count - at) invalid("Segment exceeds the pixels")
            result.fill(color, at, at + length)
            at += length
        }
        return result
    }

    private fun lz(palette: IntArray, count: Int): IntArray {
        val result = IntArray(count)
        var at = 0
        while (at < count) {
            if (r.bit()) {
                if (at == 0 || count - at < 3) invalid("Invalid match")
                val distance = r.range(at - 1) + 1
                val length = r.range(count - at - 3) + 3
                if (distance > at || length > count - at) invalid("Invalid match")
                repeat(length) {
                    result[at] = result[at - distance]
                    at++
                }
            } else {
                repeat(r.range(count - at - 1) + 1) { result[at++] = indexed(palette) }
            }
        }
        return result
    }

    private fun quadtree(pixels: IntArray, stride: Int, at: Bounds, palette: IntArray) {
        if (r.bit()) {
            val color = indexed(palette)
            for (row in at.y until at.y + at.height) {
                pixels.fill(color, row * stride + at.x, row * stride + at.x + at.width)
            }
            return
        }
        if (at.width == 1 && at.height == 1) invalid("Quadtree splits a pixel")
        val left = at.width / 2
        val top = at.height / 2
        for ((y, height) in listOf(at.y to top, at.y + top to at.height - top)) {
            for ((x, width) in listOf(at.x to left, at.x + left to at.width - left)) {
                if (width > 0 && height > 0) quadtree(pixels, stride, Bounds(x, y, width, height), palette)
            }
        }
    }

    private fun rowRepeat(palette: IntArray, count: Int, line: Int): IntArray {
        val result = IntArray(count)
        for (start in 0 until count step line) {
            if (start > 0 && r.bit()) {
                result.copyInto(result, start, start - line, start)
            } else {
                for (i in start until start + line) result[i] = r.bits(indexBits(palette.size))
            }
        }
        return mapped(palette, result)
    }

    // Bitplanes

    private fun bitplanes(count: Int, palette: IntArray, adaptive: Boolean): IntArray {
        val result = IntArray(count)
        for (plane in 0 until indexBits(palette.size)) {
            val mask = 1 shl plane
            when {
                !r.bit() -> for (i in 0 until count) if (r.bit()) result[i] = result[i] or mask

                !adaptive || !r.bit() -> bitplaneRuns(result, mask) { r.range(it - 1) + 1 }

                !r.bit() -> bitplaneRuns(result, mask, ::shortRun)

                else -> {
                    val mode = r.bits(2)
                    if (mode and 1 == 1) for (i in 0 until count) result[i] = result[i] or mask
                    if (mode >= 2) flipSparse(result, mask)
                }
            }
        }
        return mapped(palette, result)
    }

    private inline fun bitplaneRuns(pixels: IntArray, mask: Int, runLength: (Int) -> Int) {
        var set = r.bit()
        var at = 0
        while (at < pixels.size) {
            val end = at + runLength(pixels.size - at)
            if (end > pixels.size) invalid("Bitplane run exceeds the pixels")
            if (set) for (i in at until end) pixels[i] = pixels[i] or mask
            at = end
            set = !set
        }
    }

    /** 0 is 1, 10 is 2, 110 is 3, 111 starts a longer run. A run past [remaining] fails in the caller. */
    private fun shortRun(remaining: Int): Int = when {
        !r.bit() -> 1
        !r.bit() -> 2
        !r.bit() -> 3
        else -> r.range(remaining - 4) + 4
    }

    private fun flipSparse(pixels: IntArray, mask: Int) {
        val positions = positions(r.range(pixels.size - 1) + 1, pixels.size)
        for (i in positions) pixels[i] = pixels[i] xor mask
    }

    /** [count] rising positions below [size], as gaps that leave room for the rest. */
    private fun positions(count: Int, size: Int): IntArray {
        var previous = -1
        return IntArray(count) { i ->
            previous += r.range(size - previous - (count - i - 1) - 2) + 1
            if (previous >= size) invalid("Position is out of range")
            previous
        }
    }

    // Row deltas

    /** Rows of palette indices, each predicted from the row above. */
    private abstract inner class Rows(count: Int, val line: Int, private val limit: Int) {
        protected val values = IntArray(count)
        protected val rowCount = count / line

        /** The first row may be predicted from a row of zeros instead of stored. */
        protected var virtualBase = false

        protected fun value(): Int = checked(r.bits(indexBits(limit)))

        protected fun checked(value: Int): Int {
            if (value !in 0 until limit) invalid("Row delta value is out of range")
            return value
        }

        protected fun raw(row: Int) {
            for (x in 0 until line) values[row * line + x] = value()
        }

        /** Copies the row above, shifted by [shift] with wraparound. */
        protected fun predict(row: Int, shift: Int = 0) {
            if (row == 0) {
                if (shift != 0) invalid("Shifted prediction from the virtual row")
                return
            }
            for (x in 0 until line) values[row * line + x] = values[(row - 1) * line + (x + shift + line) % line]
        }

        protected fun repeatRows(row: Int, count: Int): Int {
            if (count > rowCount - row) invalid("Repeat exceeds the rows")
            for (i in row until row + count) predict(i)
            return row + count
        }

        /** 0 is unshifted, 10 from the left, 11 from the right. */
        protected fun shift(): Int = when {
            !r.bit() -> 0
            !r.bit() -> -1
            else -> 1
        }

        protected abstract fun row(row: Int): Int

        fun read(): IntArray {
            begin()
            if (!virtualBase) raw(0)
            var row = if (virtualBase) 0 else 1
            while (row < rowCount) row = row(row)
            return values
        }

        protected abstract fun begin()
    }

    private inner class RowDelta(count: Int, line: Int, limit: Int) : Rows(count, line, limit) {
        private var shifts = false

        override fun begin() {
            virtualBase = r.bit()
            shifts = r.bit()
        }

        override fun row(row: Int): Int {
            when (r.bits(2)) {
                0 -> raw(row)

                1 -> predict(row)

                2 -> {
                    predict(row, if (shifts) shift() else 0)
                    indexed(row)
                }

                else -> {
                    val op = r.bits(2)
                    if (op == 3) return repeatRows(row, r.range(rowCount - row - 2) + 2)
                    predict(row, if (shifts) shift() else 0)
                    if (op == 1) segments(row) else mask(row, oneValue = op == 2)
                }
            }
            return row + 1
        }

        private fun indexed(row: Int) {
            val changes = r.bits(bitLength(line))
            if (changes > line) invalid("Too many changes")
            var previous = -1
            repeat(changes) {
                val x = r.bits(indexBits(line))
                if (x >= line || x <= previous) invalid("Invalid change position")
                values[row * line + x] = value()
                previous = x
            }
        }

        private fun mask(row: Int, oneValue: Boolean) {
            val changed = (0 until line).filter { r.bit() }
            if (changed.isEmpty()) invalid("Empty mask")
            val same = if (oneValue) value() else 0
            for (x in changed) values[row * line + x] = if (oneValue) same else value()
        }

        private fun segments(row: Int) {
            var previousEnd = -1
            repeat(r.bits(indexBits(line)) + 1) {
                val start = r.bits(indexBits(line))
                val length = r.bits(indexBits(line)) + 1
                if (start <= previousEnd || start + length > line) invalid("Invalid segment")
                for (x in start until start + length) values[row * line + x] = value()
                previousEnd = start + length - 1
            }
        }
    }

    private inner class CompactRowDelta(count: Int, line: Int, limit: Int, private val residuals: Boolean) :
        Rows(count, line, limit) {
        override fun begin() {
            virtualBase = r.bit()
        }

        override fun row(row: Int): Int {
            val op = r.bits(3)
            when (op) {
                0 -> predict(row)

                1 -> raw(row)

                6 -> return repeatRows(row, r.range(rowCount - row - 2) + 2)

                else -> {
                    predict(row, shift())
                    if (op != 7) change(row, op)
                }
            }
            return row + 1
        }

        private fun change(row: Int, op: Int) {
            val residual = residuals && r.bit()
            val changed =
                when (op) {
                    2,
                    3,
                    -> positions(r.range(line - 1) + 1, line).asList()

                    4 -> segments()

                    else -> trimmedMask()
                }
            var same: Int? = null
            for (x in changed) {
                val at = row * line + x
                val value = same ?: if (residual) residual(values[at]) else value()
                values[at] = value
                if (op == 3) same = value
            }
        }

        /** The predicted value plus 1, -1, 2, -2 and so on. */
        private fun residual(predicted: Int): Int {
            val code = r.compactUint() + 1
            val value = predicted + if (code and 1L == 1L) (code + 1) / 2 else -(code / 2)
            return checked(value.coerceIn(-1L, Int.MAX_VALUE.toLong()).toInt())
        }

        private fun segments(): List<Int> {
            val count = r.range(line - 1) + 1
            if (count > line) invalid("Too many segments")
            val changed = mutableListOf<Int>()
            var end = 0
            for (left in count - 1 downTo 0) {
                val start = end + r.range(line - end - left - 1)
                val length = r.range(line - start - left - 1) + 1
                if (start + length > line) invalid("Invalid segment")
                end = start + length
                changed += start until end
            }
            return changed
        }

        private fun trimmedMask(): List<Int> {
            val start = r.range(line - 1)
            val span = r.range(line - start - 1) + 1
            if (start + span > line) invalid("Invalid mask bounds")
            return (start until start + span).filter { r.bit() }.ifEmpty { invalid("Empty mask") }
        }
    }
}
