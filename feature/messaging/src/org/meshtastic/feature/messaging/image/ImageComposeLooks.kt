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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_add_photo
import org.meshtastic.core.resources.image_compose_adjust
import org.meshtastic.core.resources.image_compose_alternative
import org.meshtastic.core.resources.image_compose_brightness
import org.meshtastic.core.resources.image_compose_contrast
import org.meshtastic.core.resources.image_compose_look
import org.meshtastic.core.resources.image_compose_look_auto
import org.meshtastic.core.resources.image_compose_look_black_and_white
import org.meshtastic.core.resources.image_compose_look_dithered
import org.meshtastic.core.resources.image_compose_look_graphic
import org.meshtastic.core.resources.image_compose_look_line_art
import org.meshtastic.core.resources.image_compose_look_photo
import org.meshtastic.core.resources.image_compose_remove_photo
import org.meshtastic.core.resources.image_compose_rotate
import org.meshtastic.core.resources.image_compose_saturation
import org.meshtastic.core.resources.image_compose_shape
import org.meshtastic.core.resources.image_compose_shape_landscape
import org.meshtastic.core.resources.image_compose_shape_portrait
import org.meshtastic.core.resources.image_compose_shape_square
import org.meshtastic.core.resources.image_compose_zoom
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.component.rememberHoistedSliderState
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Rotate
import org.meshtastic.core.ui.im4.Im4Image
import org.meshtastic.kim4.Im4Encoding
import org.meshtastic.kim4.Im4Look

private val THUMBNAIL = 64.dp

/** How far outside its thumb a finger lands when taking hold of it. */
private val THUMB_REACH = 12.dp

/** The editor's own margin at the sides of the screen. */
private val SCREEN_MARGIN = 16.dp

private val LOOKS =
    mapOf(
        Im4Look.Automatic to Res.string.image_compose_look_auto,
        Im4Look.Photo to Res.string.image_compose_look_photo,
        Im4Look.Graphic to Res.string.image_compose_look_graphic,
        Im4Look.LineArt to Res.string.image_compose_look_line_art,
        Im4Look.BlackAndWhite to Res.string.image_compose_look_black_and_white,
        Im4Look.Dithered to Res.string.image_compose_look_dithered,
    )

private val SHAPES =
    mapOf(
        ImageShape.Square to Res.string.image_compose_shape_square,
        ImageShape.Landscape to Res.string.image_compose_shape_landscape,
        ImageShape.Portrait to Res.string.image_compose_shape_portrait,
    )

/** Adding a photo, and what can be done with it. */
@Composable
internal fun PhotoPanel(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    atScreenStart: Boolean,
    modifier: Modifier = Modifier,
) {
    val photo = state.sketch.turnedPhoto()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (photo == null) {
            Button(onClick = onPickPhoto, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.image_compose_add_photo))
            }
            ShapeChoice(state.sketch.shape, onAction)
        } else {
            if (state.choices.isNotEmpty()) Alternatives(state.choices, state.marked, onAction)
            LookChoice(state.sketch.look, onAction)
            ShapeChoice(state.sketch.shape, onAction)
            ZoomAndRotate(state.sketch, photo, onAction, atScreenStart)
            Adjustments(state.sketch.adjust, onAction, atScreenStart)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickPhoto) { Text(stringResource(Res.string.image_compose_add_photo)) }
                TextButton(onClick = { onAction(ImageAction.RemovePhoto) }) {
                    Text(stringResource(Res.string.image_compose_remove_photo))
                }
            }
        }
    }
}

/** Pictures of what else fits, each as it would arrive. */
@Composable
private fun Alternatives(choices: List<Im4Encoding>, marked: Im4Encoding?, onAction: (ImageAction) -> Unit) {
    // The four bands share the width rather than scroll, so the marked one is always in sight.
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { choice ->
            Thumbnail(
                encoding = choice,
                selected = choice === marked,
                onClick = { onAction(ImageAction.Choose(choice)) },
                modifier = Modifier.weight(1f, fill = false).widthIn(max = THUMBNAIL + 40.dp),
            )
        }
    }
}

@Composable
private fun Thumbnail(encoding: Im4Encoding, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val document = encoding.document
    val label =
        stringResource(
            Res.string.image_compose_alternative,
            document.width,
            document.height,
            encoding.photoColors,
        )
    val border =
        if (selected) {
            Modifier.border(3.dp, MaterialTheme.colorScheme.primary)
        } else {
            Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant)
        }
    Column(
        modifier.selectable(selected, role = Role.RadioButton, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(border.padding(3.dp).size(THUMBNAIL), contentAlignment = Alignment.Center) {
            Im4Image(document, Modifier.size(THUMBNAIL).clearAndSetSemantics {})
            if (selected) {
                Icon(
                    imageVector = MeshtasticIcons.Check,
                    contentDescription = null,
                    modifier =
                    Modifier.align(Alignment.TopEnd)
                        .background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraSmall)
                        .size(18.dp),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
        Text(text = label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
    }
}

@Composable
private fun LookChoice(selected: Im4Look, onAction: (ImageAction) -> Unit) {
    val name = stringResource(Res.string.image_compose_look)
    ChoiceRow(
        choices = LOOKS,
        selected = selected,
        onSelect = { onAction(ImageAction.SetLook(it)) },
        modifier =
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).semantics { contentDescription = name },
    )
}

@Composable
private fun ShapeChoice(selected: ImageShape, onAction: (ImageAction) -> Unit) {
    val name = stringResource(Res.string.image_compose_shape)
    SegmentedChoice(
        choices = SHAPES,
        selected = selected,
        onSelect = { onAction(ImageAction.SetShape(it)) },
        modifier =
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).semantics { contentDescription = name },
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
private fun Adjustments(adjust: PhotoAdjust, onAction: (ImageAction) -> Unit, atScreenStart: Boolean) {
    fun slide(to: PhotoAdjust) = onAction(ImageAction.Slide(ImageAction.Adjust(to)))
    val done = { onAction(ImageAction.GestureEnd) }
    Column {
        Text(stringResource(Res.string.image_compose_adjust), style = MaterialTheme.typography.titleSmall)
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
    }
}

/** [onSlide] follows the thumb and [onDone] marks where it is let go. */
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
