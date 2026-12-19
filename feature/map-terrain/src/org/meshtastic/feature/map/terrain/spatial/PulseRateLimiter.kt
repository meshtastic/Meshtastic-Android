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

import kotlin.math.max
import kotlin.math.min

/**
 * Decides which packets get a traffic pulse: a token bucket for the overall rate, a minimum gap per sender, and nothing
 * at all while the mesh is busy. Times are seconds on the caller's animation clock.
 */
class PulseRateLimiter(
    val capacity: Double = DEFAULT_CAPACITY,
    val refillPerSecond: Double = DEFAULT_REFILL_PER_SECOND,
    val perSenderIntervalSeconds: Double = DEFAULT_PER_SENDER_INTERVAL_SECONDS,
) {
    private var tokens = capacity
    private var lastRefill: Double? = null
    private val lastBySender = mutableMapOf<Int, Double>()

    /** How many packets were refused a pulse. */
    var dropped = 0
        private set

    /** Whether a packet from [sender] at [nowSeconds] gets a pulse; an admitted one spends a token. */
    fun admit(sender: Int, nowSeconds: Double, highTraffic: Boolean): Boolean {
        lastRefill?.let { tokens = min(capacity, tokens + max(0.0, nowSeconds - it) * refillPerSecond) }
        lastRefill = nowSeconds
        val last = lastBySender[sender]
        val tooSoon = last != null && nowSeconds - last < perSenderIntervalSeconds
        val admitted = !highTraffic && !tooSoon && tokens >= 1
        if (admitted) {
            tokens -= 1
            lastBySender[sender] = nowSeconds
            if (lastBySender.size > MAX_TRACKED_SENDERS) {
                lastBySender.entries.retainAll { nowSeconds - it.value < perSenderIntervalSeconds }
            }
        } else {
            dropped += 1
        }
        return admitted
    }

    private companion object {
        const val DEFAULT_CAPACITY = 6.0
        const val DEFAULT_REFILL_PER_SECOND = 6.0
        const val DEFAULT_PER_SENDER_INTERVAL_SECONDS = 0.3
        const val MAX_TRACKED_SENDERS = 2_000
    }
}
