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

/**
 * When the table's comets fly, apart from how they are drawn. Each link comet is keyed by its node and flies when the
 * radio hears that node; a trace route's comets take turns, out then back, then rest [ROUTE_REST_SECONDS]; with demo
 * on, one link sends every [DEMO_GAP_SECONDS] in turn. Comets are indexed links first, then the route.
 */
class CometSchedule(links: List<Pair<Long, Double>>, routeDurations: List<Double>) {
    private val linkIds: List<Long> = links.map { it.first }
    private val durations: List<Double> = links.map { it.second } + routeDurations
    private val routeStart = links.size
    private val elapsed = DoubleArray(durations.size) { IDLE }
    private val shown = arrayOfNulls<Double>(durations.size)
    private var resting = 0.0
    private var next = 0
    private var demoClock = 0.0
    private var demoNext = 0

    /** How many comets there are. */
    val size: Int
        get() = durations.size

    /** Whether any comet is in the air. */
    val isFlying: Boolean
        get() = elapsed.any { it >= 0 }

    /** Seconds the longest of the comets takes to land. */
    val longestFlight: Double = durations.maxOrNull() ?: 0.0

    /** The radio heard [node]: its comet sets off, unless it is already in the air. */
    fun heard(node: Long) {
        val index = linkIds.indexOf(node)
        if (index >= 0) send(index)
    }

    /** Seconds into its flight comet [index] is to be drawn at this frame, null while it is hidden. */
    fun shownAt(index: Int): Double? = shown[index]

    /** Moves every comet on by [dt] seconds, then sends the route's and the demo's next ones when due. */
    fun step(dt: Double, demo: Boolean) {
        for (i in durations.indices) advance(i, dt)
        stepRoute(dt)
        if (demo && routeStart > 0) {
            demoClock += dt
            if (demoClock >= DEMO_GAP_SECONDS) {
                demoClock = 0.0
                send(demoNext++ % routeStart)
            }
        }
    }

    private fun advance(i: Int, dt: Double) {
        val at = elapsed[i]
        if (at < 0) {
            shown[i] = null
            return
        }
        val landed = at >= durations[i]
        shown[i] = if (landed) null else at
        elapsed[i] = if (landed) IDLE else at + dt
    }

    private fun stepRoute(dt: Double) {
        val count = durations.size - routeStart
        if (count == 0 || (routeStart until durations.size).any { elapsed[it] >= 0 }) return
        resting += dt
        if (next > 0 || resting >= ROUTE_REST_SECONDS) {
            send(routeStart + next)
            next = (next + 1) % count
            resting = 0.0
        }
    }

    private fun send(index: Int) {
        if (elapsed[index] < 0) elapsed[index] = 0.0
    }

    companion object {
        /** The most link comets one table flies: a busy mesh would otherwise fill the air. */
        const val MAX_LINK_COMETS = 24

        /** Seconds a trace route rests between its round trips. */
        const val ROUTE_REST_SECONDS = 1.5

        /** Seconds between demo comets. */
        const val DEMO_GAP_SECONDS = 1.2
        private const val IDLE = -1.0

        /** The links that get a comet: the first [MAX_LINK_COMETS] of them. */
        fun <V> cappedLinks(links: Map<Long, V>): Map<Long, V> =
            links.entries.take(MAX_LINK_COMETS).associate { it.key to it.value }
    }
}
