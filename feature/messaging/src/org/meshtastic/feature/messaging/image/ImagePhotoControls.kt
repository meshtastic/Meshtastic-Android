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

package org.meshtastic.feature.messaging.image

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_brightness
import org.meshtastic.core.resources.image_compose_contrast
import org.meshtastic.core.resources.image_compose_rotate
import org.meshtastic.core.resources.image_compose_saturation
import org.meshtastic.core.resources.image_compose_shape
import org.meshtastic.core.resources.image_compose_shape_landscape
import org.meshtastic.core.resources.image_compose_shape_portrait
import org.meshtastic.core.resources.image_compose_shape_square
import org.meshtastic.core.resources.image_compose_zoom
import org.meshtastic.core.resources.reset
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.component.rememberHoistedSliderState
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Rotate
import org.meshtastic.core.ui.theme.primaryText

/** How far outside its thumb a finger lands when taking hold of it. */
private val THUMB_REACH = 12.dp

/** The editor's own margin at the sides of the screen. */
private val SCREEN_MARGIN = 16.dp

private val SHAPES =
    mapOf(
        ImageShape.Square to Res.string.image_compose_shape_square,
        ImageShape.Landscape to Res.string.image_compose_shape_landscape,
        ImageShape.Portrait to Res.string.image_compose_shape_portrait,
    )

/** The photo's shape, zoom and turn. */
@Composable
internal fun CropGroup(
    sketch: ImageSnapshot,
    photo: ArgbPhoto,
    onAction: (ImageAction) -> Unit,
    atScreenStart: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ShapeChoice(sketch.shape, onAction)
        ZoomAndRotate(sketch, photo, onAction, atScreenStart)
        PanRow(sketch, onAction)
        ResetButton(changed = sketch.quarterTurns != 0 || sketch.transform != PhotoTransform()) {
            onAction(ImageAction.ResetCrop)
        }
    }
}

@Composable
internal fun ShapeChoice(selected: ImageShape, onAction: (ImageAction) -> Unit) {
    val name = stringResource(Res.string.image_compose_shape)
    ConnectedChoice(
        choices = SHAPES,
        selected = selected,
        onSelect = { onAction(ImageAction.SetShape(it)) },
        modifier = Modifier.semantics { contentDescription = name },
    )
}

@Composable
private fun ZoomAndRotate(
    sketch: ImageSnapshot,
    photo: ArgbPhoto,
    onAction: (ImageAction) -> Unit,
    atScreenStart: Boolean,
) {
    val transform = sketch.transform
    Row(verticalAlignment = Alignment.CenterVertically) {
        LabeledSlider(
            label = stringResource(Res.string.image_compose_zoom),
            value = transform.zoom,
            range = 1f..PhotoTransform.MAX_ZOOM,
            onSlide = {
                val zoomed = transform.moved(photo, sketch.shape.aspect, 0f, 0f, it / transform.zoom)
                onAction(ImageAction.Slide(ImageAction.Transform(zoomed)))
            },
            onDone = { onAction(ImageAction.GestureEnd) },
            modifier = Modifier.weight(1f).clearOfBackGesture(atScreenStart),
        )
        IconButton(onClick = { onAction(ImageAction.RotatePhoto) }) {
            LabelTooltipIcon(MeshtasticIcons.Rotate, stringResource(Res.string.image_compose_rotate))
        }
    }
}

@Composable
internal fun AdjustGroup(adjust: PhotoAdjust, onAction: (ImageAction) -> Unit, atScreenStart: Boolean) {
    fun slide(to: PhotoAdjust) = onAction(ImageAction.Slide(ImageAction.Adjust(to)))
    val done = { onAction(ImageAction.GestureEnd) }
    Column {
        val range = -1f..1f
        LabeledSlider(
            label = stringResource(Res.string.image_compose_brightness),
            value = adjust.brightness,
            range = range,
            onSlide = { slide(adjust.copy(brightness = it)) },
            onDone = done,
            modifier = Modifier.clearOfBackGesture(atScreenStart),
        )
        LabeledSlider(
            label = stringResource(Res.string.image_compose_contrast),
            value = adjust.contrast,
            range = range,
            onSlide = { slide(adjust.copy(contrast = it)) },
            onDone = done,
            modifier = Modifier.clearOfBackGesture(atScreenStart),
        )
        LabeledSlider(
            label = stringResource(Res.string.image_compose_saturation),
            value = adjust.saturation,
            range = range,
            onSlide = { slide(adjust.copy(saturation = it)) },
            onDone = done,
            modifier = Modifier.clearOfBackGesture(atScreenStart),
        )
        ResetButton(changed = adjust != PhotoAdjust()) { onAction(ImageAction.ResetAdjust) }
    }
}

@Composable
private fun ResetButton(changed: Boolean, onClick: () -> Unit) {
    val colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primaryText)
    TextButton(onClick = onClick, enabled = changed, colors = colors) { Text(stringResource(Res.string.reset)) }
}

/** [onSlide] follows the thumb and [onDone] marks where it is let go. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onSlide: (Float) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val slide by rememberUpdatedState(onSlide)
    val done by rememberUpdatedState(onDone)
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Slider(
            state = rememberHoistedSliderState(value, valueRange = range),
            onValueChange = { slide(it) },
            modifier = Modifier.semantics { contentDescription = label },
            onValueChangeFinished = { done() },
            // A range around zero fills from its middle.
            track = { if (range.start < 0f) SliderDefaults.CenteredTrack(it) else SliderDefaults.Track(it) },
        )
    }
}

/**
 * Keeps a slider's ends where a drag is not the system's back gesture. Excluding them from the gesture instead would
 * spend the 200 dp an edge that Android allows, which the canvas already takes. A side by side panel does not start at
 * the screen's edge, so [atScreenStart] is false there.
 */
@Composable
private fun Modifier.clearOfBackGesture(atScreenStart: Boolean): Modifier {
    val direction = LocalLayoutDirection.current
    val gestures = WindowInsets.systemGestures.asPaddingValues()

    fun extra(inset: Dp) = if (inset > 0.dp) (inset + THUMB_REACH - SCREEN_MARGIN).coerceAtLeast(0.dp) else 0.dp
    return padding(
        start = if (atScreenStart) extra(gestures.calculateStartPadding(direction)) else 0.dp,
        end = extra(gestures.calculateEndPadding(direction)),
    )
}
