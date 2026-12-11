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
package org.meshtastic.app.map.component

import org.meshtastic.core.model.Node
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals

class NodeSpokenNameTest {

    private fun node(longName: String, shortName: String) = Node(
        num = 0x2a,
        user =
        User.Builder()
            .also { wb ->
                wb.long_name = longName
                wb.short_name = shortName
            }
            .build(),
    )

    @Test
    fun `a node with no long name is read by its short name`() {
        assertEquals("ABC", node(longName = "", shortName = "ABC").spokenName())
    }

    @Test
    fun `a node with no name at all is read by its node id`() {
        assertEquals("!0000002a", node(longName = " ", shortName = "").spokenName())
    }
}
