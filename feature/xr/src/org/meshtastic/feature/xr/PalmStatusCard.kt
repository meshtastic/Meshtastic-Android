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

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.xr.arcore.ArDevice
import androidx.xr.arcore.Hand
import androidx.xr.arcore.HandJointType
import androidx.xr.arcore.HandSide
import androidx.xr.arcore.TrackingState
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.DeviceTrackingMode
import androidx.xr.runtime.HandTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionConfigureSuccess
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.scene
import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.combine
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.connected
import org.meshtastic.core.resources.connecting
import org.meshtastic.core.resources.device_sleeping
import org.meshtastic.core.resources.disconnected
import org.meshtastic.core.resources.live_update_unread
import org.meshtastic.core.resources.not_connected
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.roundToInt

private const val HAND_TRACKING_PERMISSION = "android.permission.HAND_TRACKING"
private const val HEAD_TRACKING_PERMISSION = "android.permission.HEAD_TRACKING"
private const val PREFS = "xr_palm_card"
private const val ASKED = "hand_tracking_asked"
private const val CARD_NAME = "palm status"
private const val CARD_WIDTH_DP = 320
private const val CARD_HEIGHT_DP = 180

/** The card's real width: its 22sp name is 11 mm tall, over 1.5 degrees at an arm's-length 40 cm. */
private const val CARD_WIDTH_METERS = 0.16f

/**
 * The palm-up status card, for Full Space: turning a palm up shows [status] floating over it. It asks for hand tracking
 * the first time it is shown and never again, and draws nothing while that is refused.
 */
@Composable
fun PalmStatusCard(status: PalmStatus) {
    val session = LocalSession.current ?: return
    val context = LocalContext.current
    var granted by remember { mutableStateOf(context.holds(HAND_TRACKING_PERMISSION)) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    @Suppress("UnnecessaryLaunchedEffect") // Permission requests run once per install, never per recomposition.
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!granted && !prefs.getBoolean(ASKED, false)) {
            prefs.edit().putBoolean(ASKED, true).apply()
            request.launch(HAND_TRACKING_PERMISSION)
        }
    }
    if (granted) PalmCardPanel(session, status)
}

private fun Context.holds(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** The card as a panel that follows whichever palm is up, the hand the user does not point with first. */
@Composable
private fun PalmCardPanel(session: Session, status: PalmStatus) {
    val context = LocalContext.current
    val composition = rememberCompositionContext()
    // A view outside the activity's own tree finds neither of these by itself, and Compose will not start without.
    val lifecycle = LocalLifecycleOwner.current
    val savedState = LocalSavedStateRegistryOwner.current
    val shown by rememberUpdatedState(status)
    LaunchedEffect(session) {
        val hands = trackedHands(session, context) ?: return@LaunchedEffect
        val density = context.resources.displayMetrics.density
        val pixels = IntSize2d((CARD_WIDTH_DP * density).roundToInt(), (CARD_HEIGHT_DP * density).roundToInt())
        val view = ComposeView(context)
        view.setViewTreeLifecycleOwner(lifecycle)
        view.setViewTreeSavedStateRegistryOwner(savedState)
        view.setParentCompositionContext(composition)
        view.setContent { PalmStatusCardContent(shown, Modifier.fillMaxSize()) }
        val panel = PanelEntity.create(session, view, pixels, CARD_NAME, Pose.Identity, session.scene.activitySpace)
        panel.setScale(CARD_WIDTH_METERS / panel.size.width)
        panel.setEnabled(false)
        val up = BooleanArray(hands.size)
        try {
            combine(hands.map { it.state }) { it.toList() }
                .collect { states ->
                    val pose = states.indices.firstNotNullOfOrNull { i -> palmCardPose(session, states[i], up, i) }
                    if (pose != null) panel.setPose(pose)
                    if (panel.isEnabled() != (pose != null)) panel.setEnabled(pose != null)
                }
        } finally {
            if (!panel.isDisposed) panel.parent = null
        }
    }
}

/** Both hands with hand tracking switched on, the secondary hand first; null where the session refuses it. */
private fun trackedHands(session: Session, context: Context): List<Hand>? {
    val wanted = session.config.copy(handTracking = HandTrackingMode.BOTH)
    // The head places the card best, but is its own permission: used when the app already holds it, never asked for.
    val withHead =
        if (wanted.deviceTracking == DeviceTrackingMode.DISABLED && context.holds(HEAD_TRACKING_PERMISSION)) {
            wanted.copy(deviceTracking = DeviceTrackingMode.SPATIAL)
        } else {
            wanted
        }
    val configured =
        try {
            session.configure(withHead) is SessionConfigureSuccess
        } catch (e: SecurityException) {
            Logger.w(e) { "Hand tracking refused" }
            false
        } catch (e: UnsupportedOperationException) {
            Logger.w(e) { "Hand tracking unsupported" }
            false
        }
    if (!configured) return null
    val left = Hand.left(session)
    val right = Hand.right(session)
    return if (Hand.getPrimaryHandSide(context.contentResolver) == HandSide.LEFT) {
        listOf(right, left)
    } else {
        listOf(left, right)
    }
}

/**
 * Where the card goes for one hand, in the activity space, or null while its palm is not up. [up] keeps each hand's
 * last answer, so a palm near the limit does not flicker.
 */
private fun palmCardPose(session: Session, hand: Hand.State, up: BooleanArray, index: Int): Pose? {
    val joint = hand.handJoints[HandJointType.PALM]?.takeIf { hand.trackingState == TrackingState.TRACKING }
    val palm = joint?.translation?.toVec3()
    val rotation = joint?.rotation?.let { Quat(it.x, it.y, it.z, it.w) }
    if (palm == null || rotation == null) {
        up[index] = false
        return null
    }
    val viewer = headPosition(session) ?: PalmPose.estimatedViewer(palm, PalmPose.towardWrist(rotation))
    up[index] = PalmPose.isShown(up[index], palm, PalmPose.normal(rotation), viewer)
    return PalmPose.cardPose(palm, viewer)
        .takeIf { up[index] }
        ?.let { card ->
            val inPerception =
                Pose(
                    Vector3(card.position.x, card.position.y, card.position.z),
                    Quaternion(card.rotation.x, card.rotation.y, card.rotation.z, card.rotation.w),
                )
            session.scene.perceptionSpace.transformPoseTo(inPerception, session.scene.activitySpace)
        }
}

/** The head in the perception space the hand joints are in, or null while the session does not track it. */
private fun headPosition(session: Session): Vec3? {
    if (session.config.deviceTracking == DeviceTrackingMode.DISABLED) return null
    val device = ArDevice.getInstance(session).state.value
    return device.devicePose.translation.takeIf { device.trackingState == TrackingState.TRACKING }?.toVec3()
}

private fun Vector3.toVec3() = Vec3(x, y, z)

/** The card's face: the radio's name, its link and battery, and the unread messages, in type sized for a palm. */
@Composable
internal fun PalmStatusCardContent(status: PalmStatus, modifier: Modifier = Modifier) {
    val link =
        stringResource(
            when (status.link) {
                PalmLink.CONNECTED -> Res.string.connected
                PalmLink.SLEEPING -> Res.string.device_sleeping
                PalmLink.CONNECTING -> Res.string.connecting
                PalmLink.DISCONNECTED -> Res.string.disconnected
            },
        )
    val battery = status.batteryPercent?.let { MetricFormatter.percent(it) }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = status.radioName ?: stringResource(Res.string.not_connected),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(link.takeIf { status.radioName != null }, battery).joinToString(" · "),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(Res.string.live_update_unread, status.unreadMessages),
                style = MaterialTheme.typography.headlineSmall,
            )
        }
    }
}
