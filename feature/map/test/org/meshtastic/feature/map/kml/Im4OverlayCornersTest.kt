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

package org.meshtastic.feature.map.kml

import org.meshtastic.kim4.Im4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class Im4OverlayCornersTest {
    @Test
    fun `an image across the 180th meridian keeps its east corners east of its west ones`() {
        val document = assertNotNull(Im4.decode("83fd25413fd3464ec56baca5ae698b0b".hexToByteArray()).documentOrNull)

        val corners = assertNotNull(document.overlayCornersOrNull(-170_000_000, 1_790_000_000, -1_790_000_000))

        assertEquals(179.0, corners.topLeft.longitude, absoluteTolerance = 1e-9)
        assertEquals(181.0, corners.topRight.longitude, absoluteTolerance = 1e-9)
        assertEquals(181.0, corners.bottomRight.longitude, absoluteTolerance = 1e-9)
    }
}
