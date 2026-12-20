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
import android.graphics.drawable.BitmapDrawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.xr.compose.platform.LocalSession
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.MovableComponent
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.device_model_in_space_hint
import org.meshtastic.core.resources.device_model_load_failed
import org.meshtastic.core.resources.device_model_user_button
import org.meshtastic.core.resources.mirror_back
import org.meshtastic.core.resources.mirror_hint_select_touch
import org.meshtastic.core.resources.select
import org.meshtastic.core.ui.icon.ArrowBack
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.RadioButtonUnchecked
import org.meshtastic.core.ui.input.INPUT_BACK
import org.meshtastic.core.ui.input.INPUT_SELECT
import org.meshtastic.core.ui.input.INPUT_USER_PRESS
import org.meshtastic.core.ui.input.swipeInputEvent
import org.meshtastic.core.ui.input.toDevicePixel
import org.meshtastic.core.ui.input.userPressIsButton
import org.meshtastic.core.ui.util.DeviceModelArViewer
import org.meshtastic.feature.map.terrain.cinema.CinemaModelStandLayout
import org.meshtastic.feature.node.component.BananaToggle
import org.meshtastic.feature.node.component.chirpyTaps
import org.meshtastic.feature.node.component.toBitmap
import org.meshtastic.feature.node.model.BananaForScale
import org.meshtastic.feature.node.model.GlbBounds
import org.meshtastic.sdk.DisplayImage
import kotlin.math.roundToInt

/** On an XR headset, the device model stands in the room instead of in [fallback]'s phone AR view. */
fun spatialDeviceModelViewer(fallback: DeviceModelArViewer?): DeviceModelArViewer = SpatialOrFallbackViewer(fallback)

private class SpatialOrFallbackViewer(private val fallback: DeviceModelArViewer?) : DeviceModelArViewer {
    @Composable override fun isAvailable(): Boolean = LocalSession.current != null || fallback?.isAvailable() == true

    @Composable
    override fun Content(
        glb: ByteArray,
        title: String,
        notice: String?,
        onDismiss: () -> Unit,
        screenMin: FloatArray?,
        screenMax: FloatArray?,
        screenFrame: DisplayImage?,
        banana: ByteArray?,
        bananaShown: Boolean,
        onBananaShownChange: (Boolean) -> Unit,
        onToggleChirpy: () -> Unit,
        onScreenInput: ((eventCode: Int, touchX: Int, touchY: Int) -> Unit)?,
    ) {
        val session = LocalSession.current
        if (session == null) {
            fallback?.Content(
                glb,
                title,
                notice,
                onDismiss,
                screenMin,
                screenMax,
                screenFrame,
                banana,
                bananaShown,
                onBananaShownChange,
                onToggleChirpy,
                onScreenInput,
            )
        } else {
            DeviceModelInSpace(
                session,
                glb,
                title,
                notice,
                onDismiss,
                screen = if (screenMin != null && screenMax != null) GlbBounds(screenMin, screenMax) else null,
                screenFrame = screenFrame,
                banana = banana,
                bananaShown = bananaShown,
                onBananaShownChange = onBananaShownChange,
                onToggleChirpy = onToggleChirpy,
                onScreenInput = onScreenInput,
            )
        }
    }
}

/**
 * The model at real size beside the app panel: the flasher's models are in meters, as is the activity space, so nothing
 * is scaled beyond undoing the main panel's own scale. 3D content shows only in Full Space, so opening it asks for it.
 */
@Composable
@Suppress("LongParameterList")
private fun DeviceModelInSpace(
    session: Session,
    glb: ByteArray,
    title: String,
    notice: String?,
    onDismiss: () -> Unit,
    screen: GlbBounds?,
    screenFrame: DisplayImage?,
    banana: ByteArray?,
    bananaShown: Boolean,
    onBananaShownChange: (Boolean) -> Unit,
    onToggleChirpy: () -> Unit,
    onScreenInput: ((eventCode: Int, touchX: Int, touchY: Int) -> Unit)?,
) {
    BackHandler(onBack = onDismiss)
    DisposableEffect(session) {
        session.scene.requestFullSpace()
        onDispose {}
    }
    var failed by remember { mutableStateOf(false) }
    var device by remember { mutableStateOf<GltfModelEntity?>(null) }
    val onStand by CinemaModelStand.open.collectAsState()
    val zoom by CinemaModelStand.zoom.collectAsState()
    if (LocalSpatialCapabilities.current.isContent3dEnabled) {
        LaunchedEffect(session, glb, onStand) {
            failed = false
            val model =
                loadModel(session, glb, MODEL_NAME)
                    ?: run {
                        failed = true
                        return@LaunchedEffect
                    }
            val entity = if (onStand) standEntity(session, model) else besidePanel(session, model)
            entity.contentDescription = title
            entity.addComponent(MovableComponent.createSystemMovable(session))
            device = entity
            try {
                awaitCancellation()
            } finally {
                device = null
                release(entity, model)
            }
        }
        LaunchedEffect(device, onStand, zoom) {
            if (onStand) device?.setScale(CinemaModelStandLayout.clampZoom(zoom))
        }
        DeviceScreenPanel(session, device, screen, screenFrame, onScreenInput)
        DeviceBanana(session, device, glb, banana?.takeIf { bananaShown })
    }
    InSpaceChrome(
        title = title,
        notice = notice,
        failed = failed,
        onDismiss = onDismiss,
        bananaShown = bananaShown,
        onBananaShownChange = onBananaShownChange,
        onToggleChirpy = onToggleChirpy,
        userButton = userPressIsButton(screenFrame?.format),
        onScreenInput = onScreenInput,
        onStand = onStand,
    )
}

/**
 * The live screen on the display glass, a child of [device] so it moves and turns with it. While [onInput] is set, a
 * tap, long press or swipe on it reaches the device as it does from the debug mirror screen.
 */
@Composable
private fun DeviceScreenPanel(
    session: Session,
    device: GltfModelEntity?,
    glass: GlbBounds?,
    frame: DisplayImage?,
    onInput: ((eventCode: Int, touchX: Int, touchY: Int) -> Unit)?,
) {
    val context = LocalContext.current
    val shownFrame by rememberUpdatedState(frame)
    val input by rememberUpdatedState(onInput)
    // A panel keeps its view parented, so each panel gets its own.
    val view =
        remember(session, device, glass) {
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_XY
                setOnTouchListener(ScreenGestures(context, { shownFrame }, { input }))
            }
        }
    // Nearest neighbor keeps the display's pixels square instead of smearing them; decoded once per frame.
    val screen =
        remember(frame, view) {
            frame?.toBitmap()?.let { bitmap -> BitmapDrawable(view.resources, bitmap).apply { setFilterBitmap(false) } }
        }
    SideEffect { screen?.let(view::setImageDrawable) }
    LaunchedEffect(session, device, glass) {
        val parent = device ?: return@LaunchedEffect
        val bounds = glass ?: return@LaunchedEffect
        val width = bounds.max[0] - bounds.min[0]
        val height = bounds.max[1] - bounds.min[1]
        if (width <= 0f || height <= 0f) return@LaunchedEffect
        val at = Vector3(bounds.center[0], bounds.center[1], bounds.max[2] + SCREEN_LIFT_METERS)
        // Made in pixels, so the glass gets a sharp texture, then shrunk to the glass's real size.
        val pixels = IntSize2d(SCREEN_PIXELS_WIDE, (SCREEN_PIXELS_WIDE * height / width).roundToInt())
        val panel = PanelEntity.create(session, view, pixels, SCREEN_NAME, Pose(at), parent)
        panel.setScale(width / panel.size.width)
        try {
            awaitCancellation()
        } finally {
            // Disposing the device disposes its children, so the panel may already be gone.
            if (!panel.isDisposed) panel.parent = null
        }
    }
}

/**
 * Pointer input on the live screen as firmware input events: a tap is the touch drivers' USER_PRESS and a long press
 * their SELECT, both at the display pixel under the pointer, and a swipe is one direction key.
 */
private class ScreenGestures(
    context: Context,
    private val frame: () -> DisplayImage?,
    private val input: () -> ((eventCode: Int, touchX: Int, touchY: Int) -> Unit)?,
) : GestureDetector.SimpleOnGestureListener(),
    View.OnTouchListener {
    // Not its own double-tap listener, or the second tap of a quick pair would skip onSingleTapUp.
    private val detector = GestureDetector(context, this).apply { setOnDoubleTapListener(null) }
    private var width = 0
    private var height = 0
    private var downX = 0f
    private var downY = 0f
    private var pressed = false

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        val send = input() ?: return false
        width = view.width
        height = view.height
        detector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pressed = false
            }

            // A tap or long press has already been sent as one; anything else that travelled far enough is a swipe.
            MotionEvent.ACTION_UP ->
                if (!pressed) {
                    swipeInputEvent(event.x - downX, event.y - downY, width * SWIPE_FRACTION)?.let { send(it, 0, 0) }
                }
        }
        return true
    }

    override fun onSingleTapUp(e: MotionEvent): Boolean {
        press(INPUT_USER_PRESS, e)
        return true
    }

    override fun onLongPress(e: MotionEvent) = press(INPUT_SELECT, e)

    private fun press(eventCode: Int, at: MotionEvent) {
        pressed = true
        val shown = frame() ?: return
        input()?.invoke(eventCode, toDevicePixel(at.x, width, shown.width), toDevicePixel(at.y, height, shown.height))
    }
}

/** The banana on the device's left, a child of [device] so toggling it leaves the device loaded. */
@Composable
private fun DeviceBanana(session: Session, device: GltfModelEntity?, glb: ByteArray, banana: ByteArray?) {
    LaunchedEffect(session, device, banana) {
        val parent = device ?: return@LaunchedEffect
        val bananaGlb = banana ?: return@LaunchedEffect
        val at =
            GlbBounds.parse(glb)?.let { d -> GlbBounds.parse(bananaGlb)?.let { BananaForScale.beside(d, it) } }
                ?: return@LaunchedEffect
        val model = loadModel(session, bananaGlb, BANANA_NAME) ?: return@LaunchedEffect
        val entity = GltfModelEntity.create(session, model, Pose(Vector3(at[0], at[1], at[2])), parent)
        try {
            awaitCancellation()
        } finally {
            release(entity, model)
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun InSpaceChrome(
    title: String,
    notice: String?,
    failed: Boolean,
    onDismiss: () -> Unit,
    bananaShown: Boolean,
    onBananaShownChange: (Boolean) -> Unit,
    onToggleChirpy: () -> Unit,
    userButton: Boolean,
    onScreenInput: ((eventCode: Int, touchX: Int, touchY: Int) -> Unit)?,
    onStand: Boolean = false,
) {
    val toggleChirpy by rememberUpdatedState(onToggleChirpy)
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.widthIn(max = 480.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.chirpyTaps { toggleChirpy() },
                )
                Text(
                    stringResource(
                        if (failed) Res.string.device_model_load_failed else Res.string.device_model_in_space_hint,
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    BananaToggle(checked = bananaShown, onCheckedChange = onBananaShownChange)
                    // XrTargetSize: Android XR's pointer target, above Material's 48dp.
                    FilledTonalIconButton(onClick = onDismiss, modifier = Modifier.size(XrTargetSize)) {
                        Icon(MeshtasticIcons.Close, contentDescription = stringResource(Res.string.close))
                    }
                }
                onScreenInput?.let { ScreenButtons(userButton, onEvent = { eventCode -> it(eventCode, 0, 0) }) }
                if (onStand) {
                    val zoom by CinemaModelStand.zoom.collectAsState()
                    CinemaModelStandSize(zoom, onZoomChange = { CinemaModelStand.zoom.value = it })
                }
                notice?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/**
 * The device's own buttons, for what a tap on its screen cannot say where the firmware UI ignores where a tap lands.
 * [DisplayInfo][org.meshtastic.proto.DisplayInfo] does not say which keys a device has, so every device gets Select and
 * Back, and the user button wherever [userButton] says firmware takes a bare USER_PRESS as one.
 */
@Composable
private fun ScreenButtons(userButton: Boolean, onEvent: (eventCode: Int) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // XrTargetSize: Android XR's pointer target, above Material's 48dp.
            if (userButton) {
                FilledTonalIconButton(
                    onClick = { onEvent(INPUT_USER_PRESS) },
                    modifier = Modifier.size(XrTargetSize),
                ) {
                    Icon(
                        MeshtasticIcons.RadioButtonUnchecked,
                        contentDescription = stringResource(Res.string.device_model_user_button),
                    )
                }
            }
            FilledTonalIconButton(onClick = { onEvent(INPUT_SELECT) }, modifier = Modifier.size(XrTargetSize)) {
                Icon(MeshtasticIcons.Check, contentDescription = stringResource(Res.string.select))
            }
            FilledTonalIconButton(onClick = { onEvent(INPUT_BACK) }, modifier = Modifier.size(XrTargetSize)) {
                Icon(MeshtasticIcons.ArrowBack, contentDescription = stringResource(Res.string.mirror_back))
            }
        }
        Text(
            stringResource(Res.string.mirror_hint_select_touch),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** The model at real size in the main panel's plane past its right edge, room between for the banana on its left. */
private fun besidePanel(session: Session, model: GltfModel): GltfModelEntity {
    val panel = session.scene.mainPanelEntity
    val size = panel.size
    // The system scales the main panel with its distance; undo that so the model is its real size.
    val scale = panel.getScale(Space.ACTIVITY)
    val beside = Vector3(size.width / 2f + CLEARANCE_METERS / scale, -size.height * DROP_FRACTION, 0f)
    return GltfModelEntity.create(session, model, Pose(beside), panel).apply { setScale(1f / scale) }
}

/** The model on the cinema's stand, in the floor-origin activity space, which is in meters as the model is. */
private fun standEntity(session: Session, model: GltfModel): GltfModelEntity =
    GltfModelEntity.create(session, model, CinemaModelStand.pose(), session.scene.activitySpace)

/** The entity goes before the model it borrows: the native side aborts if the model is released while it is held. */
@Suppress("DEPRECATION")
private fun release(entity: GltfModelEntity, model: GltfModel) {
    entity.dispose()
    model.close()
}

private suspend fun loadModel(session: Session, glb: ByteArray, name: String): GltfModel? = try {
    GltfModel.create(session, glb, name)
} catch (e: CancellationException) {
    throw e
} catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
    Logger.w(e) { "Model $name failed to load in space" }
    null
}

private const val MODEL_NAME = "device"
private const val BANANA_NAME = "banana"
private const val SCREEN_NAME = "screen"
private const val SCREEN_PIXELS_WIDE = 512
private const val SCREEN_LIFT_METERS = 0.0005f

// A swipe on the live screen counts once it crosses this much of the screen's width.
private const val SWIPE_FRACTION = 0.2f
private const val CLEARANCE_METERS = 0.25f
private const val DROP_FRACTION = 0.25f
