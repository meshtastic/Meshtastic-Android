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
package org.meshtastic.core.takserver.marti

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MartiApiTest {
    @Test
    fun discoveryReturnsOnlyEmptyCollections() {
        val collections =
            mapOf(
                "clientEndPoints" to """{"type":"com.bbn.marti.remote.ClientEndpoint","data":[]}""",
                "missions" to """{"type":"Mission","data":[],"version":"3","nodeId":"meshtastic"}""",
            )
        for ((name, json) in collections) {
            val path = "/Marti/api/$name"
            val get = MartiApi.handle("GET", "$path?secAgo=60")
            assertEquals(200, get.status.value)
            assertEquals(json, get.body)
            assertEquals("application/json; charset=utf-8", get.contentType)
            val head = MartiApi.handle("HEAD", path)
            assertEquals(200, head.status.value)
            assertEquals(json.encodeToByteArray().size, head.contentLength)
            assertNull(head.body)
            val post = MartiApi.handle("POST", path)
            assertEquals(405, post.status.value)
            assertEquals("GET, HEAD", post.allow)
        }
    }

    @Test
    fun otherPathsAreNotServed() {
        for (
        suffix in
        listOf(
            "groups/all",
            "missions/all/invitations",
            "missions/invitations",
            "device/profile/connection",
            "device/profile/tool/Map%20Tools",
            "%6Dissions",
            "missions/..",
            "missions/",
            "/missions",
        )
        ) {
            assertEquals(404, MartiApi.handle("GET", "/Marti/api/$suffix").status.value, suffix)
        }
    }
}
