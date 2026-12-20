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

import androidx.xr.arcore.Plane
import androidx.xr.arcore.PlaneLabel
import androidx.xr.arcore.TrackingState
import androidx.xr.runtime.Config
import androidx.xr.runtime.PlaneTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionConfigureSuccess
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.feature.node.showcase.ShowcaseVec3
import org.meshtastic.feature.xr.SceneUnderstandingGrant
import kotlin.math.atan2
import kotlin.time.Duration.Companion.seconds

/**
 * The room's real desks and walls in [room]'s space, asking for the permission when [ask] and it is not held. Empty
 * when it is denied, plane tracking is unavailable, or nothing turns up within a few seconds; the fallback room then
 * stands in.
 */
internal suspend fun readShowcaseSurfaces(
    session: Session,
    grant: SceneUnderstandingGrant,
    room: Entity,
    ask: Boolean,
): List<ShowcaseSurface> {
    val allowed = grant.granted || (ask && grant.request())
    if (!allowed || !trackPlanes(session)) return emptyList()
    val planes = Plane.subscribe(session)
    val ready = withTimeoutOrNull(PLANE_WAIT) { planes.first { found -> found.any { it.isShowcaseSurface() } } }
    return (ready ?: planes.value).filter { it.isShowcaseSurface() }.map { it.toSurface(session, room) }
}

private val PLANE_WAIT = 4.seconds

private fun trackPlanes(session: Session): Boolean = try {
    val config = Config.Builder(session.config).setPlaneTracking(PlaneTrackingMode.HORIZONTAL_AND_VERTICAL).build()
    session.configure(config) is SessionConfigureSuccess
} catch (_: SecurityException) {
    false
} catch (_: IllegalStateException) {
    false
} catch (_: UnsupportedOperationException) {
    false
}

private fun Plane.isShowcaseSurface(): Boolean {
    val now = state.value
    return now.trackingState == TrackingState.TRACKING &&
        now.subsumedBy == null &&
        (now.label == PlaneLabel.TABLE || now.label == PlaneLabel.WALL)
}

// A plane's local Y is its normal and its extents run along local X and Z.
private fun Plane.toSurface(session: Session, room: Entity): ShowcaseSurface {
    val now = state.value
    val pose = session.scene.perceptionSpace.transformPoseTo(now.centerPose, room)
    val isWall = now.label == PlaneLabel.WALL
    val facing = pose.rotation * if (isWall) Vector3.Up else Vector3(0f, 0f, 1f)
    val at = pose.translation
    return ShowcaseSurface(
        kind = if (isWall) ShowcaseSurfaceKind.WALL else ShowcaseSurfaceKind.TABLE,
        center = ShowcaseVec3(at.x, at.y, at.z),
        width = now.extents.width,
        depth = now.extents.height,
        yaw = atan2(facing.x, facing.z),
    )
}
