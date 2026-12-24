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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.xr.arcore.ArDevice
import androidx.xr.arcore.TrackingState
import androidx.xr.runtime.DeviceTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionConfigureSuccess
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors.Companion.SEATED_EYE_HEIGHT
import org.meshtastic.feature.xr.scene.mainExecutor
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.feature.xr.scene.scenePose
import org.meshtastic.feature.xr.scene.toQuat
import org.meshtastic.feature.xr.scene.toVec3

/**
 * The one entity the cinema room and its content hang from in room coordinates: seat on the floor at its origin, +Y up,
 * -Z toward the screen. [pose] is where it stands in the activity space, under the user's head since the room applied.
 */
@Stable internal class RoomFrame(val session: Session, val entity: Entity, val pose: MutableState<RigidPose>)

private var shownFrame: RoomFrame? = null

/** The shown room frame's entity for callers not yet handed a [RoomFrame]; the activity space when there is none. */
internal fun roomFrame(session: Session): Entity =
    shownFrame?.takeIf { it.session == session && !it.entity.isDisposed }?.entity ?: activitySpace(session)

/** The room frame's pose in the activity space now, for a room rendered from [eyeHeight] above its floor. */
internal fun envInActivity(session: Session, eyeHeight: Float, head: Pose? = headInPerception(session)): RigidPose {
    val activity = session.scene.activitySpace
    // The perception space's origin is the head where the session started; a tracked head is better.
    val head = session.scene.perceptionSpace.transformPoseTo(head ?: Pose.Identity, activity)
    return envFromHead(RigidPose(head.translation.toVec3(), head.rotation.toQuat()), eyeHeight)
}

/**
 * Asks the session to track the head, so the room frame stands under it; the session origin stands in if it refuses.
 */
internal fun trackHead(session: Session) {
    if (session.config.deviceTracking != DeviceTrackingMode.DISABLED) return
    val tracked =
        try {
            session.configure(session.config.copy(deviceTracking = DeviceTrackingMode.SPATIAL)) is
                SessionConfigureSuccess
        } catch (e: SecurityException) {
            roomLog.w(e) { "Head tracking refused" }
            false
        } catch (e: UnsupportedOperationException) {
            roomLog.w(e) { "Head tracking unsupported" }
            false
        }
    roomLog.i { "Head tracking for the room frame: $tracked" }
}

private fun headInPerception(session: Session): Pose? {
    if (session.config.deviceTracking == DeviceTrackingMode.DISABLED) return null
    val device = ArDevice.getInstance(session).state.value
    return device.devicePose.takeIf { device.trackingState == TrackingState.TRACKING }
}

private fun activitySpace(session: Session) = session.scene.activitySpace

private fun RigidPose.toPose(): Pose = scenePose(position, rotation)

/**
 * The session's one [RoomFrame], released with the caller; it asks for head tracking when [roomChosen] turns true,
 * before the room has loaded. It stands under the user's head each time [appliedRoom] changes or the system or a debug
 * hook recenters while a room is up, and stays fixed in the world when the activity space's origin moves.
 */
@Composable
internal fun rememberRoomFrame(session: Session, appliedRoom: CinemaRoom?, roomChosen: Boolean): RoomFrame {
    val spaceChanges = remember(session) { mutableIntStateOf(0) }
    // A grant re-arms the tracked-pose watch, which turns tracking on and re-seats on its first pose.
    val grants = remember(session) { mutableIntStateOf(0) }
    if (roomChosen) HeadTrackingRequest { grants.intValue++ }
    val debugRecenters by XrDebugHooks.recenters.collectAsState()
    DisposableEffect(session, appliedRoom) {
        if (appliedRoom != null) session.scene.setSpaceChangedListener(mainExecutor) { spaceChanges.intValue++ }
        onDispose { if (appliedRoom != null) session.scene.clearSpaceChangedListener() }
    }
    val env = remember(session) { mutableStateOf(envInActivity(session, SEATED_EYE_HEIGHT)) }
    val frame =
        remember(session) {
            val entity = Entity.create(session, ROOM_FRAME, env.value.toPose(), activitySpace(session))
            RoomFrame(session, entity, env)
        }
    DisposableEffect(frame) {
        shownFrame = frame
        onDispose {
            if (shownFrame === frame) shownFrame = null
            releaseEntity(frame.entity)
        }
    }
    SeatFrame(frame, appliedRoom, spaceChanges.intValue + debugRecenters, grants.intValue)
    return frame
}

@Composable
private fun SeatFrame(frame: RoomFrame, appliedRoom: CinemaRoom?, recenter: Int, grants: Int) {
    val session = frame.session
    val env = frame.pose
    val eyeHeight by
        produceState(SEATED_EYE_HEIGHT, appliedRoom) {
            value = appliedRoom?.let { roomAnchors(it) }?.eyeHeight ?: SEATED_EYE_HEIGHT
        }
    val placedTracked = remember(session, appliedRoom) { mutableStateOf(false) }
    val fallbacks = remember(session, appliedRoom) { mutableIntStateOf(0) }
    val trackedSamples =
        rememberTrackedSamples(session, appliedRoom, grants) { fallbacks.intValue.takeUnless { placedTracked.value } }
    DisposableEffect(session, appliedRoom, eyeHeight, recenter, trackedSamples) {
        val activity = session.scene.activitySpace
        val perception = session.scene.perceptionSpace
        fun place(pose: RigidPose, cause: String) {
            env.value = pose
            frame.entity.setPose(pose.toPose())
            roomLog.i { "Room frame on $cause: room ${appliedRoom?.name}, eye $eyeHeight" }
        }
        if (appliedRoom != null) trackHead(session)
        // One head sample decides both the seat and whether it was tracked.
        val head = headInPerception(session)
        placedTracked.value = appliedRoom != null && head != null
        if (appliedRoom != null && head == null) fallbacks.intValue++
        val applied = envInActivity(session, eyeHeight, head)
        val inWorld = activity.transformPoseTo(applied.toPose(), perception)
        val moved = Runnable {
            val pose = perception.transformPoseTo(inWorld, activity)
            place(RigidPose(pose.translation.toVec3(), pose.rotation.toQuat()), "origin change")
        }
        place(applied, if (recenter == 0) "room apply" else "recenter $recenter")
        activity.addOriginChangedListener(mainExecutor, moved)
        // A destroyed activity's scene disposes its spaces before the composition leaves, and they throw from then on.
        onDispose { if (!activity.isDisposed) activity.removeOriginChangedListener(moved) }
    }
}

/**
 * Counts each time head tracking is live while [pendingSeat] names a fallback seat still waiting for a tracked one
 * (null once a tracked pose was placed), re-armed by each head tracking [grants]; stays 0 while tracking is refused or
 * unsupported.
 */
@Composable
private fun rememberTrackedSamples(
    session: Session,
    appliedRoom: CinemaRoom?,
    grants: Int,
    pendingSeat: () -> Int?,
): Int {
    val pending by rememberUpdatedState(pendingSeat)
    val samples = remember(session, appliedRoom) { mutableIntStateOf(0) }
    LaunchedEffect(session, appliedRoom, grants) {
        if (appliedRoom == null) return@LaunchedEffect
        trackHead(session)
        if (session.config.deviceTracking == DeviceTrackingMode.DISABLED) return@LaunchedEffect
        // Keyed on the fallback count, so every fallback seat re-arms even when a tracking pause was conflated away.
        combine(ArDevice.getInstance(session).state, snapshotFlow { pending() }) { device, seat ->
            seat.takeIf { device.trackingState == TrackingState.TRACKING }
        }
            .distinctUntilChanged()
            .filterNotNull()
            .collect { samples.intValue++ }
    }
    return samples.intValue
}

/** Kermit's default tag is empty, which logcat tag filters drop; the room placement logs carry their own. */
internal val roomLog = Logger.withTag("XrRoomFrame")

private const val ROOM_FRAME = "room frame"
