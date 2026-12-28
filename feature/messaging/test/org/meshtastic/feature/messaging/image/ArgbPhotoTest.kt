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

package org.meshtastic.feature.messaging.image

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class ArgbPhotoTest {
    @Test
    fun eachQuarterTurnMovesThePixelsClockwise() {
        // 1 2 3
        // 4 5 6
        val photo = ArgbPhoto(3, 2, intArrayOf(1, 2, 3, 4, 5, 6))
        val turns =
            listOf(
                Triple(1, 2, intArrayOf(4, 1, 5, 2, 6, 3)),
                Triple(2, 3, intArrayOf(6, 5, 4, 3, 2, 1)),
                Triple(3, 2, intArrayOf(3, 6, 2, 5, 1, 4)),
            )

        turns.forEach { (quarterTurns, width, argb) ->
            val turned = photo.turned(quarterTurns)
            assertEquals(width, turned.width, "Width after $quarterTurns turns")
            assertContentEquals(argb, turned.argb, "Pixels after $quarterTurns turns")
        }
    }
}
