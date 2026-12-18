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
package org.meshtastic.core.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.TestTimeSource

class NewNodeDigestTest {

    @Test
    fun `a node right after a post joins it before the platform lists the post`() {
        val clock = TestTimeSource()
        val digest = NewNodeDigest(clock)

        digest.add(entry(1), listed = false)
        val second = digest.add(entry(2), listed = false)

        assertEquals(listOf(2, 1), second.nodes.map { it.num }, "an unlisted post just made is still showing")

        clock += NewNodeDigest.SHOWING_GRACE
        val third = digest.add(entry(3), listed = false)

        assertEquals(listOf(3), third.nodes.map { it.num }, "past the grace an unlisted post was cleared")
    }

    private fun entry(num: Int) = NewNodeDigest.Entry(num, "New node seen: S$num", "Long $num")
}
