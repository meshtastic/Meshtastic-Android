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
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.xr.NodeMarker
import org.meshtastic.feature.xr.TablePointer
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TablePlateTest {
    // At three times its size a label is 0.10 wide and stands from 0.041 to 0.077 over its node's foot.
    private val aimed = marker(id = 1, x = 0f, z = 0f)
    private val behind = marker(id = 2, x = 0.04f, z = -0.015f)

    private fun marker(id: Long, x: Float, z: Float) =
        NodeMarker(SpatialNodeSnapshot(id, LatLon(0.0, 0.0), shortName = "N$id"), foot = Vec3(x, 0f, z))

    /** A ray from in front and above at 45 degrees, 0.06 up as it passes over [z], landing 0.08 behind it. */
    private fun aimAt(x: Float, z: Float) = TableRay(from = Vec3(x, 0.96f, z + 0.9f), to = Vec3(x, -0.02f, z - 0.08f))

    private fun pick(markers: List<NodeMarker>, ray: TableRay) = nodeOnRay(markers, ray, grow = 3f, reach = 0.02f)

    @Test
    fun `a tap near the end of a label picks its node and not the one whose label is behind it`() {
        assertEquals(1L, pick(listOf(behind, aimed), aimAt(x = 0.04f, z = 0f)))
    }

    @Test
    fun `a tap through two labels picks the one in front though its node stands further aside`() {
        val front = marker(id = 3, x = 0.04f, z = 0f)
        val back = marker(id = 4, x = 0f, z = -0.0005f)

        assertEquals(3L, pick(listOf(back, front), aimAt(x = 0f, z = 0f)))
    }

    @Test
    fun `a tap near the end of a label on a wheel turned a quarter picks the node the turn carried there`() {
        // A quarter turn about +y carries a ground point at (x, z) to (z, -x) on the plate.
        val carried = marker(id = 3, x = 0.3f, z = 0f)

        assertEquals(3L, pick(listOf(aimed, carried), aimAt(x = 0.04f, z = -0.3f).onWheel((PI / 2).toFloat())))
    }

    @Test
    fun `a tap past every pin's reach picks no node`() {
        assertNull(pick(listOf(aimed, behind), aimAt(x = 0.12f, z = 0f)))
    }

    @Test
    fun `a pinch let go where it went down is a tap`() {
        val taps = TableTaps(slop = 0.02f)
        taps.on(TablePointer(hand = 1, TablePointer.Action.Down, x = 0.1f, z = 0.2f))

        assertTrue(taps.on(TablePointer(hand = 1, TablePointer.Action.Up, x = 0.11f, z = 0.2f)))
    }

    @Test
    fun `a pinch that strays past the slop is a drag even if it comes back`() {
        val taps = TableTaps(slop = 0.02f)
        taps.on(TablePointer(hand = 0, TablePointer.Action.Down, x = 0f, z = 0f))
        taps.on(TablePointer(hand = 0, TablePointer.Action.Move, x = 0.2f, z = 0f))

        assertFalse(taps.on(TablePointer(hand = 0, TablePointer.Action.Up, x = 0f, z = 0f)))
    }

    @Test
    fun `a canceled pinch is no tap even where it went down`() {
        val taps = TableTaps(slop = 0.02f)
        taps.on(TablePointer(hand = 1, TablePointer.Action.Down, x = 0.1f, z = 0.2f))

        assertFalse(taps.on(TablePointer(hand = 1, TablePointer.Action.Cancel, x = 0.1f, z = 0.2f)))
        assertFalse(taps.on(TablePointer(hand = 1, TablePointer.Action.Up, x = 0.1f, z = 0.2f)))
    }
}
