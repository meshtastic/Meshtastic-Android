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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.scenecore.PanelEntity
import kotlinx.coroutines.awaitCancellation
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors.Companion.SEATED_EYE_HEIGHT
import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose
import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.length
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.plus
import org.meshtastic.feature.map.terrain.spatial.times
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.feature.xr.scene.rememberPanelViews
import org.meshtastic.feature.xr.scene.scenePose
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The Full Space [controls] on a strip under the cinema [screen] in [frame], scaled with the screen's design and near
 * enough that no sill or furniture hides it.
 */
@Composable
internal fun ScreenControls(frame: RoomFrame, screen: CinemaBoardPose, controls: @Composable () -> Unit) {
    val views = rememberPanelViews()
    val shown by rememberUpdatedState(controls)
    LaunchedEffect(frame, screen) {
        val view = views.create { ControlsStrip(shown) }
        val size = pixels(SCREEN_DESIGN_WIDTH_DP, STRIP_HEIGHT_DP, views.density)
        val at = scenePose(screen.position, screen.orientation)
        val strip = PanelEntity.create(frame.session, view, size, STRIP_NAME, at, frame.entity)
        val fit = screen.width / strip.size.width
        val (below, nearer) = inReach(controlsStripCenter(screen, strip.size.height * fit))
        strip.setScale(fit * nearer)
        strip.setPose(scenePose(below.position, below.rotation))
        try {
            awaitCancellation()
        } finally {
            releaseEntity(strip)
        }
    }
}

@Composable
private fun ControlsStrip(controls: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(STRIP_CORNER), color = MaterialTheme.colorScheme.surfaceContainer) {
            Box(Modifier.padding(STRIP_PADDING)) { controls() }
        }
    }
}

internal fun pixels(widthDp: Float, heightDp: Float, density: Float) =
    IntSize2d((widthDp * density).roundToInt(), (heightDp * density).roundToInt())

/** The screen's design size in dp: apple's [SCREEN_DESIGN_WIDTH_DP] wide, as tall as the anchor's aspect makes it. */
internal fun screenDesignSize(anchorWidth: Float, anchorHeight: Float): Pair<Float, Float> =
    SCREEN_DESIGN_WIDTH_DP to SCREEN_DESIGN_WIDTH_DP * anchorHeight / anchorWidth

/**
 * The controls strip [stripHeight] meters tall, centered under [screen] with [STRIP_GAP] between them and
 * [STRIP_FORWARD] out in front, turned as the screen is.
 */
internal fun controlsStripCenter(screen: CinemaBoardPose, stripHeight: Float): RigidPose {
    val local = Vec3(0f, -(screen.height / 2 + STRIP_GAP + stripHeight / 2), STRIP_FORWARD)
    return roomToActivity(RigidPose(screen.position, screen.orientation), RigidPose(local, Quat.IDENTITY))
}

/**
 * [pose] drawn along the seated eye's line of sight to [STRIP_REACH] from the eye, and the scale that keeps its size in
 * view. One already nearer stays.
 */
internal fun inReach(pose: RigidPose): Pair<RigidPose, Float> {
    val eye = Vec3(0f, SEATED_EYE_HEIGHT, 0f)
    val sight = pose.position - eye
    val nearer = min(1f, STRIP_REACH / sight.length())
    return pose.copy(position = eye + sight * nearer) to nearer
}

/** Apple's CinemaScreen is 1500 points wide. */
internal const val SCREEN_DESIGN_WIDTH_DP = 1500f
internal const val STRIP_GAP = 0.04f
internal const val STRIP_FORWARD = 0.05f

/** The radius the rooms keep clear around the seat, in meters. */
internal const val STRIP_REACH = 1f
private const val STRIP_HEIGHT_DP = 96f
private val STRIP_CORNER = 32.dp
private val STRIP_PADDING = 8.dp
private const val STRIP_NAME = "cinema screen controls"
