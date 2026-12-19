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
package org.meshtastic.feature.map.terrain.tiles3d

import kotlin.test.Test
import kotlin.test.assertEquals

class TileCachePolicyTest {

    private val now = 1_000L

    private fun policy(cacheControl: String?, age: String? = null, expires: String? = null, date: String? = null) =
        tileCachePolicy(cacheControl, age, expires, date, nowEpochSeconds = now)

    @Test
    fun `no-store and no-cache keep nothing even with a max-age`() {
        assertEquals(TileCachePolicy.DoNotStore, policy("max-age=3600, no-store"))
        assertEquals(TileCachePolicy.DoNotStore, policy("no-cache, max-age=3600"))
    }

    @Test
    fun `max-age counts from the response age`() {
        assertEquals(TileCachePolicy.Store(4000, 4000), policy("public, max-age=3600", age = "600"))
        assertEquals(TileCachePolicy.DoNotStore, policy("max-age=3600", age = "3600"))
    }

    @Test
    fun `private responses may be kept by the app cache`() {
        assertEquals(TileCachePolicy.Store(1060, 1060), policy("private, max-age=60"))
    }

    @Test
    fun `stale-while-revalidate extends the stale window unless must-revalidate`() {
        assertEquals(TileCachePolicy.Store(1060, 1090), policy("max-age=60, stale-while-revalidate=30"))
        assertEquals(
            TileCachePolicy.Store(1060, 1060),
            policy("max-age=60, stale-while-revalidate=30, must-revalidate"),
        )
    }

    @Test
    fun `expires counts from the date header and yields to max-age`() {
        val date = "Sun, 06 Nov 1994 08:49:37 GMT"
        val expires = "Sun, 06 Nov 1994 09:49:37 GMT"
        assertEquals(TileCachePolicy.Store(4600, 4600), policy(null, expires = expires, date = date))
        assertEquals(TileCachePolicy.Store(1010, 1010), policy("max-age=10", expires = expires, date = date))
        assertEquals(TileCachePolicy.DoNotStore, policy(null, expires = "0", date = date))
    }

    @Test
    fun `a response without freshness information is not kept`() {
        assertEquals(TileCachePolicy.DoNotStore, policy(null))
        assertEquals(TileCachePolicy.DoNotStore, policy("private"))
    }

    @Test
    fun `http dates convert to epoch seconds`() {
        // References from `date -u -d`.
        assertEquals(784_111_777L, parseHttpDate("Sun, 06 Nov 1994 08:49:37 GMT"))
        assertEquals(1_709_164_800L, parseHttpDate("Thu, 29 Feb 2024 00:00:00 GMT"))
        assertEquals(4_107_587_415L, parseHttpDate("Mon, 01 Mar 2100 12:30:15 GMT"))
    }
}
