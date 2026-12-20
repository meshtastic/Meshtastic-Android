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
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The radar drawn as cloud: a few sheets of the same rain stacked a little apart, the upper ones blurred so the edges
 * look like vapor, and a soft shadow of it on the ground. The radar's colors are kept, so heavy rain reads as heavy.
 */
object SpatialRainClouds {
    /**
     * One sheet: how far above the lowest it floats in model units, how much of the image's longest edge it is blurred
     * by, and how see-through it is.
     */
    data class Layer(val rise: Float, val blur: Double, val opacity: Float)

    /** The sheets' images, bottom first, and the shadow's. */
    class Images(val sheets: List<RadarRaster>, val shadow: RadarRaster)

    /** The sharp rain at the bottom and two softer sheets over it. */
    val layers: List<Layer> = listOf(Layer(0f, 0.0, 0.35f), Layer(0.004f, 0.006, 0.25f), Layer(0.008f, 0.014, 0.2f))

    /** The shadow's strength under solid rain, and its blur. */
    const val SHADOW_OPACITY = 0.2f
    const val SHADOW_BLUR = 0.01

    private const val BYTE_MAX = 255
    private const val BOX_PASSES = 3
    private const val ALPHA_SHIFT = 24
    private const val COLOR_MASK = 0xFFFFFF
    private val COLOR_SHIFTS = intArrayOf(16, 8, 0)

    /** How solid the stacked sheets are where the rain is solid. */
    val combinedOpacity: Float
        get() = 1 - layers.fold(1f) { clear, layer -> clear * (1 - layer.opacity) }

    /** The sheets and the shadow for a radar image. */
    fun images(radar: RadarRaster): Images =
        Images(layers.map { if (it.blur > 0) softened(radar, it.blur) else radar }, shadow(radar))

    /** The image blurred by [blur] of its longest edge, at its own size. */
    fun softened(image: RadarRaster, blur: Double): RadarRaster {
        val radius = boxRadius(image, blur)
        val alpha = blurred(plane(image, shift = ALPHA_SHIFT, premultiply = false), image, radius)
        // Blurred premultiplied, or clear pixels would bleed their black into the rain's edge.
        val colors = COLOR_SHIFTS.map { blurred(plane(image, it, premultiply = true), image, radius) }
        val out = IntArray(image.argb.size)
        for (index in out.indices) {
            val coverage = alpha[index]
            val alphaByte = byte(coverage)
            if (alphaByte == 0) continue
            var pixel = alphaByte shl ALPHA_SHIFT
            for (channel in COLOR_SHIFTS.indices) {
                pixel = pixel or (byte(colors[channel][index] / coverage) shl COLOR_SHIFTS[channel])
            }
            out[index] = pixel
        }
        return RadarRaster(image.width, image.height, out)
    }

    /** The rain's shape in black, blurred: where the rain falls, darkened. */
    fun shadow(image: RadarRaster): RadarRaster {
        val alpha = blurred(plane(image, ALPHA_SHIFT, premultiply = false), image, boxRadius(image, SHADOW_BLUR))
        return RadarRaster(image.width, image.height, IntArray(alpha.size) { byte(alpha[it]) shl ALPHA_SHIFT })
    }

    /**
     * The image with each pixel's strength scaled by [factor] of its place, as fractions across and down the image (0,
     * 0 at the top left). Fades far rain out of a view.
     */
    fun faded(image: RadarRaster, factor: (u: Double, v: Double) -> Double): RadarRaster {
        val out = IntArray(image.argb.size)
        for (row in 0 until image.height) {
            val v = (row + PIXEL_CENTER) / image.height
            for (column in 0 until image.width) {
                val index = row * image.width + column
                val pixel = image.argb[index]
                val scale = factor((column + PIXEL_CENTER) / image.width, v).coerceIn(0.0, 1.0)
                val alpha = ((pixel ushr ALPHA_SHIFT) * scale).roundToInt()
                if (alpha > 0) out[index] = (alpha shl ALPHA_SHIFT) or (pixel and COLOR_MASK)
            }
        }
        return RadarRaster(image.width, image.height, out)
    }

    private fun byte(value: Float): Int = (value.coerceIn(0f, 1f) * BYTE_MAX).roundToInt()

    private fun plane(image: RadarRaster, shift: Int, premultiply: Boolean): FloatArray = FloatArray(image.argb.size) {
        val pixel = image.argb[it]
        val value = ((pixel ushr shift) and BYTE_MAX) / BYTE_MAX.toFloat()
        if (premultiply) value * (pixel ushr ALPHA_SHIFT) / BYTE_MAX else value
    }

    /** Three box passes of radius r have a variance of r(r+1); this is the r whose variance is the Gaussian's. */
    private fun boxRadius(image: RadarRaster, blur: Double): Int {
        val sigma = max(image.width, image.height) * blur
        return ((sqrt(1 + BOX_RADIUS_SIGMA_FACTOR * sigma * sigma) - 1) / 2).roundToInt()
    }

    /** A Gaussian blur as three box blurs each way, holding the edge pixel past the image's edge. */
    private fun blurred(plane: FloatArray, image: RadarRaster, radius: Int): FloatArray {
        if (radius <= 0 || plane.isEmpty()) return plane
        var from = plane
        var to = FloatArray(plane.size)
        repeat(BOX_PASSES) {
            boxPass(
                from,
                to,
                BoxAxis(lines = image.height, length = image.width, lineStride = image.width, step = 1),
                radius,
            )
            from = to.also { to = from }
        }
        repeat(BOX_PASSES) {
            boxPass(
                from,
                to,
                BoxAxis(lines = image.width, length = image.height, lineStride = 1, step = image.width),
                radius,
            )
            from = to.also { to = from }
        }
        return from
    }

    /** One strided pass along [axis], so the same code blurs rows and columns. */
    private fun boxPass(from: FloatArray, to: FloatArray, axis: BoxAxis, radius: Int) {
        val lines = axis.lines
        val length = axis.length
        val lineStride = axis.lineStride
        val step = axis.step
        val window = 2 * radius + 1
        for (line in 0 until lines) {
            val base = line * lineStride
            var sum = 0f
            for (offset in -radius..radius) sum += from[base + offset.coerceIn(0, length - 1) * step]
            for (index in 0 until length) {
                to[base + index * step] = sum / window
                val entering = from[base + min(index + radius + 1, length - 1) * step]
                sum += entering - from[base + max(index - radius, 0) * step]
            }
        }
    }
}

/** The lines of a blur pass, each [length] samples [step] apart, starting [lineStride] apart. */
private class BoxAxis(val lines: Int, val length: Int, val lineStride: Int, val step: Int)

private const val PIXEL_CENTER = 0.5
private const val BOX_RADIUS_SIGMA_FACTOR = 4
