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

import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.xr.TablePointer
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TablePlateTest {
    private val transform =
        SpatialModelTransform(SpatialFrame(GeoBounds(45.0, -122.0, 45.1, -121.9)), 0.0, maxElevation = 100.0)

    // Northeast of the middle, inside the round map.
    private val place = LatLon(45.07, -121.93)

    @Test
    fun `a tap on an unturned wheel lands on the place drawn under it`() {
        val drawn = transform.position(place, 0.0)

        val hit = assertNotNull(groundAt(transform, drawn.x, drawn.z, yaw = 0f))

        assertEquals(place.latitude, hit.latitude, 1e-6)
        assertEquals(place.longitude, hit.longitude, 1e-6)
    }

    @Test
    fun `a tap on a wheel turned a quarter lands on the place the turn carried there`() {
        val drawn = transform.position(place, 0.0)
        // A quarter turn about +y carries a ground point at (x, z) to (z, -x) on the plate.
        val hit = assertNotNull(groundAt(transform, drawn.z, -drawn.x, yaw = (PI / 2).toFloat()))

        assertEquals(place.latitude, hit.latitude, 1e-6)
        assertEquals(place.longitude, hit.longitude, 1e-6)
    }

    @Test
    fun `a tap on the ring past the round map finds no place`() {
        assertNull(groundAt(transform, transform.diskRadius + 0.01f, 0f, yaw = 0f))
    }

    @Test
    fun `a pinch let go where it went down is a tap at that point`() {
        val taps = TableTaps(slop = 0.02f)
        taps.on(TablePointer(hand = 1, TablePointer.Action.Down, x = 0.1f, z = 0.2f))

        assertEquals(0.1f to 0.2f, taps.on(TablePointer(hand = 1, TablePointer.Action.Up, x = 0.11f, z = 0.2f)))
    }

    @Test
    fun `a pinch that strays past the slop is a drag even if it comes back`() {
        val taps = TableTaps(slop = 0.02f)
        taps.on(TablePointer(hand = 0, TablePointer.Action.Down, x = 0f, z = 0f))
        taps.on(TablePointer(hand = 0, TablePointer.Action.Move, x = 0.2f, z = 0f))

        assertNull(taps.on(TablePointer(hand = 0, TablePointer.Action.Up, x = 0f, z = 0f)))
    }

    @Test
    fun `a canceled pinch is no tap even where it went down`() {
        val taps = TableTaps(slop = 0.02f)
        taps.on(TablePointer(hand = 1, TablePointer.Action.Down, x = 0.1f, z = 0.2f))

        assertNull(taps.on(TablePointer(hand = 1, TablePointer.Action.Cancel, x = 0.1f, z = 0.2f)))
        assertNull(taps.on(TablePointer(hand = 1, TablePointer.Action.Up, x = 0.1f, z = 0.2f)))
    }
}
