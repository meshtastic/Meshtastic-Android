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

import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.plus
import kotlin.math.atan2

/** [room], a pose in the room frame, in the activity space where the room frame stands at [envInActivity]. */
internal fun roomToActivity(envInActivity: RigidPose, room: RigidPose): RigidPose = RigidPose(
    envInActivity.position + envInActivity.rotation.rotate(room.position),
    envInActivity.rotation * room.rotation,
)

/** [point] in the activity space, back in the room frame that stands at [envInActivity]. */
internal fun activityToRoom(envInActivity: RigidPose, point: Vec3): Vec3 =
    envInActivity.rotation.inverse().rotate(point - envInActivity.position)

/**
 * The room frame for a user whose head is at [head], as apple's stage: on the floor under the head, low enough that the
 * room's seated eye, [eyeHeight] above its floor, is at the head, and turned to the head's facing with pitch and roll
 * dropped.
 */
internal fun envFromHead(head: RigidPose, eyeHeight: Float): RigidPose {
    val ahead = head.rotation.rotate(Vec3(0f, 0f, -1f))
    val at = head.position
    return RigidPose(Vec3(at.x, at.y - eyeHeight, at.z), Quat.aroundY(atan2(-ahead.x, -ahead.z)))
}

/**
 * The main panel's [panel] position in the activity space, brought to between [PANEL_NEAREST] and [PANEL_FARTHEST] from
 * the seat at the room frame's origin, keeping its height.
 */
internal fun clampedInRoom(envInActivity: RigidPose, panel: Vec3): Vec3 {
    val inRoom = activityToRoom(envInActivity, panel)
    val (x, z) = clampedInFront(inRoom.x, inRoom.z)
    return roomToActivity(envInActivity, RigidPose(Vec3(x, inRoom.y, z), Quat.IDENTITY)).position
}

/** A pose as [position] then [rotation] in some parent frame, free of SceneCore so it can be tested on the JVM. */
internal data class RigidPose(val position: Vec3, val rotation: Quat) {
    companion object {
        val IDENTITY = RigidPose(Vec3(0f, 0f, 0f), Quat.IDENTITY)
    }
}
