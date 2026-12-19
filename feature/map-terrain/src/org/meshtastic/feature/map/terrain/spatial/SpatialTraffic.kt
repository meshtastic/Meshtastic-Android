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

import org.meshtastic.core.model.util.rxTimeOrNull
import org.meshtastic.core.model.util.snrOrNull
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A packet the connected radio heard just now, as the spatial map's traffic layer needs it. [hopsTraveled] is null when
 * the sender reported no hop start, 0 when the sender itself was heard, and more for a relay's copy.
 */
data class SpatialPacketEvent(val from: Int, val hopsTraveled: Int?, val viaMqtt: Boolean, val rxSnr: Float?) {
    companion object {
        /**
         * The event for a received packet; null for one that is not a live reception. A packet the radio replays after
         * a node database download has no RSSI, and a routing packet with no receive time is an ACK the radio made
         * itself. MQTT receptions have no RSSI but are live.
         */
        fun liveOrNull(packet: MeshPacket): SpatialPacketEvent? {
            val ownAck = packet.decoded?.portnum == PortNum.ROUTING_APP && packet.rxTimeOrNull() == null
            val live = packet.from != 0 && (packet.rx_rssi != null || packet.via_mqtt) && !ownAck
            val hopStart = packet.hop_start
            val hops = if (hopStart > 0 && hopStart >= packet.hop_limit) hopStart - packet.hop_limit else null
            return if (live) SpatialPacketEvent(packet.from, hops, packet.via_mqtt, packet.snrOrNull()) else null
        }
    }
}

/** Where the traffic layer finds nodes on the table, in the space the pulses and rings are drawn in. */
interface SpatialTrafficScene {
    /** The node's pin, or null when it has none on the table. */
    fun pinPosition(nodeNum: Int): Vec3?

    /** The middle of the light on a shown, online tower; null for any other node. */
    fun antennaPosition(nodeNum: Int): Vec3?

    /** The halo opacity the node rests at, from [NodeActivityGlow.baseOpacity]; 0 for a node with no pin. */
    fun baseGlow(nodeNum: Int): Float
}

/** A packet in flight. [id] names it across frames; [size] multiplies the pulse's resting size. */
data class SpatialPulse(val id: Long, val position: Vec3, val size: Float, val rxSnr: Float?)

/** The rings showing now around the tower of [nodeNum], innermost last; a ring not yet started is absent. */
data class SpatialRingBurst(val id: Long, val nodeNum: Int, val origin: Vec3, val rings: List<SpatialRingState>)

/** A node's halo while a boost is on it. */
data class SpatialHalo(val opacity: Float, val scale: Float)

/** Everything moving on the table at one moment. A node missing from [halos] rests at its base glow, scale 1. */
data class SpatialTrafficFrame(
    val pulses: List<SpatialPulse>,
    val ringBursts: List<SpatialRingBurst>,
    val halos: Map<Int, SpatialHalo>,
)

/**
 * The live traffic on the spatial map: packet pulses arcing from the sender to the connected radio, rings rippling from
 * a tower that was heard, and the boost on each node's activity halo.
 *
 * It reads no clock: every call takes the time in seconds on one animation clock, which the caller stops while the
 * table is out of view. Not thread-safe; call it from the thread that renders.
 */
class SpatialTraffic(private val scene: SpatialTrafficScene) {
    private class Pulse(
        val id: Long,
        val from: Vec3,
        val to: Vec3,
        val start: Double,
        val duration: Double,
        val size: Float,
        val rxSnr: Float?,
    )

    private class Burst(val id: Long, val nodeNum: Int, val origin: Vec3, val start: Double)

    private class Boost(val start: Double, val initial: Float)

    private val pulses = mutableListOf<Pulse>()
    private val bursts = mutableListOf<Burst>()
    private val boosts = mutableMapOf<Int, Boost>()
    private val limiter = PulseRateLimiter()
    private val ringLimiter = SpatialSignalRings.limiter()
    private var nextId = 0L

    /** Whether packets launch pulses and rings. */
    var showPulses = true

    /** Whether packets boost halos; turning it off drops every boost, and the caller dims every halo. */
    var showGlow = true
        set(value) {
            field = value
            if (!value) boosts.clear()
        }

    /** While the mesh is this busy nothing new launches. */
    var isHighTraffic = false

    /** The radio the app is connected to, where every pulse lands. */
    var connectedNodeNum: Int? = null

    /** Takes a packet heard at [nowSeconds]. */
    fun handle(event: SpatialPacketEvent, nowSeconds: Double) {
        if (showGlow) boosts[event.from] = Boost(nowSeconds, 1f)
        if (!showPulses || event.viaMqtt || event.from == connectedNodeNum) return
        ripple(event.from, nowSeconds)
        launch(event, nowSeconds)
    }

    private fun ripple(nodeNum: Int, nowSeconds: Double) {
        if (bursts.size >= MAX_BURSTS) return
        val origin = scene.antennaPosition(nodeNum) ?: return
        if (ringLimiter.admit(nodeNum, nowSeconds, isHighTraffic)) {
            bursts += Burst(nextId++, nodeNum, origin, nowSeconds)
        }
    }

    private fun launch(event: SpatialPacketEvent, nowSeconds: Double) {
        val connected = connectedNodeNum ?: return
        if (!limiter.admit(event.from, nowSeconds, isHighTraffic)) return
        val from = scene.pinPosition(event.from)
        val to = scene.pinPosition(connected)
        if (from != null && to != null && pulses.size < MAX_PULSES) {
            val seconds = (distance(from, to) / PULSE_SPEED).toDouble()
            val duration = min(max(seconds, MIN_PULSE_SECONDS), MAX_PULSE_SECONDS)
            val size = event.hopsTraveled?.let { if (it > 0) RELAYED_SIZE else DIRECT_SIZE } ?: 1f
            pulses += Pulse(nextId++, from, to, nowSeconds, duration, size, event.rxSnr)
        }
    }

    /** What shows at [nowSeconds]. A pulse that has landed is gone, and boosts the connected radio's halo. */
    fun step(nowSeconds: Double): SpatialTrafficFrame {
        val flying = mutableListOf<SpatialPulse>()
        val landed = pulses.removeAll { pulse ->
            val t = min(max(0.0, nowSeconds - pulse.start) / pulse.duration, 1.0).toFloat()
            if (t < 1) flying += SpatialPulse(pulse.id, arc(pulse.from, pulse.to, t), pulse.size, pulse.rxSnr)
            t >= 1
        }
        val connected = connectedNodeNum
        if (landed && connected != null && showGlow) boosts[connected] = Boost(nowSeconds, ARRIVAL_BOOST)

        bursts.removeAll { nowSeconds - it.start >= SpatialSignalRings.BURST_DURATION_SECONDS }
        val rippling = bursts.map { burst ->
            val rings =
                (0 until SpatialSignalRings.COUNT).mapNotNull {
                    SpatialSignalRings.ring(it, nowSeconds - burst.start)
                }
            SpatialRingBurst(burst.id, burst.nodeNum, burst.origin, rings)
        }
        return SpatialTrafficFrame(flying, rippling, halos(nowSeconds))
    }

    private fun halos(nowSeconds: Double): Map<Int, SpatialHalo> {
        val halos = mutableMapOf<Int, SpatialHalo>()
        val spent = mutableListOf<Int>()
        for ((nodeNum, boost) in boosts) {
            val value = NodeActivityGlow.boost(boost.start, nowSeconds, boost.initial)
            val base = scene.baseGlow(nodeNum)
            // A spent boost reports once more, at rest, so the halo it grew is put back.
            if (value < NodeActivityGlow.BOOST_FLOOR) {
                spent += nodeNum
                halos[nodeNum] = SpatialHalo(base, 1f)
            } else {
                halos[nodeNum] = SpatialHalo(NodeActivityGlow.opacity(base, value), NodeActivityGlow.scale(value))
            }
        }
        spent.forEach { boosts.remove(it) }
        return halos
    }

    companion object {
        /** The most pulses in flight at once. */
        const val MAX_PULSES = 24

        /** The most towers rippling at once. */
        const val MAX_BURSTS = 6

        private const val PULSE_SPEED = 0.5f
        private const val MIN_PULSE_SECONDS = 0.4
        private const val MAX_PULSE_SECONDS = 1.6
        private const val RELAYED_SIZE = 0.8f
        private const val DIRECT_SIZE = 1.1f
        private const val ARRIVAL_BOOST = 0.7f
        private const val APEX_BASE = 0.04f
        private const val APEX_PER_METER = 0.25f

        /** The point [t] of the way along a quadratic arc from [a] to [b] whose apex rises with the distance flown. */
        fun arc(a: Vec3, b: Vec3, t: Float): Vec3 {
            val apex = APEX_BASE + APEX_PER_METER * distance(a, b)
            val u = 1 - t
            fun along(from: Float, control: Float, to: Float) = u * u * from + 2 * u * t * control + t * t * to
            return Vec3(
                along(a.x, (a.x + b.x) / 2, b.x),
                along(a.y, (a.y + b.y) / 2 + apex, b.y),
                along(a.z, (a.z + b.z) / 2, b.z),
            )
        }

        private fun distance(a: Vec3, b: Vec3): Float {
            val dx = b.x - a.x
            val dy = b.y - a.y
            val dz = b.z - a.z
            return sqrt(dx * dx + dy * dy + dz * dz)
        }
    }
}
