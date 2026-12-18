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
package org.meshtastic.feature.settings.debugging

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.mirror_active
import org.meshtastic.core.resources.mirror_back
import org.meshtastic.core.resources.mirror_eink_hint
import org.meshtastic.core.resources.mirror_frame_info
import org.meshtastic.core.resources.mirror_hint_keyboard_active
import org.meshtastic.core.resources.mirror_hint_select_touch
import org.meshtastic.core.resources.mirror_hint_tap_keyboard
import org.meshtastic.core.resources.mirror_keyboard
import org.meshtastic.core.resources.mirror_no_frame_yet
import org.meshtastic.core.resources.mirror_not_connected
import org.meshtastic.core.resources.mirror_off
import org.meshtastic.core.resources.mirror_unsupported
import org.meshtastic.core.resources.mirror_unsupported_hint
import org.meshtastic.core.resources.refresh
import org.meshtastic.core.ui.component.EmptyState
import org.meshtastic.core.ui.icon.Device
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.input.RemoteKey
import org.meshtastic.core.ui.input.RemoteKeyHandler
import org.meshtastic.core.ui.input.RemoteKeyboardSink
import org.meshtastic.proto.DisplayFrame
import org.meshtastic.proto.DisplayInfo
import org.meshtastic.sdk.DisplayImage

// M3 comfortable target for remote-control keys (48dp minimum + breathing room).
private val DPAD_KEY_SIZE = 56.dp

// OS-typematic-style auto-repeat, slowed to what a LoRa radio UI can render.
internal const val REPEAT_INITIAL_DELAY_MS = 500L
internal const val REPEAT_INTERVAL_MS = 100L

// Swipes on the mirror shorter than this are ignored as accidental.
private val SWIPE_THRESHOLD = 48.dp

// Mirror + D-pad fit comfortably side by side above this content width.
private val SIDE_BY_SIDE_MIN_WIDTH = 760.dp

/** Toggle, one-shot refresh, and the live frame's geometry. Split out to keep [DisplayMirrorContent] readable. */
@Composable
internal fun MirrorHeaderRow(
    mirroring: Boolean,
    active: Boolean,
    frame: DisplayImage?,
    onToggle: (Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier =
            Modifier.toggleable(value = mirroring, enabled = active, role = Role.Switch, onValueChange = onToggle),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Switch(
                checked = mirroring,
                onCheckedChange = null,
                enabled = active,
                modifier = Modifier.minimumInteractiveComponentSize(),
            )
            Text(
                text = stringResource(if (mirroring) Res.string.mirror_active else Res.string.mirror_off),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        OutlinedButton(onClick = onRefresh, enabled = active) { Text(stringResource(Res.string.refresh)) }
        if (frame != null) {
            Text(
                text = stringResource(Res.string.mirror_frame_info, frame.width, frame.height, frame.frameId),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/** Live view of the connected device's screen, with remote D-pad, keyboard, and touch control. */
@Composable
fun DisplayMirrorContent(modifier: Modifier = Modifier, viewModel: DisplayMirrorViewModel = metroViewModel()) {
    val frame by viewModel.frame.collectAsStateWithLifecycle()
    val renderedFrame by viewModel.renderedFrame.collectAsStateWithLifecycle()
    val mirroring by viewModel.mirroring.collectAsStateWithLifecycle()
    val connected by viewModel.connected.collectAsStateWithLifecycle()
    val displayInfo by viewModel.displayInfo.collectAsStateWithLifecycle()
    val supported by viewModel.supported.collectAsStateWithLifecycle()
    val managed by viewModel.managed.collectAsStateWithLifecycle()
    // Keys predate mirroring, so the D-pad stays live on firmware that cannot stream frames.
    val keysActive = connected && !managed
    val active = keysActive && supported

    // Don't leave the device streaming to a hidden tab or abandoned screen.
    DisposableEffect(Unit) { onDispose { viewModel.stopMirroring() } }

    Column(
        modifier = modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val currentFrame = frame
        MirrorHeaderRow(
            mirroring = mirroring,
            active = active,
            frame = currentFrame,
            onToggle = viewModel::setMirror,
            onRefresh = viewModel::requestFrame,
        )

        if (displayInfo?.panel_class == DisplayInfo.PanelClass.EINK) {
            Text(text = stringResource(Res.string.mirror_eink_hint), style = MaterialTheme.typography.labelSmall)
        }

        when {
            !connected -> {
                Text(text = stringResource(Res.string.mirror_not_connected))
                DpadCluster(enabled = false, onEvent = viewModel::sendKey)
            }

            !supported -> {
                EmptyState(
                    icon = MeshtasticIcons.Device,
                    title = stringResource(Res.string.mirror_unsupported),
                    supportingText = stringResource(Res.string.mirror_unsupported_hint),
                )
                DpadCluster(enabled = keysActive, onEvent = viewModel::sendKey)
            }

            currentFrame == null -> {
                Text(text = stringResource(Res.string.mirror_no_frame_yet))
                DpadCluster(enabled = active, onEvent = viewModel::sendKey)
            }

            else ->
                MirrorWithControls(
                    currentFrame,
                    renderedFrame,
                    enabled = active,
                    // MUI (the only RGB565 source) feeds taps to its own virtual pointer, touch panel or not
                    hasTouch = displayInfo?.has_touch == true || currentFrame.format == DisplayFrame.Format.RGB565,
                    onEvent = viewModel::sendKey,
                    onTouch = viewModel::sendTouch,
                    onChar = viewModel::sendChar,
                )
        }
    }
}

/** Controls sit beside the mirror when the window is wide enough, below it otherwise. */
@Suppress("LongParameterList")
@Composable
private fun MirrorWithControls(
    frame: DisplayImage,
    bitmap: ImageBitmap?,
    enabled: Boolean,
    hasTouch: Boolean,
    onEvent: (Int) -> Unit,
    onTouch: (Int, Int, Int) -> Unit,
    onChar: (Int) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= SIDE_BY_SIDE_MIN_WIDTH) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                MirrorSurface(
                    frame,
                    bitmap,
                    enabled,
                    hasTouch,
                    onEvent,
                    onTouch,
                    onChar,
                    modifier = Modifier.weight(1f, fill = false),
                )
                DpadCluster(enabled = enabled, onEvent = onEvent)
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                MirrorSurface(frame, bitmap, enabled, hasTouch, onEvent, onTouch, onChar)
                DpadCluster(enabled = enabled, onEvent = onEvent)
            }
        }
    }
}

/**
 * The live mirror plus its direct input affordances: a Keyboard chip toggles key capture, which raises the soft
 * keyboard (arrows navigate, Enter = OK, Esc = Back, typed text reaches the device as characters), swiping in a
 * cardinal direction sends one direction event, and on touch-capable devices tapping or long-pressing the image
 * forwards real touch coordinates; elsewhere a tap toggles capture.
 */
@Composable
@Suppress("LongParameterList")
private fun MirrorSurface(
    frame: DisplayImage,
    bitmap: ImageBitmap?,
    enabled: Boolean,
    hasTouch: Boolean,
    onEvent: (Int) -> Unit,
    onTouch: (Int, Int, Int) -> Unit,
    onChar: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    SideEffect(enabled) {
        if (!enabled) {
            focusManager.clearFocus()
        }
    }
    var focused by remember { mutableStateOf(false) }
    val currentFrame by rememberUpdatedState(frame)
    val focusColor = MaterialTheme.colorScheme.primary

    fun toggleKeyboard() = if (focused) focusManager.clearFocus() else focusRequester.requestFocus()

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val gestureModifier =
            if (enabled) {
                Modifier.pointerInput(hasTouch) {
                    detectTapGestures(
                        onTap = { offset ->
                            if (hasTouch) {
                                onTouch(
                                    INPUT_USER_PRESS,
                                    offset.toDeviceX(size.width, currentFrame),
                                    offset.toDeviceY(size.height, currentFrame),
                                )
                            } else {
                                // Tap toggles keyboard control so there is always a way out of capture.
                                toggleKeyboard()
                            }
                        },
                        onLongPress = { offset ->
                            // Physical touch drivers map a long-press to SELECT with coordinates.
                            if (hasTouch) {
                                onTouch(
                                    INPUT_SELECT,
                                    offset.toDeviceX(size.width, currentFrame),
                                    offset.toDeviceY(size.height, currentFrame),
                                )
                            }
                        },
                    )
                }
                    .swipeToDirection(onEvent)
            } else {
                Modifier
            }
        Box(modifier = gestureModifier.border(width = 2.dp, color = if (focused) focusColor else Color.Transparent)) {
            MirrorFrameImage(frame, bitmap)
            RemoteKeyboardSink(
                focusRequester = focusRequester,
                handler = mirrorKeyHandler(onEvent, onChar),
                modifier = Modifier.onFocusChanged { focused = it.isFocused },
            )
        }
        MirrorControlHints(
            focused = focused,
            hasTouch = hasTouch,
            enabled = enabled,
            onToggleKeyboard = { toggleKeyboard() },
        )
    }
}

@Composable
private fun MirrorControlHints(focused: Boolean, hasTouch: Boolean, enabled: Boolean, onToggleKeyboard: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = focused,
            onClick = onToggleKeyboard,
            enabled = enabled,
            label = { Text(stringResource(Res.string.mirror_keyboard)) },
        )
        Text(
            text =
            stringResource(
                when {
                    focused -> Res.string.mirror_hint_keyboard_active
                    hasTouch -> Res.string.mirror_hint_select_touch
                    else -> Res.string.mirror_hint_tap_keyboard
                },
            ),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/**
 * Maps the keyboard sink onto device input: navigation keys become input events, typed text and Backspace/Tab become
 * characters. Ctrl/Alt chords are left to the host, so desktop shortcuts never reach the device.
 */
private fun mirrorKeyHandler(onEvent: (Int) -> Unit, onChar: (Int) -> Unit) = RemoteKeyHandler(
    onText = { text -> forEachCodePoint(text, onChar) },
    onEnter = { onEvent(INPUT_SELECT) },
    onBackspace = { onChar(CHAR_BACKSPACE) },
    onKey = { key ->
        when (key) {
            RemoteKey.TAB -> onChar(CHAR_TAB)
            else -> key.toInputEvent()?.let(onEvent)
        }
    },
)

/** Converts a completed drag into one direction event along its dominant axis, ignoring short accidental swipes. */
private fun Modifier.swipeToDirection(onEvent: (Int) -> Unit): Modifier = pointerInput(Unit) {
    val threshold = SWIPE_THRESHOLD.toPx()
    var drag = Offset.Zero
    detectDragGestures(
        onDragStart = { drag = Offset.Zero },
        onDrag = { change, amount ->
            change.consume()
            drag += amount
        },
        onDragEnd = {
            val horizontal = drag.x
            val vertical = drag.y
            when {
                kotlin.math.abs(horizontal) < threshold && kotlin.math.abs(vertical) < threshold -> Unit

                kotlin.math.abs(horizontal) >= kotlin.math.abs(vertical) ->
                    onEvent(if (horizontal > 0) INPUT_RIGHT else INPUT_LEFT)

                else -> onEvent(if (vertical > 0) INPUT_DOWN else INPUT_UP)
            }
        },
    )
}

/** The remote cluster: circular 5-way ring (see [DpadRing]) with Back below-left, per TV-remote convention. */
@Composable
private fun DpadCluster(enabled: Boolean, onEvent: (Int) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DpadRing(
            enabled = enabled,
            onEvent = onEvent,
            onSelect = { onEvent(INPUT_SELECT) },
            onSelectLong = { onEvent(INPUT_SELECT_LONG) },
        )
        BackKey(enabled = enabled) { onEvent(INPUT_BACK) }
    }
}

@Composable
private fun BackKey(enabled: Boolean, onBack: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Box(
        contentAlignment = Alignment.Center,
        modifier =
        Modifier.size(DPAD_KEY_SIZE)
            .clip(CircleShape)
            .background(
                if (enabled) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            )
            .combinedClickable(enabled = enabled, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                onBack()
            },
    ) {
        Text(
            text = stringResource(Res.string.mirror_back),
            style = MaterialTheme.typography.labelMedium,
            color = dpadContentColor(enabled),
        )
    }
}
