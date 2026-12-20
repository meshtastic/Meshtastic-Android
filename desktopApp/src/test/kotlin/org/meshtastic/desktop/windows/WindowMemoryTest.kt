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
package org.meshtastic.desktop.windows

import org.meshtastic.core.model.Node
import org.meshtastic.core.navigation.PanelTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WindowMemoryTest {

    @Test
    fun `every panel target reopens from the deep link path it saved`() {
        val targets = listOf(PanelTarget.Map, PanelTarget.Chat("0!a1b2c3d4"), PanelTarget.Node(305419896))

        assertEquals(targets, targets.map { panelTargetOf(it.deepLinkPath) })
    }

    @Test
    fun `a path no panel opens on reopens nothing`() {
        listOf("messages/", "nodes/abc", "connections", "map?waypointId=3", "").forEach {
            assertNull(panelTargetOf(it), it)
        }
    }

    @Test
    fun `a corrupt board placement falls back to the default and opacity never drops below the floor`() {
        assertEquals(BoardPlacement.DEFAULT, BoardPlacement.decode("garbage"))
        assertEquals(BoardPlacement.DEFAULT, BoardPlacement.decode(null))
        assertEquals(BoardPlacement(10f, 20f, MIN_BOARD_OPACITY, false), BoardPlacement.decode("10.0,20.0,0.0,false"))
    }

    @Test
    fun `saved bounds survive a round trip and reject a short record`() {
        val bounds = SavedBounds(480f, 720f, Float.NaN, Float.NaN)

        assertEquals(bounds, SavedBounds.decode(bounds.encode()))
        assertNull(SavedBounds.decode("480.0,720.0"))
    }

    @Test
    fun `the opacity button steps down to the floor and wraps back to opaque`() {
        val seen = generateSequence(1f) { nextBoardOpacity(it) }.take(5).toList()

        assertEquals(listOf(1f, 0.8f, 0.6f, 0.4f, 1f), seen)
    }

    @Test
    fun `the tracker follows the most recently heard node that is not ours`() {
        val nodes = listOf(Node(num = 1, lastHeard = 900), Node(num = 2, lastHeard = 500), Node(num = 3, lastHeard = 0))

        assertEquals(2, lastHeardOther(nodes, ourNum = 1))
        assertNull(lastHeardOther(listOf(Node(num = 3, lastHeard = 0)), ourNum = 1))
    }
}
