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
package org.meshtastic.feature.xr.showcase

import org.meshtastic.feature.map.terrain.spatial.NodeActivityGlow
import org.meshtastic.feature.map.terrain.spatial.PulseRateLimiter

/** The rack's traffic pulses as apple's showcase lights them: the sender at full, the connected radio after it. */
internal class ShowcaseRackPulse(
    private val limiter: PulseRateLimiter = PulseRateLimiter(PULSE_CAPACITY, PULSE_REFILL, PULSE_GAP_SECONDS),
) {
    private val started = mutableMapOf<Int, Pair<Double, Float>>()

    /** Whether any pulse is still glowing. */
    val active: Boolean
        get() = started.isNotEmpty()

    /** A packet from [from] heard at [nowSeconds]; [radio] is the connected radio's number, which relayed it. */
    fun heard(from: Int, radio: Int?, nowSeconds: Double) {
        if (!limiter.admit(from, nowSeconds, highTraffic = false)) return
        started[from] = nowSeconds to 1f
        if (radio != null && radio != from) started[radio] = nowSeconds to RADIO_BOOST
    }

    /** Each glowing node's boost at [nowSeconds]; spent pulses are dropped. */
    fun boosts(nowSeconds: Double): Map<Int, Float> {
        val now = started.mapValues { (_, s) -> NodeActivityGlow.boost(s.first, nowSeconds, s.second) }
        now.filterValues { it < NodeActivityGlow.BOOST_FLOOR }.keys.forEach(started::remove)
        return now.filterValues { it >= NodeActivityGlow.BOOST_FLOOR }
    }
}

private const val PULSE_CAPACITY = 12.0
private const val PULSE_REFILL = 8.0
private const val PULSE_GAP_SECONDS = 0.3
private const val RADIO_BOOST = 0.7f
