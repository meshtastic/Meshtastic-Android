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
package org.meshtastic.feature.node.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.IconToggleButtonColors
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.heroImageFile
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.chirpy
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.device_model_banana_for_scale
import org.meshtastic.core.resources.device_model_load_failed
import org.meshtastic.core.resources.device_model_view_in_space
import org.meshtastic.core.resources.info
import org.meshtastic.core.ui.component.DeviceHardwareImage
import org.meshtastic.core.ui.component.MeshtasticDialogWindow
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.Info
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.ViewInAr
import org.meshtastic.core.ui.util.LocalDeviceModelArViewer
import org.meshtastic.sdk.DisplayImage

/** The hardware's real-size 3D model, orbitable, over the whole window; the illustration when it cannot be shown. */
@Composable
fun DeviceModelDialog(
    deviceHardware: DeviceHardware,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    mirrorScreen: Boolean = false,
    viewModel: DeviceModelViewModel = metroViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val mirrored = mirrorScreen && deviceModelDrawsScreen && (state as? DeviceModelState.Ready)?.screen != null
    val screenFrame = rememberMirroredScreen(viewModel, mirrored)
    val inputEnabled by viewModel.inputEnabled.collectAsStateWithLifecycle()
    val imageFile = deviceHardware.heroImageFile
    var chirpy by rememberSaveable { mutableStateOf(false) }
    // Once per open: a failed load clears the view model's key, so a later open retries.
    DisposableEffect(imageFile, chirpy) {
        when {
            chirpy -> viewModel.showChirpy()
            imageFile != null -> viewModel.load(imageFile)
            else -> viewModel.markFailed()
        }
        onDispose {}
    }
    val title = if (chirpy) stringResource(Res.string.chirpy) else deviceHardware.displayName
    var bananaShown by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(bananaShown) {
        viewModel.setBanana(bananaShown)
        onDispose {}
    }
    val withBanana by viewModel.withBanana.collectAsStateWithLifecycle()
    val banana by viewModel.banana.collectAsStateWithLifecycle()
    val ready = state as? DeviceModelState.Ready
    // The device alone until the banana is merged in, rather than a spinner over a model that was already showing.
    val shown = withBanana?.takeIf { bananaShown && it.imageFile == ready?.imageFile } ?: state

    val arViewer = LocalDeviceModelArViewer.current?.takeIf { it.isAvailable() }
    var inAr by rememberSaveable { mutableStateOf(false) }
    val arModel = ready?.takeIf { inAr && arViewer != null }

    MeshtasticDialogWindow(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        // The orbit view stays composed under AR with its surface dropped, so coming back does not reload the model.
        Box(modifier = modifier.fillMaxSize()) {
            OrbitContent(
                deviceHardware = deviceHardware,
                title = title,
                state = shown,
                screenFrame = screenFrame,
                onError = viewModel::markFailed,
                onDismiss = onDismiss,
                onOpenAr = if (arViewer != null) ({ inAr = true }) else null,
                onToggleChirpy = { chirpy = !chirpy },
                bananaShown = bananaShown,
                onBananaShownChange = { bananaShown = it },
                visible = arModel == null,
            )
            arModel?.let {
                // The device's own file: AR stands the banana beside it on the surface, clear of the rest poses.
                arViewer?.Content(
                    glb = it.glb,
                    title = title,
                    // With the banana merged in, its notice carries both credits.
                    notice = (shown as? DeviceModelState.Ready)?.copyright ?: it.copyright,
                    onDismiss = { inAr = false },
                    screenMin = it.screen?.min,
                    screenMax = it.screen?.max,
                    screenFrame = screenFrame,
                    banana = banana,
                    bananaShown = bananaShown,
                    onBananaShownChange = { shown -> bananaShown = shown },
                    onToggleChirpy = { chirpy = !chirpy },
                    onScreenInput = if (mirrored && inputEnabled) viewModel::sendInput else null,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OrbitContent(
    deviceHardware: DeviceHardware,
    title: String,
    state: DeviceModelState,
    screenFrame: DisplayImage?,
    onError: () -> Unit,
    onDismiss: () -> Unit,
    onOpenAr: (() -> Unit)?,
    onToggleChirpy: () -> Unit,
    bananaShown: Boolean,
    onBananaShownChange: (Boolean) -> Unit,
    visible: Boolean,
) {
    val ready = state as? DeviceModelState.Ready
    val toggleChirpy by rememberUpdatedState(onToggleChirpy)
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(MeshtasticIcons.Close, contentDescription = stringResource(Res.string.close))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 8.dp).weight(1f).chirpyTaps { toggleChirpy() },
                )
                if (ready != null) BananaToggle(bananaShown, onBananaShownChange)
                if (onOpenAr != null && ready != null) {
                    IconButton(onClick = onOpenAr) {
                        Icon(
                            MeshtasticIcons.ViewInAr,
                            contentDescription = stringResource(Res.string.device_model_view_in_space),
                        )
                    }
                }
            }
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when (val current = state) {
                    DeviceModelState.Loading -> LoadingIndicator()

                    DeviceModelState.Failed -> ModelFallback(deviceHardware)

                    is DeviceModelState.Ready ->
                        Box(modifier = Modifier.fillMaxSize()) {
                            DeviceModelScene(
                                glb = current.glb,
                                bounds = current.bounds,
                                onError = onError,
                                modifier = Modifier.fillMaxSize(),
                                visible = visible,
                                screen = current.screen,
                                screenFrame = screenFrame,
                            )
                            current.copyright?.let {
                                ModelNotice(it, Modifier.align(Alignment.BottomEnd).padding(16.dp))
                            }
                        }
                }
            }
        }
    }
}

/** Arms the connected device's screen mirror while [enabled]; null when it is off. */
@Composable
private fun rememberMirroredScreen(viewModel: DeviceModelViewModel, enabled: Boolean): DisplayImage? {
    val frame by viewModel.screenFrame.collectAsStateWithLifecycle()
    DisposableEffect(enabled) {
        viewModel.setMirror(enabled)
        onDispose { viewModel.setMirror(false) }
    }
    return frame.takeIf { enabled }
}

/**
 * The model file's own copyright notice behind an info button, shut until tapped, as the maps carry their credit. The
 * text is the owner's, so it is never translated or cut.
 */
@Composable
fun ModelNotice(
    notice: String,
    modifier: Modifier = Modifier,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    // The toggle is last, so the notice opens inboard of it from the trailing corner, in RTL too.
    Row(
        modifier = modifier.clip(RoundedCornerShape(24.dp)).background(containerColor),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(visible = expanded, modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = notice,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            )
        }
        IconButton(onClick = { expanded = !expanded }) {
            Icon(MeshtasticIcons.Info, contentDescription = stringResource(Res.string.info), tint = contentColor)
        }
    }
}

/** Stands a real-size banana beside the model, or takes it away. */
@Composable
fun BananaToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    colors: IconToggleButtonColors =
        IconButtonDefaults.iconToggleButtonColors(checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer),
) {
    IconToggleButton(checked = checked, onCheckedChange = onCheckedChange, modifier = modifier, colors = colors) {
        val label = stringResource(Res.string.device_model_banana_for_scale)
        // The emoji is the icon: it keeps its own colors, so the checked state shows in the container.
        Text(
            text = BANANA_EMOJI,
            fontSize = 22.sp,
            modifier = Modifier.clearAndSetSemantics { contentDescription = label },
        )
    }
}

private const val BANANA_EMOJI = "🍌"

/**
 * The easter egg on a viewer's title: every seventh tap calls [onToggle]. No ripple and no semantics, so it stays
 * hidden.
 */
fun Modifier.chirpyTaps(onToggle: () -> Unit): Modifier = pointerInput(onToggle) {
    var taps = 0
    detectTapGestures { if (++taps % CHIRPY_TAPS == 0) onToggle() }
}

private const val CHIRPY_TAPS = 7

@Composable
private fun ModelFallback(deviceHardware: DeviceHardware) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        DeviceHardwareImage(
            deviceHardware,
            Modifier.size(240.dp).padding(16.dp),
            contentScale = ContentScale.Inside,
            contentDescription = deviceHardware.displayName,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(Res.string.device_model_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
