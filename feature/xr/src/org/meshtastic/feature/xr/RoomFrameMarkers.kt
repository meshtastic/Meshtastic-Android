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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.FloatSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import kotlinx.coroutines.awaitCancellation
import org.meshtastic.feature.xr.scene.PanelViews
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.feature.xr.scene.rememberPanelViews
import org.meshtastic.feature.xr.scene.scenePose

/**
 * Debug only, behind the `MeshXrMap` switch: labeled squares at the room frame's origin, at the screen panel's spot, at
 * the activity space's origin and at the perception space's origin, with their activity-space poses logged on each room
 * apply, so the room frame can be checked against where the environment is drawn.
 */
@Composable
internal fun RoomFrameMarkers(session: Session, room: CinemaRoom?) {
    val context = LocalContext.current
    if (!remember(context) { opensMapAtLaunch(context) }) return
    val views = rememberPanelViews()
    val env by rememberRoomFrame(session, room)
    LaunchedEffect(session, room, env) {
        val screen = room?.let { roomAnchors(it) }?.let(::screenPanelPose)
        val activity = session.scene.activitySpace
        val perception = session.scene.perceptionSpace.transformPoseTo(Pose.Identity, activity)
        val markers =
            listOfNotNull(
                marker(session, views, ROOM_ORIGIN, Color.Red, Pose.Identity, roomFrame(session)),
                screen?.let {
                    marker(
                        session,
                        views,
                        SCREEN,
                        Color.Green,
                        scenePose(it.position, it.orientation),
                        roomFrame(session),
                    )
                },
                marker(session, views, ACTIVITY_ORIGIN, Color.Blue, Pose.Identity, activity),
                marker(session, views, PERCEPTION_ORIGIN, Color.Yellow, perception, activity),
            )
        markers.forEach { roomLog.i { "Marker ${it.first} in activity space ${it.second.getPose(Space.ACTIVITY)}" } }
        try {
            awaitCancellation()
        } finally {
            markers.forEach { releaseEntity(it.second) }
        }
    }
}

private fun marker(
    session: Session,
    views: PanelViews,
    label: String,
    color: Color,
    pose: Pose,
    parent: Entity,
): Pair<String, PanelEntity> {
    val view = views.create {
        Box(Modifier.fillMaxSize().background(color), contentAlignment = Alignment.Center) {
            Text(label, color = Color.Black)
        }
    }
    return label to PanelEntity.create(session, view, FloatSize2d(MARKER_METERS, MARKER_METERS), label, pose, parent)
}

private const val MARKER_METERS = 0.12f
private const val ROOM_ORIGIN = "ROOM 0"
private const val SCREEN = "SCREEN"
private const val ACTIVITY_ORIGIN = "ACT 0"
private const val PERCEPTION_ORIGIN = "PERC 0"
