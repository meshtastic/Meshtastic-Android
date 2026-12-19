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
package org.meshtastic.feature.map.terrain.spatial

import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpatialTrafficTest {
    private class FakeScene(
        val pins: Map<Int, Vec3> = emptyMap(),
        val antennas: Map<Int, Vec3> = emptyMap(),
        val glow: Map<Int, Float> = emptyMap(),
    ) : SpatialTrafficScene {
        override fun pinPosition(nodeNum: Int): Vec3? = pins[nodeNum]

        override fun antennaPosition(nodeNum: Int): Vec3? = antennas[nodeNum]

        override fun baseGlow(nodeNum: Int): Float = glow[nodeNum] ?: 0f
    }

    private val origin = Vec3(0f, 0f, 0f)
    private val radio = 1
    private val sender = 7

    private fun heard(from: Int, hops: Int? = 0, viaMqtt: Boolean = false) =
        SpatialPacketEvent(from = from, hopsTraveled = hops, viaMqtt = viaMqtt, rxSnr = 5.5f)

    private fun traffic(scene: SpatialTrafficScene, connected: Int? = radio) =
        SpatialTraffic(scene).apply { connectedNodeNum = connected }

    private fun twoPins(distance: Float) = FakeScene(pins = mapOf(sender to origin, radio to Vec3(distance, 0f, 0f)))

    @Test
    fun `pulses burst then trickle`() {
        val limiter = PulseRateLimiter(capacity = 6.0, refillPerSecond = 6.0, perSenderIntervalSeconds = 0.3)
        val admitted = (0 until 30).count { limiter.admit(it, 100.0, highTraffic = false) }
        assertEquals(6, admitted)
        assertEquals(24, limiter.dropped)
        assertTrue(limiter.admit(99, 101.0, highTraffic = false))
    }

    @Test
    fun `a sender pulses at most every third of a second`() {
        val limiter = PulseRateLimiter()
        assertTrue(limiter.admit(7, 10.0, highTraffic = false))
        assertFalse(limiter.admit(7, 10.1, highTraffic = false))
        assertTrue(limiter.admit(7, 10.4, highTraffic = false))
    }

    @Test
    fun `high traffic stops all pulses`() {
        val limiter = PulseRateLimiter()
        assertFalse(limiter.admit(1, 0.0, highTraffic = true))
        assertTrue(limiter.admit(1, 1.0, highTraffic = false))
    }

    @Test
    fun `glow tiers follow last heard`() {
        val now = 1_000_000L
        assertEquals(NodeActivityGlow.Tier.OFF, NodeActivityGlow.tier(null, now))
        assertEquals(NodeActivityGlow.Tier.LIVE, NodeActivityGlow.tier(now - 30, now))
        assertEquals(NodeActivityGlow.Tier.RECENT, NodeActivityGlow.tier(now - 60, now))
        assertEquals(NodeActivityGlow.Tier.RECENT, NodeActivityGlow.tier(now - 899, now))
        assertEquals(NodeActivityGlow.Tier.STALE, NodeActivityGlow.tier(now - 900, now))
        assertEquals(NodeActivityGlow.Tier.OFF, NodeActivityGlow.tier(now - 7_200, now))
        assertTrue(
            NodeActivityGlow.baseOpacity(NodeActivityGlow.Tier.LIVE) >
                NodeActivityGlow.baseOpacity(NodeActivityGlow.Tier.RECENT),
        )
    }

    @Test
    fun `a boost fades within seconds`() {
        assertEquals(1f, NodeActivityGlow.boost(0.0, 0.0, 1f))
        assertTrue(NodeActivityGlow.boost(0.0, 6.0, 1f) < NodeActivityGlow.BOOST_FLOOR)
        assertEquals(0.8f, NodeActivityGlow.opacity(base = 0.2f, boost = 0.8f))
        assertEquals(0.9f, NodeActivityGlow.opacity(base = 0.9f, boost = 0.1f))
        assertEquals(1.4f, NodeActivityGlow.scale(1f))
    }

    @Test
    fun `each ring starts a moment after the last then widens and fades`() {
        assertNull(SpatialSignalRings.ring(1, 0.1))
        val early = assertNotNull(SpatialSignalRings.ring(0, 0.0))
        val middle = assertNotNull(SpatialSignalRings.ring(0, 0.7))
        val late = assertNotNull(SpatialSignalRings.ring(0, 1.3))
        assertEquals(SpatialSignalRings.START_RADIUS, early.radius)
        assertEquals(SpatialSignalRings.PEAK_OPACITY, early.opacity)
        assertTrue(early.radius < middle.radius && middle.radius < late.radius)
        assertTrue(early.opacity > middle.opacity && middle.opacity > late.opacity)
        assertTrue(late.radius <= SpatialSignalRings.END_RADIUS)
    }

    @Test
    fun `every ring has faded by the end of the burst`() {
        assertEquals(2.0, SpatialSignalRings.BURST_DURATION_SECONDS, 1e-9)
        for (index in 0 until SpatialSignalRings.COUNT) {
            assertNull(SpatialSignalRings.ring(index, SpatialSignalRings.BURST_DURATION_SECONDS))
            val justBefore = 1.95 - (SpatialSignalRings.COUNT - 1 - index) * SpatialSignalRings.STAGGER_SECONDS
            assertNotNull(SpatialSignalRings.ring(index, justBefore))
        }
    }

    @Test
    fun `a tower ripples at most every couple of seconds`() {
        val limiter = SpatialSignalRings.limiter()
        assertTrue(limiter.admit(1, 0.0, highTraffic = false))
        assertFalse(limiter.admit(1, 1.0, highTraffic = false))
        assertFalse(limiter.admit(1, 2.4, highTraffic = false))
        assertTrue(limiter.admit(1, 3.0, highTraffic = false))
        assertFalse(limiter.admit(2, 3.0, highTraffic = true))
    }

    private fun packet(
        from: Int = 0x1234,
        rssi: Int? = -70,
        viaMqtt: Boolean = false,
        hopStart: Int = 3,
        hopLimit: Int = 1,
        port: PortNum = PortNum.TEXT_MESSAGE_APP,
        rxTime: Int? = null,
    ) = MeshPacket.Builder()
        .also { wb ->
            wb.from = from
            wb.rx_rssi = rssi
            wb.rx_snr = 5.5f
            wb.via_mqtt = viaMqtt
            wb.hop_start = hopStart
            wb.hop_limit = hopLimit
            wb.rx_time = rxTime
            wb.decoded = Data.Builder().also { it.portnum = port }.build()
        }
        .build()

    @Test
    fun `packet events come only from live receptions`() {
        assertNull(SpatialPacketEvent.liveOrNull(packet(rssi = null)))
        assertEquals(
            SpatialPacketEvent(0x1234, hopsTraveled = 2, viaMqtt = false, rxSnr = 5.5f),
            SpatialPacketEvent.liveOrNull(packet()),
        )
        assertNotNull(SpatialPacketEvent.liveOrNull(packet(rssi = null, viaMqtt = true)))
        assertNull(SpatialPacketEvent.liveOrNull(packet(from = 0)))
    }

    @Test
    fun `a routing packet counts as the radio ack only without a receive time`() {
        assertNull(SpatialPacketEvent.liveOrNull(packet(port = PortNum.ROUTING_APP)))
        assertNull(SpatialPacketEvent.liveOrNull(packet(port = PortNum.ROUTING_APP, rxTime = 0)))
        assertNotNull(SpatialPacketEvent.liveOrNull(packet(port = PortNum.ROUTING_APP, rxTime = 1_700_000_000)))
    }

    @Test
    fun `hops traveled are unknown without a usable hop start`() {
        assertNull(assertNotNull(SpatialPacketEvent.liveOrNull(packet(hopStart = 0, hopLimit = 0))).hopsTraveled)
        assertNull(assertNotNull(SpatialPacketEvent.liveOrNull(packet(hopStart = 2, hopLimit = 3))).hopsTraveled)
        assertEquals(0, assertNotNull(SpatialPacketEvent.liveOrNull(packet(hopStart = 3, hopLimit = 3))).hopsTraveled)
    }

    @Test
    fun `a pulse arcs from the sender to the connected radio and lights it on landing`() {
        val traffic = traffic(twoPins(distance = 0.5f))
        traffic.handle(heard(sender), 10.0)

        val launched = traffic.step(10.0)
        assertEquals(origin, launched.pulses.single().position)
        assertEquals(SpatialHalo(opacity = 1f, scale = 1.4f), launched.halos[sender])
        assertNull(launched.halos[radio])

        // 0.5 m at 0.5 m/s is 1 s; halfway the arc is at half the 0.04 + 0.25 * 0.5 apex.
        val midway = traffic.step(10.5).pulses.single()
        assertEquals(launched.pulses.single().id, midway.id)
        assertEquals(0.25f, midway.position.x, 1e-5f)
        assertEquals(0.0825f, midway.position.y, 1e-5f)
        assertEquals(0f, midway.position.z, 1e-5f)

        assertEquals(1, traffic.step(10.99).pulses.size)
        val landed = traffic.step(11.0)
        assertTrue(landed.pulses.isEmpty())
        val halo = assertNotNull(landed.halos[radio])
        assertEquals(0.7f, halo.opacity, 1e-5f)
        assertEquals(1.28f, halo.scale, 1e-5f)
    }

    @Test
    fun `a flight lasts between four tenths and one and six tenths of a second`() {
        val near = traffic(twoPins(distance = 0.05f))
        near.handle(heard(sender), 0.0)
        assertEquals(1, near.step(0.39).pulses.size)
        assertTrue(near.step(0.4).pulses.isEmpty())

        val far = traffic(twoPins(distance = 2f))
        far.handle(heard(sender), 0.0)
        assertEquals(1, far.step(1.59).pulses.size)
        assertTrue(far.step(1.6).pulses.isEmpty())
    }

    @Test
    fun `a relayed packet flies smaller than one heard direct`() {
        val scene = FakeScene(pins = mapOf(7 to origin, 8 to origin, 9 to origin, radio to Vec3(1f, 0f, 0f)))
        val traffic = traffic(scene)
        traffic.handle(heard(7, hops = 0), 0.0)
        traffic.handle(heard(8, hops = 2), 0.0)
        traffic.handle(heard(9, hops = null), 0.0)
        val pulses = traffic.step(0.0).pulses
        assertEquals(listOf(1.1f, 0.8f, 1f), pulses.map { it.size })
        assertEquals(listOf(5.5f, 5.5f, 5.5f), pulses.map { it.rxSnr })
    }

    @Test
    fun `packets over mqtt or from the connected radio glow but launch nothing`() {
        val scene =
            FakeScene(
                pins = mapOf(sender to origin, radio to Vec3(1f, 0f, 0f)),
                antennas = mapOf(sender to origin, radio to origin),
            )
        val traffic = traffic(scene)
        traffic.handle(heard(sender, viaMqtt = true), 0.0)
        traffic.handle(heard(radio), 0.0)
        val frame = traffic.step(0.0)
        assertTrue(frame.pulses.isEmpty())
        assertTrue(frame.ringBursts.isEmpty())
        assertEquals(setOf(sender, radio), frame.halos.keys)
    }

    @Test
    fun `only a tower ripples and its rings start a moment apart`() {
        val antenna = Vec3(0f, 0.05f, 0f)
        val scene = FakeScene(pins = mapOf(sender to origin, 8 to origin), antennas = mapOf(sender to antenna))
        val traffic = traffic(scene, connected = null)
        traffic.handle(heard(sender), 0.0)
        traffic.handle(heard(8), 0.0)

        val first = traffic.step(0.0)
        assertTrue(first.pulses.isEmpty())
        val burst = first.ringBursts.single()
        assertEquals(sender, burst.nodeNum)
        assertEquals(antenna, burst.origin)
        assertEquals(listOf(SpatialRingState(SpatialSignalRings.START_RADIUS, 1f)), burst.rings)

        assertEquals(3, traffic.step(0.7).ringBursts.single().rings.size)
        // The first ring fades at 1.4 s, leaving the two that started 0.3 s and 0.6 s in.
        assertEquals(2, traffic.step(1.5).ringBursts.single().rings.size)
        assertTrue(traffic.step(2.0).ringBursts.isEmpty())
    }

    @Test
    fun `a tower heard again within two and a half seconds does not ripple twice`() {
        val traffic = traffic(FakeScene(antennas = mapOf(sender to origin)), connected = null)
        traffic.handle(heard(sender), 0.0)
        traffic.handle(heard(sender), 1.0)
        assertEquals(1, traffic.step(1.0).ringBursts.size)
        traffic.handle(heard(sender), 3.0)
        assertEquals(1, traffic.step(3.0).ringBursts.size)
        assertEquals(3, traffic.step(3.7).ringBursts.single().rings.size)
    }

    @Test
    fun `at most six towers ripple at once`() {
        val towers = (10..17).associateWith { origin }
        val traffic = traffic(FakeScene(antennas = towers), connected = null)
        // The ring limiter starts four at once and two more each second.
        (10..13).forEach { traffic.handle(heard(it), 0.0) }
        (14..15).forEach { traffic.handle(heard(it), 1.0) }
        traffic.handle(heard(16), 1.5)
        assertEquals((10..15).toList(), traffic.step(1.5).ringBursts.map { it.nodeNum })
        // The first four end at 2.0 s, and there is room again.
        assertEquals(listOf(14, 15), traffic.step(2.0).ringBursts.map { it.nodeNum })
        traffic.handle(heard(17), 2.0)
        assertEquals(listOf(14, 15, 17), traffic.step(2.0).ringBursts.map { it.nodeNum })
    }

    @Test
    fun `a busy mesh launches nothing but nodes still glow`() {
        val scene =
            FakeScene(pins = mapOf(sender to origin, radio to Vec3(1f, 0f, 0f)), antennas = mapOf(sender to origin))
        val traffic = traffic(scene)
        traffic.isHighTraffic = true
        traffic.handle(heard(sender), 0.0)
        val frame = traffic.step(0.0)
        assertTrue(frame.pulses.isEmpty())
        assertTrue(frame.ringBursts.isEmpty())
        assertEquals(setOf(sender), frame.halos.keys)
    }

    @Test
    fun `traffic turned off launches nothing and drops the boosts`() {
        val scene =
            FakeScene(pins = mapOf(sender to origin, radio to Vec3(1f, 0f, 0f)), antennas = mapOf(sender to origin))
        val traffic = traffic(scene)
        traffic.handle(heard(sender), 0.0)
        traffic.showGlow = false
        val glowOff = traffic.step(0.0)
        assertEquals(1, glowOff.pulses.size)
        assertTrue(glowOff.halos.isEmpty())
        // The pulse still lands, on a radio whose halo stays dark.
        assertTrue(traffic.step(1.6).halos.isEmpty())

        traffic.showGlow = true
        traffic.showPulses = false
        traffic.handle(heard(sender), 5.0)
        val pulsesOff = traffic.step(5.0)
        assertTrue(pulsesOff.pulses.isEmpty())
        assertTrue(pulsesOff.ringBursts.isEmpty())
        assertEquals(setOf(sender), pulsesOff.halos.keys)
    }

    @Test
    fun `a boost shows over the base glow and then hands the halo back at rest`() {
        val traffic = traffic(FakeScene(glow = mapOf(sender to 0.3f)), connected = null)
        traffic.handle(heard(sender), 0.0)
        assertEquals(SpatialHalo(opacity = 1f, scale = 1.4f), traffic.step(0.0).halos[sender])

        // After 3 s the boost is e^-2 = 0.1353, under the base glow.
        val fading = assertNotNull(traffic.step(3.0).halos[sender])
        assertEquals(0.3f, fading.opacity)
        assertEquals(1.0541f, fading.scale, 1e-4f)

        // After 6 s it is e^-4 = 0.018, under the 0.02 floor.
        assertEquals(SpatialHalo(opacity = 0.3f, scale = 1f), traffic.step(6.0).halos[sender])
        assertTrue(traffic.step(6.1).halos.isEmpty())
    }
}
