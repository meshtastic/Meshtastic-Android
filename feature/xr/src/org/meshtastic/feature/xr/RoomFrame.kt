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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.xr.arcore.ArDevice
import androidx.xr.arcore.TrackingState
import androidx.xr.runtime.DeviceTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import co.touchlab.kermit.Logger
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors.Companion.SEATED_EYE_HEIGHT
import org.meshtastic.feature.xr.scene.mainExecutor
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.feature.xr.scene.scenePose
import org.meshtastic.feature.xr.scene.toQuat
import org.meshtastic.feature.xr.scene.toVec3
import java.util.WeakHashMap

private val frames = WeakHashMap<Session, Entity>()

/**
 * The entity the cinema room's content hangs from in room coordinates: seat on the floor at its origin, +Y up, -Z
 * toward the screen. It stands where the room's seated eye meets the user's head, not at the activity space's origin.
 */
internal fun roomFrame(session: Session): Entity = frames[session]?.takeUnless { it.isDisposed }
    ?: Entity.create(session, ROOM_FRAME, envPose(session, SEATED_EYE_HEIGHT), session.scene.activitySpace).also {
        frames[session] = it
    }

/** The room frame's pose in the activity space for a room rendered from [eyeHeight] above its floor. */
internal fun envInActivity(session: Session, eyeHeight: Float): RigidPose {
    val activity = session.scene.activitySpace
    val perception = session.scene.perceptionSpace
    val origin = perception.transformPoseTo(Pose.Identity, activity)
    // The perception space's origin is the head where the session started; a tracked head is better.
    val head = headInPerception(session)?.let { perception.transformPoseTo(Pose(it), activity) } ?: origin
    return envFromPerception(
        RigidPose(origin.translation.toVec3(), origin.rotation.toQuat()),
        head.translation.y,
        eyeHeight,
    )
}

private fun headInPerception(session: Session): Vector3? {
    if (session.config.deviceTracking == DeviceTrackingMode.DISABLED) return null
    val device = ArDevice.getInstance(session).state.value
    return device.devicePose.translation.takeIf { device.trackingState == TrackingState.TRACKING }
}

private fun envPose(session: Session, eyeHeight: Float): Pose =
    envInActivity(session, eyeHeight).let { scenePose(it.position, it.rotation) }

/**
 * Keeps the room frame on the environment while composed, re-placing it when [appliedRoom] changes and whenever the
 * activity space's origin moves; gives back its pose in the activity space for content placed there directly.
 */
@Composable
internal fun rememberRoomFrame(session: Session, appliedRoom: CinemaRoom?): State<RigidPose> {
    val env = remember(session) { mutableStateOf(envInActivity(session, SEATED_EYE_HEIGHT)) }
    val eyeHeight by
        produceState(SEATED_EYE_HEIGHT, appliedRoom) {
            value = appliedRoom?.let { roomAnchors(it) }?.eyeHeight ?: SEATED_EYE_HEIGHT
        }
    DisposableEffect(session, appliedRoom, eyeHeight) {
        fun place(cause: String) {
            val pose = envInActivity(session, eyeHeight)
            env.value = pose
            roomFrame(session).setPose(scenePose(pose.position, pose.rotation))
            roomLog.i { "Room frame on $cause: room ${appliedRoom?.name}, eye $eyeHeight, in activity space $pose" }
        }
        val moved = Runnable { place("origin change") }
        place("room apply")
        session.scene.activitySpace.addOriginChangedListener(mainExecutor, moved)
        onDispose { session.scene.activitySpace.removeOriginChangedListener(moved) }
    }
    DisposableEffect(session) { onDispose { frames.remove(session)?.let(::releaseEntity) } }
    return env
}

/** Kermit's default tag is empty, which logcat tag filters drop; the room placement logs carry their own. */
internal val roomLog = Logger.withTag("XrRoomFrame")

private const val ROOM_FRAME = "room frame"
