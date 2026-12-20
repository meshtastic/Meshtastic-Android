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
package org.meshtastic.feature.map.terrain

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class TerrariumTileDecodeTest {

    @Test
    fun `a lossless WebP tile decodes to its Terrarium elevations in row order`() = runTest(timeout = 30.seconds) {
        awaitSkia()
        val tile = decodeTerrariumTile(TWO_BY_TWO_WEBP)

        assertEquals(2, tile.width)
        assertEquals(2, tile.height)
        // R×256 + G + B÷256 − 32768 for (128,0,0), (128,100,128), (127,255,0), (130,16,0).
        assertContentEquals(floatArrayOf(0f, 100.5f, -1f, 528f), tile.elevations)
    }

    private companion object {
        /** `cwebp -lossless -exact` of the 2×2 RGB image above. */
        val TWO_BY_TWO_WEBP =
            intArrayOf(
                0x52,
                0x49,
                0x46,
                0x46,
                0x34,
                0x00,
                0x00,
                0x00,
                0x57,
                0x45,
                0x42,
                0x50,
                0x56,
                0x50,
                0x38,
                0x4c,
                0x27,
                0x00,
                0x00,
                0x00,
                0x2f,
                0x01,
                0x40,
                0x00,
                0x00,
                0x1f,
                0x20,
                0x10,
                0x41,
                0xda,
                0x60,
                0xb8,
                0xfd,
                0x55,
                0xd6,
                0x10,
                0x90,
                0x10,
                0x71,
                0xdc,
                0x73,
                0x0d,
                0xe0,
                0xfc,
                0xc7,
                0x09,
                0x28,
                0x1d,
                0xd4,
                0xb4,
                0x6d,
                0xc0,
                0xe2,
                0x37,
                0xe9,
                0x88,
                0xe8,
                0x7f,
                0x1c,
                0x00,
            )
                .map { it.toByte() }
                .toByteArray()
    }
}
