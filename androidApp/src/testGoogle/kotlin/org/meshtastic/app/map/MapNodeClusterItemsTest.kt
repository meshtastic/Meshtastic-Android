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
package org.meshtastic.app.map

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.model.Node
import org.meshtastic.proto.Position
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MapNodeClusterItemsTest {

    @Test
    fun `node changes refresh cluster items`() {
        val node = testNodes(count = 1).single()
        val before = buildNodeClusterItems(listOf(node), myNodeNum = null)
        val renamed = node.copy(user = node.user.newBuilder().also { wb -> wb.short_name = "NEW" }.build())
        val after = buildNodeClusterItems(listOf(renamed), myNodeNum = null)

        assertEquals(node.user.short_name, before.single().title)
        assertEquals("NEW", after.single().title)
    }

    @Test
    fun `nodes at one spot become one item that carries every member`() {
        val spot = testNodes(count = 1).single().position
        val nodes = testNodes(count = 4).mapIndexed { i, node -> if (i < 3) node.copy(position = spot) else node }

        val items = buildNodeClusterItems(nodes, myNodeNum = 2)

        assertEquals(2, items.size)
        val stack = items.first()
        assertEquals(2, stack.node.num)
        assertEquals(listOf(1, 2, 3), stack.stackMembers.map { it.node.num })
        assertTrue(items.last().stackMembers.isEmpty())
    }

    @Test
    fun `minute tick advances at the next minute boundary`() = runTest {
        val startSeconds = FIXED_MINUTE * 60 + 30
        val observedTicks = mutableListOf<Long>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            minuteTicks { startSeconds + testScheduler.currentTime / 1_000 }.take(2).toList(observedTicks)
        }

        runCurrent()
        assertEquals(listOf(FIXED_MINUTE), observedTicks)

        advanceTimeBy(29_999)
        runCurrent()
        assertEquals(listOf(FIXED_MINUTE), observedTicks)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(FIXED_MINUTE, FIXED_MINUTE + 1), observedTicks)
    }

    private fun testNodes(count: Int): List<Node> = List(count) { index ->
        Node(
            num = index + 1,
            user =
            User.Builder()
                .also { wb ->
                    wb.id = "!${index + 1}"
                    wb.long_name = "Node ${index + 1}"
                    wb.short_name = "N$index"
                }
                .build(),
            position =
            Position.Builder()
                .also { wb ->
                    // About 11 m apart, so no two fall within the 5 m that stacks nodes.
                    wb.latitude_i = 210_000_000 + index * 1_000
                    wb.longitude_i = -1_570_000_000 + index * 1_000
                    wb.time = 1_700_000_000
                }
                .build(),
        )
    }

    private companion object {
        const val FIXED_MINUTE = 123L
    }
}
