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

import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.dot
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.normalizedOrNull
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos

/** The shared rotation, under the name this package's callers use. */
internal typealias Quat = org.meshtastic.feature.map.terrain.spatial.Quat

/** Where the palm card sits and which way it faces. */
internal data class PalmCardPose(val position: Vec3, val rotation: Quat)

/**
 * When an upturned palm shows the status card, and where the card goes. Everything is in one gravity-aligned space with
 * y up, the one the palm joint is given in.
 */
internal object PalmPose {
    /** A hidden card shows once the palm is within this of straight up. */
    const val SHOW_UP_DEGREES = 35f

    /** A shown card stays until the palm is past this from straight up. */
    const val HIDE_UP_DEGREES = 50f

    /** A hidden card shows once the palm is within this of facing the viewer. */
    const val SHOW_FACING_DEGREES = 70f

    /** A shown card stays until the palm is past this from facing the viewer. */
    const val HIDE_FACING_DEGREES = 85f

    /** How far above the palm joint the card's center floats, clear of curled fingers. */
    const val CARD_RISE_METERS = 0.10f

    /** How far behind and above an upturned palm the eyes are taken to be when the head is not tracked. */
    const val VIEWER_REACH_METERS = 0.35f

    private val UP = Vec3(0f, 1f, 0f)
    private val X_AXIS = Vec3(1f, 0f, 0f)
    private const val HALF_TURN_DEGREES = 180f

    /** Out of the palm: OpenXR's palm joint has +Y out of the back of the hand. */
    fun normal(palm: Quat): Vec3 = palm.rotate(Vec3(0f, -1f, 0f))

    /** From the palm toward the wrist: OpenXR's palm joint has +Z along the metacarpal, away from the fingertips. */
    fun towardWrist(palm: Quat): Vec3 = palm.rotate(Vec3(0f, 0f, 1f))

    /** Whether the card shows for a palm at [palm] facing [normal], seen from [viewer], given that it [wasShown]. */
    fun isShown(wasShown: Boolean, palm: Vec3, normal: Vec3, viewer: Vec3): Boolean {
        val out = normal.normalizedOrNull()
        val toViewer = (viewer - palm).normalizedOrNull()
        val upLimit = if (wasShown) HIDE_UP_DEGREES else SHOW_UP_DEGREES
        val facingLimit = if (wasShown) HIDE_FACING_DEGREES else SHOW_FACING_DEGREES
        return out != null &&
            toViewer != null &&
            out.dot(UP) >= cosDegrees(upLimit) &&
            out.dot(toViewer) >= cosDegrees(facingLimit)
    }

    /** Where the eyes are taken to be without head tracking: up from the palm and back along the forearm. */
    fun estimatedViewer(palm: Vec3, towardWrist: Vec3): Vec3 {
        val back = Vec3(towardWrist.x, 0f, towardWrist.z).normalizedOrNull() ?: Vec3(0f, 0f, 0f)
        return Vec3(
            palm.x + back.x * VIEWER_REACH_METERS,
            palm.y + VIEWER_REACH_METERS,
            palm.z + back.z * VIEWER_REACH_METERS,
        )
    }

    /** The card straight above the palm whichever way the hand tilts, its face (+Z) turned and tipped to [viewer]. */
    fun cardPose(palm: Vec3, viewer: Vec3): PalmCardPose {
        val position = Vec3(palm.x, palm.y + CARD_RISE_METERS, palm.z)
        val facing = (viewer - position).normalizedOrNull() ?: Vec3(0f, 0f, 1f)
        val yaw = atan2(facing.x, facing.z)
        val pitch = -asin(facing.y.coerceIn(-1f, 1f))
        // Yaw about y, then pitch about the turned x.
        return PalmCardPose(position, Quat.aroundY(yaw) * Quat.axisAngle(X_AXIS, pitch))
    }

    private fun cosDegrees(degrees: Float) = cos(degrees * PI.toFloat() / HALF_TURN_DEGREES)
}
