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

import kotlin.math.exp
import kotlin.math.max

/**
 * How brightly a node's halo shows on the spatial map: a base level from when it was last heard, and a short boost each
 * time a packet from it arrives.
 */
object NodeActivityGlow {
    /** How recently a node was heard, dimmest first. */
    enum class Tier {
        OFF,
        STALE,
        RECENT,
        LIVE,
    }

    const val LIVE_WINDOW_SECONDS = 60L
    const val RECENT_WINDOW_SECONDS = 15 * 60L
    const val STALE_WINDOW_SECONDS = 2 * 60 * 60L
    const val BOOST_DECAY_SECONDS = 1.5

    /** A boost fades out exponentially; it is spent once it drops below this. */
    const val BOOST_FLOOR = 0.02f

    private const val STALE_OPACITY = 0.12f
    private const val RECENT_OPACITY = 0.3f
    private const val LIVE_OPACITY = 0.5f
    private const val BOOST_SCALE = 0.4f

    /** The tier for a node last heard at [lastHeardSeconds] (null when never), both in epoch seconds. */
    fun tier(lastHeardSeconds: Long?, nowSeconds: Long): Tier {
        val age = lastHeardSeconds?.let { nowSeconds - it }
        return when {
            age == null -> Tier.OFF
            age < LIVE_WINDOW_SECONDS -> Tier.LIVE
            age < RECENT_WINDOW_SECONDS -> Tier.RECENT
            age < STALE_WINDOW_SECONDS -> Tier.STALE
            else -> Tier.OFF
        }
    }

    /** The halo opacity a node rests at between packets. */
    fun baseOpacity(tier: Tier): Float = when (tier) {
        Tier.OFF -> 0f
        Tier.STALE -> STALE_OPACITY
        Tier.RECENT -> RECENT_OPACITY
        Tier.LIVE -> LIVE_OPACITY
    }

    /** What is left at [nowSeconds] of a boost of [initial] that started at [startedAtSeconds]. */
    fun boost(startedAtSeconds: Double, nowSeconds: Double, initial: Float): Float =
        initial * exp(-max(0.0, nowSeconds - startedAtSeconds) / BOOST_DECAY_SECONDS).toFloat()

    /** The halo's opacity: the boost shows only while it outshines the base level. */
    fun opacity(base: Float, boost: Float): Float = max(base, boost)

    /** The halo's size as a multiple of its resting size. */
    fun scale(boost: Float): Float = 1 + BOOST_SCALE * boost
}
