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

import kotlin.math.sqrt

/** One ring of a burst: its radius in meters at table scale, and its opacity. */
data class SpatialRingState(val radius: Float, val opacity: Float)

/**
 * The rings that ripple out from a tower's antenna when that node is heard: a few thin rings a moment apart, each
 * widening and fading.
 */
object SpatialSignalRings {
    const val COUNT = 3
    const val STAGGER_SECONDS = 0.3
    const val DURATION_SECONDS = 1.4
    const val START_RADIUS = 0.002f
    const val END_RADIUS = 0.026f
    const val PEAK_OPACITY = 1f

    /** A ring's inner edge as a share of its outer edge. */
    const val INNER_SHARE = 0.8f

    /** How long a burst lasts, from the first ring starting to the last one fading. */
    const val BURST_DURATION_SECONDS = STAGGER_SECONDS * (COUNT - 1) + DURATION_SECONDS

    private const val LIMITER_CAPACITY = 4.0
    private const val LIMITER_REFILL_PER_SECOND = 2.0
    private const val LIMITER_PER_SENDER_SECONDS = 2.5

    /** A tower ripples at most every couple of seconds, and only a few start each second. */
    fun limiter(): PulseRateLimiter =
        PulseRateLimiter(LIMITER_CAPACITY, LIMITER_REFILL_PER_SECOND, LIMITER_PER_SENDER_SECONDS)

    /** Ring [index] at [elapsedSeconds] into a burst; null before it starts and once it has faded. */
    fun ring(index: Int, elapsedSeconds: Double): SpatialRingState? {
        val t = (elapsedSeconds - index * STAGGER_SECONDS) / DURATION_SECONDS
        return if (t >= 0 && t < 1) {
            val grown = (1 - (1 - t) * (1 - t)).toFloat()
            val left = (1 - t).toFloat()
            SpatialRingState(START_RADIUS + (END_RADIUS - START_RADIUS) * grown, PEAK_OPACITY * left * sqrt(left))
        } else {
            null
        }
    }
}
