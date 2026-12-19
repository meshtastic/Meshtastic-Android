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
package org.meshtastic.feature.node.showcase

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class ShowcaseLayoutTest {

    private val now = Instant.fromEpochSeconds(2_000_000_000)
    private val grid = ShowcaseRackGrid(columns = 10, rows = 10, pitch = 0.1f)

    /** Nodes 1 to [count] in showcase order: the connected radio first, the first [online] of them online. */
    private fun mesh(count: Int, online: Int) = (0 until count).map { index ->
        ShowcaseRackNode(num = index + 1, isOnline = index < online, isConnectedRadio = index == 0)
    }

    @Test
    fun `nodes fill the rack in showcase order on one page`() {
        val layout = ShowcaseLayout(grid)

        layout.update(mesh(count = 10, online = 6), now)

        assertEquals((1..10).associateWith { it - 1 }, layout.slots)
        assertEquals(0, layout.overflow)
        assertEquals(1, layout.rackPageCount)
    }

    @Test
    fun `a node that becomes the connected radio on a full rack takes the last node's place`() {
        val layout = ShowcaseLayout(grid, maxRackPages = 1)
        val nodes = mesh(count = 120, online = 120)
        layout.update(nodes, now)
        val before = layout.slots.toMap()
        assertNull(before[110])
        assertEquals(99, before[100])

        val reconnected =
            listOf(ShowcaseRackNode(110, isOnline = true, isConnectedRadio = true)) +
                nodes.filter { it.num != 110 }.map { it.copy(isConnectedRadio = false) }
        layout.update(reconnected, now)

        assertEquals(before - 100 + (110 to 99), layout.slots)
        assertEquals(20, layout.overflow)
    }

    @Test
    fun `five hundred nodes page through the rack and overflow when it is full`() {
        val layout = ShowcaseLayout(grid, maxRackPages = 4)
        layout.update(mesh(count = 500, online = 300), now)

        assertEquals(4, layout.rackPageCount)
        assertEquals(400, layout.slots.size)
        assertEquals(100, layout.overflow)
        assertEquals((0 until 100).associateWith { it + 301 }, layout.rackPage(3))

        val roomy = ShowcaseLayout(grid, maxRackPages = 6)
        roomy.update(mesh(count = 500, online = 300), now)

        assertEquals(0, roomy.overflow)
        assertEquals(5, roomy.rackPageCount)
    }

    @Test
    fun `nodes keep their places and a new node takes the first free one`() {
        val layout = ShowcaseLayout(grid)
        val nodes = mesh(count = 60, online = 20)
        layout.update(nodes, now)
        val before = layout.slots.toMap()

        val reordered = listOf(nodes[0]) + nodes.drop(1).filter { it.num != 45 }.reversed()
        layout.update(reordered, now + 5.seconds)

        assertEquals(before - 45, layout.slots)

        layout.update(reordered + ShowcaseRackNode(999, isOnline = false), now + 10.seconds)

        assertEquals(44, layout.slots[999])
    }

    @Test
    fun `online and offline change only after the hysteresis`() {
        val layout = ShowcaseLayout(grid)
        fun heard(online: Boolean, afterSeconds: Int) =
            layout.update(listOf(ShowcaseRackNode(1, isOnline = online)), now + afterSeconds.seconds)

        heard(online = true, afterSeconds = 0)
        assertTrue(layout.isOnline(1))
        heard(online = false, afterSeconds = 10)
        heard(online = false, afterSeconds = 10 + 119)
        assertTrue(layout.isOnline(1))
        heard(online = false, afterSeconds = 10 + 120)
        assertFalse(layout.isOnline(1))
    }

    @Test
    fun `a blip back online that does not last leaves the node offline`() {
        val layout = ShowcaseLayout(grid)
        fun heard(online: Boolean, afterSeconds: Int) =
            layout.update(listOf(ShowcaseRackNode(1, isOnline = online)), now + afterSeconds.seconds)

        heard(online = false, afterSeconds = 0)
        heard(online = true, afterSeconds = 400)
        heard(online = false, afterSeconds = 410)
        heard(online = true, afterSeconds = 525)
        assertFalse(layout.isOnline(1))
    }

    @Test
    fun `the room's rack is four rows of fourteen cells seen from the seat`() {
        val rack = ShowcaseRackGrid.forRoom(ShowcaseRoomGeometry.defaultPose(ShowcaseAnchor.WALL_RACK))

        // The rack is sqrt(1 + 2.555^2) = 2.7437 m from the eye, so cells are 0.06 * 1.15 * 2.7437 = 0.1893 m apart.
        assertEquals(14, rack.columns)
        assertEquals(4, rack.rows)
        assertEquals(0.1893f, rack.pitch, 1e-4f)
    }

    @Test
    fun `a cell is found under its own center with row zero at the top`() {
        for (index in listOf(0, 9, 50, 99)) {
            assertEquals(index, grid.cellAt(grid.centerOfCell(index)))
        }
        assertEquals(ShowcaseVec2(-0.45f, 0.45f), grid.centerOfCell(0).let { ShowcaseVec2(it.x.r(), it.y.r()) })
        assertNull(grid.cellAt(ShowcaseVec2(10f, 0f)))
        assertNull(grid.cellAt(ShowcaseVec2(-0.51f, 0f)))
    }

    @Test
    fun `a rack cell sits on the face of a rack hung on a side wall whatever its page`() {
        val quarterTurn = kotlin.math.sqrt(0.5f)
        val rack = ShowcasePose(ShowcaseVec3(-1.7f, 2.0f, -1.0f), ShowcaseRotation(0f, quarterTurn, 0f, quarterTurn))

        // Turned a quarter about +Y the rack faces +X, so its own +X runs along the room's -Z.
        val pose = ShowcasePlacement.rackPose(slot = 101, grid, rack)

        assertEquals(
            ShowcaseVec3(-1.7f, 2.45f, -0.65f),
            pose.position.let { ShowcaseVec3(it.x.r(), it.y.r(), it.z.r()) },
        )
        assertEquals(1f, pose.forward.x, 1e-4f)
    }

    private fun Float.r(): Float = kotlin.math.round(this * 1000f) / 1000f
}
