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

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.round

/**
 * The wheel's turn as it is shown, stepped once per frame. A drag sets where the wheel is heading; each frame eases the
 * shown turn toward it, and a release with some speed keeps the wheel spinning until friction stops it. Times are in
 * seconds, angles in radians.
 */
class SpatialWheelMotion {
    private class Sample(val time: Double, val yaw: Float)

    /** The turn on screen. */
    var shown: Float = 0f
        private set

    /** Where the shown turn is heading. */
    var target: Float = 0f
        private set

    /** Speed of a released spin, zero when not coasting. */
    var velocity: Float = 0f
        private set

    var isResetting: Boolean = false
        private set

    private val samples = ArrayList<Sample>()

    val isCoasting: Boolean
        get() = velocity != 0f

    /** True while there is still something to move. */
    val isMoving: Boolean
        get() = isCoasting || shown != target

    /** Halts the wheel where it is and returns the turn a drag should start from. */
    fun grab(): Float {
        velocity = 0f
        isResetting = false
        target = shown
        samples.clear()
        return target
    }

    /** The hand has moved the wheel to [yaw] at [time]. */
    fun drag(yaw: Float, time: Double) {
        target = yaw
        samples.add(Sample(time, yaw))
        if (samples.first().time < time - VELOCITY_WINDOW * 2) samples.removeAt(0)
    }

    /** The hand let go at [time]: a quick enough spin carries on. */
    fun release(time: Double) {
        val speed = velocityOf(samples.map { it.time to it.yaw }, time)
        samples.clear()
        velocity = if (abs(speed) < MINIMUM_FLICK_SPEED) 0f else speed.coerceIn(-MAXIMUM_SPEED, MAXIMUM_SPEED)
    }

    /**
     * Stops a coast where it is. A swing back to north carries on, since the taps of the double tap that started it
     * also arrive here.
     */
    fun stop() {
        if (isResetting) return
        velocity = 0f
        target = shown
    }

    /** Swings back to north the short way round. */
    fun reset() {
        velocity = 0f
        samples.clear()
        val turns = round(shown / (2 * PI.toFloat()))
        shown -= turns * 2 * PI.toFloat()
        target = 0f
        isResetting = true
    }

    /** Advances one frame and returns true when the shown turn changed. */
    fun step(dt: Double): Boolean {
        if (!isMoving || dt <= 0) return false
        if (isCoasting) {
            target += velocity * dt.toFloat()
            velocity = decayed(velocity, dt)
        }
        val before = shown
        shown = eased(shown, target, dt, if (isResetting) RESET_TIME_CONSTANT else FOLLOW_TIME_CONSTANT)
        if (shown == target && !isCoasting) isResetting = false
        return shown != before
    }

    companion object {
        /** How quickly the shown turn catches up with the hand. */
        const val FOLLOW_TIME_CONSTANT = 0.07

        /** The slower ease a double tap uses to swing back to north. */
        const val RESET_TIME_CONSTANT = 0.1

        /** How quickly a released spin slows; it is all but stopped within a second. */
        const val FRICTION_TIME_CONSTANT = 0.22

        /** The span of hand movement the release speed is measured over. */
        const val VELOCITY_WINDOW = 0.1

        /** Releases slower than this don't coast, so letting go of a held wheel leaves it still. */
        const val MINIMUM_FLICK_SPEED = 0.6f

        /** A coast slows to this and stops. */
        const val STOP_SPEED = 0.15f
        const val MAXIMUM_SPEED = 8f

        /** Closer than this, in radians, the ease lands on its target. */
        private const val SNAP_DISTANCE = 1e-4f

        /** Samples spanning less than this, in seconds, give no speed. */
        private const val MIN_SAMPLE_SPAN = 0.01

        /**
         * Moves [current] toward [target] by the share of the gap one step of [dt] closes, the same at any frame rate.
         */
        fun eased(current: Float, target: Float, dt: Double, timeConstant: Double): Float {
            if (dt <= 0 || timeConstant <= 0) return target
            val share = (1 - exp(-dt / timeConstant)).toFloat()
            val next = current + (target - current) * share
            return if (abs(target - next) < SNAP_DISTANCE) target else next
        }

        /**
         * The speed over the samples (time, yaw) in the last [window] before [now], zero without enough of them. The
         * span runs to [now], so a hand that stopped before letting go reads as slower.
         */
        fun velocityOf(samples: List<Pair<Double, Float>>, now: Double, window: Double = VELOCITY_WINDOW): Float {
            val recent = samples.filter { it.first >= now - window }
            val first = recent.firstOrNull()
            val last = recent.lastOrNull()
            if (first == null || last == null || last.first - first.first < MIN_SAMPLE_SPAN) return 0f
            val span = max(last.first, now) - first.first
            return ((last.second - first.second) / span).toFloat()
        }

        /** A coasting speed after friction has acted for [dt], zero once it is slow enough to stop. */
        fun decayed(velocity: Float, dt: Double): Float {
            val next = velocity * exp(-max(dt, 0.0) / FRICTION_TIME_CONSTANT).toFloat()
            return if (abs(next) < STOP_SPEED) 0f else next
        }
    }
}
