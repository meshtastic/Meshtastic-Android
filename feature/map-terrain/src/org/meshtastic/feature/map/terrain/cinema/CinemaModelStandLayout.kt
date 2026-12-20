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
package org.meshtastic.feature.map.terrain.cinema

import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/**
 * The model stand in front of the cinema seat, from "View in your space" on a device model: where it stands, how large
 * the model can be made, and where its readings card hangs beside it.
 */
object CinemaModelStandLayout {
    /** The model can stand at up to this many times its real size, to read its screen. */
    const val MAXIMUM_ZOOM = 5f

    private const val MINIMUM_HEIGHT = 0.08f
    private const val CARD_BOTTOM_CAP = 0.1f
    private const val CARD_MIN_X = 0.2f
    private const val CARD_GAP = 0.04f
    private const val PLACE_X = -0.35f
    private const val PLACE_Z = -0.6f
    private const val BELOW_EYE = 0.1f

    /** The model on its stand at real size: how tall, and half how wide, in meters. */
    data class Size(val height: Float, val halfWidth: Float) {
        companion object {
            val NONE = Size(0f, 0f)
        }
    }

    /** [zoom] held between real size and [MAXIMUM_ZOOM] times it; anything not finite is real size. */
    fun clampZoom(zoom: Float): Float = if (zoom.isFinite()) min(max(zoom, 1f), MAXIMUM_ZOOM) else 1f

    /**
     * The card's center in meters from the stand's base. Its bottom sits at half the model's height, up to a hand's
     * width, so the radio's buttons stay near its screen, and it stands clear of the model's side at any zoom.
     */
    fun cardOffset(stand: Size, zoom: Float, cardWidth: Float, cardHeight: Float): Vec3 {
        val scale = clampZoom(zoom)
        val height = max(stand.height, MINIMUM_HEIGHT) * scale
        val bottom = min(height / 2, CARD_BOTTOM_CAP)
        val x = max(CARD_MIN_X, stand.halfWidth * scale + cardWidth / 2 + CARD_GAP)
        return Vec3(x, bottom + cardHeight / 2, 0f)
    }

    /**
     * The stand's base in the room's floor-origin frame: in front of the seat and to the left, clear of the panel on
     * the right, a little below the eye so a handheld radio stands about at eye level.
     */
    fun place(
        eyeHeight: Float = CinemaAnchors.SEATED_EYE_HEIGHT,
        posture: CinemaPosture = CinemaPosture.Seated,
    ): Vec3 = Vec3(PLACE_X, eyeHeight - BELOW_EYE + posture.rise, PLACE_Z)

    /** The stand's turn about +y that points its front (+z) at the seat from [place]. */
    fun facing(place: Vec3): Quat = Quat.aroundY(atan2(-place.x, -place.z))
}
