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
 * Where true north lies in the room, kept as one angle from the table's anchor so it survives a new session's world
 * frame. Yaws are radians about +y, counter-clockwise seen from above, with yaw 0 facing -z. The headset has no
 * compass, so the user turns the anchored table until its map's north matches the room's, once.
 */
data class SpatialNorthCalibration(val northFromAnchor: Float) {

    /** Room-frame yaw of true north this session, given the anchor's yaw in this session's world frame. */
    fun northYaw(anchorYaw: Float): Float = SpatialWheelDrag.wrapped(anchorYaw + northFromAnchor)

    companion object {
        /**
         * The calibration once the table at [tableYaw] in the room carries a map spun by [mapYaw] on it so its north
         * (-z on the map) points at real north, with the table's anchor at [anchorYaw].
         */
        fun fromTable(anchorYaw: Float, tableYaw: Float, mapYaw: Float): SpatialNorthCalibration =
            SpatialNorthCalibration(SpatialWheelDrag.wrapped(tableYaw + mapYaw - anchorYaw))
    }
}
