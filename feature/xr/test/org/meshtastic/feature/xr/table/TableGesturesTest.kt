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
import org.meshtastic.feature.xr.TablePointer
import org.meshtastic.feature.xr.TablePointer.Action
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TableGesturesTest {
    // On the equator 0.001 degrees of longitude is about 111 m.
    private val near = SpatialNodeSnapshot(id = 1, coordinate = LatLon(0.0, 0.001))
    private val far = SpatialNodeSnapshot(id = 2, coordinate = LatLon(0.0, 0.003))

    @Test
    fun `a tap picks the nearest node within reach`() {
        assertEquals(1L, nodeAtTap(listOf(far, near), LatLon(0.0, 0.0), reachMeters = 500.0)?.id)
    }

    @Test
    fun `a tap on open ground picks no node`() {
        assertNull(nodeAtTap(listOf(near, far), LatLon(0.0, 0.0), reachMeters = 100.0))
    }

    @Test
    fun `a second node completes a line of sight check and any other pick starts over`() {
        assertEquals(listOf(1L, 2L), nextLinkPicks(listOf(1L), 2L))
        assertEquals(listOf(3L), nextLinkPicks(listOf(1L, 2L), 3L))
        // The same node twice is one end, not a link from a node to itself.
        assertEquals(listOf(1L), nextLinkPicks(listOf(1L), 1L))
    }

    @Test
    fun `a pinch zooms by the start zoom times its magnification up to the full circle's limit`() {
        assertEquals(3.0, pinchedZoom(start = 1.5, magnification = 2.0, fullRadiusMeters = 4_000.0), 1e-9)
        // A 4 km circle zooms at most to 1 km, a zoom of 4.
        assertEquals(4.0, pinchedZoom(start = 2.0, magnification = 3.0, fullRadiusMeters = 4_000.0), 1e-9)
    }

    @Test
    fun `two hands spreading to twice their span magnify by two`() {
        val pinch = TablePinch()
        assertEquals(PinchStep.None, pinch.on(TablePointer(0, Action.Down, 0f, 0f)))
        assertEquals(PinchStep.Scale(1.0), pinch.on(TablePointer(1, Action.Down, 0.25f, 0f)))

        assertEquals(PinchStep.Scale(2.0), pinch.on(TablePointer(1, Action.Move, 0.5f, 0f)))
    }

    @Test
    fun `a second pinch starts from its own span not the first one's`() {
        val pinch = TablePinch()
        pinch.on(TablePointer(0, Action.Down, 0f, 0f))
        pinch.on(TablePointer(1, Action.Down, 0.1f, 0f))
        pinch.on(TablePointer(1, Action.Move, 0.4f, 0f))

        assertEquals(PinchStep.End, pinch.on(TablePointer(1, Action.Up, 0.4f, 0f)))
        pinch.on(TablePointer(1, Action.Down, 0.2f, 0f))

        assertEquals(PinchStep.Scale(2.0), pinch.on(TablePointer(1, Action.Move, 0.4f, 0f)))
    }

    @Test
    fun `a third hand neither joins nor ends the pinch`() {
        val pinch = TablePinch()
        pinch.on(TablePointer(0, Action.Down, 0f, 0f))
        pinch.on(TablePointer(1, Action.Down, 0.1f, 0f))

        assertEquals(PinchStep.None, pinch.on(TablePointer(2, Action.Down, 0.5f, 0f)))
        assertEquals(PinchStep.None, pinch.on(TablePointer(2, Action.Up, 0.5f, 0f)))
        assertEquals(PinchStep.Scale(2.0), pinch.on(TablePointer(1, Action.Move, 0.2f, 0f)))
    }

    @Test
    fun `lifting a hand that never pressed leaves the pinch going`() {
        val pinch = TablePinch()
        pinch.on(TablePointer(0, Action.Down, 0f, 0f))
        pinch.on(TablePointer(1, Action.Down, 0.1f, 0f))

        assertEquals(PinchStep.None, pinch.on(TablePointer(7, Action.Up, 0.3f, 0f)))
        assertEquals(PinchStep.Scale(4.0), pinch.on(TablePointer(1, Action.Move, 0.4f, 0f)))
    }

    @Test
    fun `hands that start together pinch from their first span apart`() {
        val pinch = TablePinch()
        pinch.on(TablePointer(0, Action.Down, 0f, 0f))

        assertEquals(PinchStep.None, pinch.on(TablePointer(1, Action.Down, 0f, 0f)))
        assertEquals(PinchStep.Scale(1.0), pinch.on(TablePointer(1, Action.Move, 0.1f, 0f)))
        assertEquals(PinchStep.Scale(2.0), pinch.on(TablePointer(1, Action.Move, 0.2f, 0f)))
    }

    @Test
    fun `a canceled hand ends the pinch and frees its place`() {
        val pinch = TablePinch()
        pinch.on(TablePointer(0, Action.Down, 0f, 0f))
        pinch.on(TablePointer(1, Action.Down, 0.1f, 0f))

        assertEquals(PinchStep.End, pinch.on(TablePointer(1, Action.Cancel, 0.1f, 0f)))
        assertEquals(PinchStep.Scale(1.0), pinch.on(TablePointer(2, Action.Down, 0.3f, 0f)))
    }
}
