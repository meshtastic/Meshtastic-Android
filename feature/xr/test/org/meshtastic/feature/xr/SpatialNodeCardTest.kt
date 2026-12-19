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
package org.meshtastic.feature.xr

import org.meshtastic.core.model.Node
import org.meshtastic.proto.Position
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpatialNodeCardTest {
    private fun position(build: Position.Builder.() -> Unit = {}): Position = Position.Builder()
        .apply {
            latitude_i = 476_000_000
            longitude_i = -1_223_300_000
        }
        .apply(build)
        .build()

    private fun card(node: Node, ourNodeNum: Int? = 1) = assertNotNull(spatialNodeCard(node, ourNodeNum))

    @Test
    fun `the connected radio shows no hops and no signal`() {
        val card = card(Node(num = 1, position = position(), hopsAway = 0, snr = 6.5f))

        assertTrue(card.isConnectedRadio)
        assertNull(card.hops)
        assertNull(card.snr)
    }

    @Test
    fun `hops read as MQTT first then direct then a count and nothing when unknown`() {
        fun hops(hopsAway: Int, viaMqtt: Boolean = false) =
            card(Node(num = 2, position = position(), hopsAway = hopsAway, viaMqtt = viaMqtt)).hops

        assertEquals(SpatialNodeHops.Mqtt, hops(0, viaMqtt = true))
        assertEquals(SpatialNodeHops.Mqtt, hops(-1, viaMqtt = true))
        assertEquals(SpatialNodeHops.Direct, hops(0))
        assertEquals(SpatialNodeHops.Relayed(3), hops(3))
        assertNull(hops(-1))
    }

    @Test
    fun `a node with no signal reading shows none and zero is a reading`() {
        assertNull(card(Node(num = 2, position = position())).snr)
        assertEquals(0f, card(Node(num = 2, position = position(), snr = 0f)).snr)
    }

    @Test
    fun `altitude is shown only when the position reports one`() {
        assertNull(card(Node(num = 2, position = position())).altitudeMeters)
        assertNull(card(Node(num = 2, position = position { altitude = 0 })).altitudeMeters)
        assertEquals(1_250, card(Node(num = 2, position = position { altitude = 1_250 })).altitudeMeters)
    }

    @Test
    fun `a position sent at reduced precision is marked approximate`() {
        assertTrue(card(Node(num = 2, position = position { precision_bits = 32 })).isPrecise)
        assertTrue(card(Node(num = 2, position = position())).isPrecise)
        assertFalse(card(Node(num = 2, position = position { precision_bits = 13 })).isPrecise)
    }

    @Test
    fun `a node with no position has no card`() {
        assertNull(spatialNodeCard(Node(num = 2), ourNodeNum = 1))
    }
}
