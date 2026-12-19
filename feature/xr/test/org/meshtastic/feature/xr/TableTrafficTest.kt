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

import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialPacketEvent
import org.meshtastic.feature.map.terrain.spatial.SpatialPulse
import org.meshtastic.feature.map.terrain.spatial.SpatialTraffic
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TableTrafficTest {
    private val a = Vec3(x = 0.1f, y = 0f, z = 0f)
    private val b = Vec3(x = 0.2f, y = 0f, z = 0f)

    private fun pulse(id: Long, at: Vec3) = SpatialPulse(id, at, size = 1f, rxSnr = null)

    @Test
    fun `a pulse launched inside the gap stays silent and one after it sounds`() {
        val cues = PulseCues(gapSeconds = 2.0)
        assertEquals(a, cues.cue(listOf(pulse(1, a)), nowSeconds = 10.0))
        assertNull(cues.cue(listOf(pulse(1, a), pulse(2, b)), nowSeconds = 11.9))
        assertEquals(b, cues.cue(listOf(pulse(3, b)), nowSeconds = 12.0))
    }

    @Test
    fun `a pulse still flying does not sound again once the gap has passed`() {
        val cues = PulseCues(gapSeconds = 2.0)
        cues.cue(listOf(pulse(1, a)), nowSeconds = 10.0)
        assertNull(cues.cue(listOf(pulse(1, b)), nowSeconds = 13.0))
    }

    @Test
    fun `a pulse sets off from the sender toward the connected radio only once both are on the table`() {
        val offTable = LatLon(50.0, 50.0)
        val pins = TrafficPins { if (it == offTable) null else Vec3(it.longitude.toFloat(), 0f, it.latitude.toFloat()) }
        val traffic = SpatialTraffic(pins).apply { connectedNodeNum = RADIO }
        val heard = SpatialPacketEvent(from = SENDER, hopsTraveled = 0, viaMqtt = false, rxSnr = null)

        pins.take(TableTrafficPacket(heard, offTable, RADIO, LatLon(0.0, 0.0)))
        traffic.handle(heard, nowSeconds = 0.0)
        assertTrue(traffic.step(0.0).pulses.isEmpty())

        val other = heard.copy(from = OTHER)
        pins.take(TableTrafficPacket(other, LatLon(0.0, 0.3), RADIO, LatLon(0.0, 0.0)))
        traffic.handle(other, nowSeconds = 1.0)
        assertEquals(Vec3(x = 0.3f, y = 0f, z = 0f), traffic.step(1.0).pulses.single().position)
    }

    private companion object {
        const val RADIO = 1
        const val SENDER = 2
        const val OTHER = 3
    }
}
