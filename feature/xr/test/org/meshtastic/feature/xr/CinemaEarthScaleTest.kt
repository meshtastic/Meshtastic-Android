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

import kotlin.test.Test
import kotlin.test.assertEquals

/** The live Earth must stay inside the room's opaque sky dome or the dome hides it and its controls. */
class CinemaEarthScaleTest {

    @Test
    fun `the globe is shrunk so its air's edge is 0_9 of the 150 m dome away`() {
        // Air edge radius over globe distance: (6371 + 70) / (6371 + 420) = 0.948461. The edge is tangent at
        // 1200 * sqrt(1 - 0.948461^2) = 380.272 m, and 0.9 * 150 / 380.272 = 0.355009.
        assertEquals(0.355009f, earthScale(ROOM_DOME_RADIUS), TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 1e-4f
    }
}
