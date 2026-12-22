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
package org.meshtastic.app.xr

import org.meshtastic.core.model.DataPacket
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.proto.BoundingBox
import org.meshtastic.proto.Waypoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpatialWaypointsTest {
    private val now = 1_000L

    private fun packet(build: Waypoint.Builder.() -> Unit) =
        DataPacket(to = "!abcdabcd", channel = 0, waypoint = Waypoint.Builder().apply(build).build())

    @Test
    fun `a waypoint's position is the proto's tenth of a microdegree scaled to degrees`() {
        val shown =
            spatialWaypoints(
                listOf(
                    packet {
                        id = 1
                        latitude_i = 475_000_000
                        longitude_i = -1_223_000_000
                        name = "Camp"
                    },
                ),
                now,
                myNodeNum = null,
                showWaypoints = true,
            )

        assertEquals(47.5, shown.single().coordinate.latitude, 1e-9)
        assertEquals(-122.3, shown.single().coordinate.longitude, 1e-9)
        assertEquals("Camp", shown.single().name)
    }

    @Test
    fun `an unset icon is the pushpin and a chosen one is kept`() {
        val shown =
            spatialWaypoints(
                listOf(
                    packet {
                        id = 1
                        latitude_i = 1
                        longitude_i = 1
                        icon = 0
                    },
                    packet {
                        id = 2
                        latitude_i = 1
                        longitude_i = 1
                        icon = 0x1F3E0
                    },
                ),
                now,
                myNodeNum = null,
                showWaypoints = true,
            )

        assertEquals(listOf("📍", "🏠"), shown.map { it.icon })
    }

    @Test
    fun `an expired waypoint is absent and one with no expiry stays`() {
        val shown =
            spatialWaypoints(
                listOf(
                    packet {
                        id = 1
                        latitude_i = 1
                        longitude_i = 1
                        expire = 500
                    },
                    packet {
                        id = 2
                        latitude_i = 1
                        longitude_i = 1
                        expire = 2_000
                    },
                    packet {
                        id = 3
                        latitude_i = 1
                        longitude_i = 1
                        expire = 0
                    },
                ),
                now,
                myNodeNum = null,
                showWaypoints = true,
            )

        assertEquals(listOf(2, 3), shown.map { it.id })
    }

    @Test
    fun `two transmissions of one waypoint show the newest`() {
        val shown =
            spatialWaypoints(
                listOf(
                    packet {
                        id = 7
                        latitude_i = 1
                        longitude_i = 1
                        name = "old"
                    },
                    packet {
                        id = 7
                        latitude_i = 2
                        longitude_i = 2
                        name = "new"
                    },
                ),
                now,
                myNodeNum = null,
                showWaypoints = true,
            )

        assertEquals(listOf("new"), shown.map { it.name })
    }

    @Test
    fun `no radius means no circle fence and an inverted box is made right way round`() {
        val box =
            BoundingBox.Builder()
                .also {
                    it.latitude_south_i = 480_000_000
                    it.latitude_north_i = 470_000_000
                    it.longitude_west_i = -1_220_000_000
                    it.longitude_east_i = -1_230_000_000
                }
                .build()
        val shown =
            spatialWaypoints(
                listOf(
                    packet {
                        id = 1
                        latitude_i = 475_000_000
                        longitude_i = -1_225_000_000
                        geofence_radius = 0
                        bounding_box = box
                    },
                ),
                now,
                myNodeNum = null,
                showWaypoints = true,
            )

        assertNull(shown.single().fenceRadiusMeters)
        assertEquals(GeoBounds(south = 47.0, west = -123.0, north = 48.0, east = -122.0), shown.single().fenceBox)
    }

    @Test
    fun `a radius gives a circle fence and a waypoint with neither has no fence`() {
        val shown =
            spatialWaypoints(
                listOf(
                    packet {
                        id = 1
                        latitude_i = 1
                        longitude_i = 1
                        geofence_radius = 250
                    },
                    packet {
                        id = 2
                        latitude_i = 1
                        longitude_i = 1
                    },
                ),
                now,
                myNodeNum = null,
                showWaypoints = true,
            )

        assertEquals(250, shown[0].fenceRadiusMeters)
        assertNull(shown[0].fenceBox)
        assertNull(shown[1].fenceRadiusMeters)
        assertNull(shown[1].fenceBox)
    }

    @Test
    fun `the 2D map's waypoint filter hides them all and one without a position is skipped`() {
        val packets =
            listOf(
                packet {
                    id = 1
                    latitude_i = 1
                    longitude_i = 1
                },
                packet { id = 2 },
            )

        assertTrue(spatialWaypoints(packets, now, myNodeNum = null, showWaypoints = false).isEmpty())
        assertEquals(listOf(1), spatialWaypoints(packets, now, myNodeNum = null, showWaypoints = true).map { it.id })
    }
}
