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

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SpatialRainCloudsTest {
    private val green = 0xFF00CC00.toInt()

    /** A square image, [clear] but for a solid block of [color] in the middle. */
    private fun image(size: Int = 64, block: Int = 16, color: Int = green, clear: Int = 0): RadarRaster {
        val start = (size - block) / 2
        val inBlock = start until start + block
        return RadarRaster(
            size,
            size,
            IntArray(size * size) { if (it % size in inBlock && it / size in inBlock) color else clear },
        )
    }

    private fun RadarRaster.pixel(x: Int, y: Int): Int = argb[y * width + x]

    private fun RadarRaster.alpha(x: Int, y: Int): Int = pixel(x, y) ushr 24

    @Test
    fun `stacked sheets come to the 2D map strength and float just over the ground`() {
        val layers = SpatialRainClouds.layers
        assertTrue(abs(SpatialRainClouds.combinedOpacity - SpatialWeatherRadar.OPACITY) < 0.03f)
        assertEquals(0.0, layers.first().blur)
        assertTrue(layers.zipWithNext().all { (lower, upper) -> upper.rise > lower.rise && upper.blur > lower.blur })
        assertTrue(SpatialTerrainGeometry.CLOUD_LIFT > SpatialTerrainGeometry.OVERLAY_LIFT)
        assertTrue(SpatialTerrainGeometry.CLOUD_LIFT + layers.last().rise < 0.03f)
    }

    @Test
    fun `softened keeps the size and spreads the rain in its own color`() {
        // Clear pixels that carry a color, as a PNG's may: see-through white.
        val source = image(clear = 0x00FFFFFF)
        val soft = SpatialRainClouds.softened(source, blur = 0.05)
        assertEquals(source.width to source.height, soft.width to soft.height)
        // Just outside the block: clear in the source, some rain once softened.
        assertEquals(0, source.alpha(22, 32))
        assertTrue(soft.alpha(22, 32) > 0)
        assertTrue(soft.alpha(32, 32) < 255)
        // The thin edge is still the rain's green: the clear pixels it spread into lend it no color.
        assertEquals(0xCC, (soft.pixel(22, 32) shr 8) and 0xFF)
        assertEquals(0, soft.pixel(22, 32) and 0xFF00FF)
    }

    @Test
    fun `softened empty image stays empty`() {
        assertTrue(SpatialRainClouds.softened(image(block = 0), blur = 0.05).argb.all { it == 0 })
    }

    @Test
    fun `shadow is black where the rain is and spreads past it`() {
        // The block is columns and rows 96 to 159.
        val shadow = SpatialRainClouds.shadow(image(size = 256, block = 64))
        assertTrue(shadow.alpha(128, 128) > 0)
        assertEquals(0, shadow.pixel(128, 128) and 0xFFFFFF)
        assertEquals(0, shadow.alpha(0, 0))
        // Blurred by a hundredth of the edge: soft just past the block, which the sharp rain is not.
        assertTrue(shadow.alpha(95, 128) in 1..254)
    }

    @Test
    fun `faded scales each pixel by its place`() {
        val source = image(size = 8, block = 8, color = 0xFF00FF00.toInt())
        // Full strength on the left half, none on the right.
        val faded = SpatialRainClouds.faded(source) { u, _ -> if (u < 0.5) 1.0 else 0.0 }
        assertEquals(0xFF00FF00.toInt(), faded.pixel(1, 4))
        assertEquals(0, faded.pixel(6, 4))
    }

    @Test
    fun `images are the sharp rain then a softer sheet per layer and the shadow`() {
        // The block is columns and rows 192 to 319.
        val radar = image(size = 512, block = 128)
        val images = SpatialRainClouds.images(radar)
        assertEquals(SpatialRainClouds.layers.size, images.sheets.size)
        assertSame(radar, images.sheets.first())
        // Each higher sheet is blurred further, so four pixels past the edge it holds more of the rain.
        assertEquals(0, images.sheets[0].alpha(188, 256))
        assertTrue(images.sheets[1].alpha(188, 256) > 0)
        assertTrue(images.sheets[2].alpha(188, 256) > images.sheets[1].alpha(188, 256))
        assertTrue(images.shadow.alpha(256, 256) > 0)
        assertEquals(0, images.shadow.pixel(256, 256) and 0xFFFFFF)
    }
}
