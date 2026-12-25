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
package org.meshtastic.feature.xr.table

import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.RadarCells
import org.meshtastic.feature.map.terrain.spatial.RadarRaster
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialWeatherRadar
import kotlin.math.floor
import kotlin.math.roundToInt

/** What the table's radar and coverage overlays ask for. */
object TableWeatherRules {
    /** The frame to fetch radar for: the ground's, while the chip is on, radar is offered, online and it is covered. */
    fun radarFrame(on: Boolean, offered: Boolean, online: Boolean, frame: SpatialFrame?): SpatialFrame? =
        frame?.takeIf {
            SpatialWeatherRadar.shouldFetch(on, offered, online, LatLon(it.centerLatitude, it.centerLongitude))
        }

    /**
     * The node whose coverage the table drapes in Selected mode, as its stored node number: the node whose card is
     * open, [picked], while it is still among [nodes], else the connected [radio], which is not among them while it has
     * no position.
     */
    fun coverageNode(picked: Long?, nodes: List<SpatialNodeSnapshot>, radio: Int?): Int? =
        nodes.firstOrNull { it.id == picked }?.id?.toInt() ?: radio
}

/** Draws radar cells smooth: bilinear over premultiplied color, the padding read only at the edge. */
object TableRadarSmoothing {
    private const val CHANNELS = 4
    private const val BYTE_MAX = 255f
    private const val HALF = 0.5
    private const val ALPHA_SHIFT = 24
    private const val BYTE_MASK = 0xFF
    private const val ALPHA = CHANNELS - 1
    private const val RED_SHIFT = 16
    private const val GREEN_SHIFT = 8
    private val COLOR_SHIFTS = intArrayOf(RED_SHIFT, GREEN_SHIFT, 0)

    /** [image] is the padded cell grid of [cells], straight ARGB; returns [width] by [height] straight ARGB. */
    fun smooth(image: RadarRaster, cells: RadarCells, width: Int, height: Int): RadarRaster? {
        if (image.width != cells.requestWidth || image.height != cells.requestHeight || width <= 0 || height <= 0) {
            return null
        }
        val planes = premultiplied(image)
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val sy = RadarCells.PADDING + (y + HALF) * cells.rows / height - HALF
            for (x in 0 until width) {
                val sx = RadarCells.PADDING + (x + HALF) * cells.columns / width - HALF
                out[y * width + x] = sample(planes, image.width, image.height, sx, sy)
            }
        }
        return RadarRaster(width, height, out)
    }

    private fun premultiplied(image: RadarRaster): FloatArray {
        val planes = FloatArray(image.argb.size * CHANNELS)
        for (index in image.argb.indices) {
            val pixel = image.argb[index]
            val alpha = (pixel ushr ALPHA_SHIFT) / BYTE_MAX
            for ((channel, shift) in COLOR_SHIFTS.withIndex()) {
                planes[index * CHANNELS + channel] = ((pixel shr shift) and BYTE_MASK) / BYTE_MAX * alpha
            }
            planes[index * CHANNELS + ALPHA] = alpha
        }
        return planes
    }

    private fun sample(planes: FloatArray, width: Int, height: Int, sx: Double, sy: Double): Int {
        val x0 = floor(sx).toInt().coerceIn(0, width - 1)
        val y0 = floor(sy).toInt().coerceIn(0, height - 1)
        val x1 = (x0 + 1).coerceAtMost(width - 1)
        val y1 = (y0 + 1).coerceAtMost(height - 1)
        val fx = (sx - floor(sx)).toFloat()
        val fy = (sy - floor(sy)).toFloat()
        val mixed =
            FloatArray(CHANNELS) { channel ->
                fun at(x: Int, y: Int) = planes[(y * width + x) * CHANNELS + channel]
                val top = at(x0, y0) + (at(x1, y0) - at(x0, y0)) * fx
                val bottom = at(x0, y1) + (at(x1, y1) - at(x0, y1)) * fx
                top + (bottom - top) * fy
            }
        val alpha = mixed[ALPHA]
        if (alpha <= 0f) return 0
        fun byte(value: Float) = (value.coerceIn(0f, 1f) * BYTE_MAX).roundToInt()
        var pixel = byte(alpha) shl ALPHA_SHIFT
        for ((channel, shift) in COLOR_SHIFTS.withIndex()) pixel = pixel or (byte(mixed[channel] / alpha) shl shift)
        return pixel
    }
}
