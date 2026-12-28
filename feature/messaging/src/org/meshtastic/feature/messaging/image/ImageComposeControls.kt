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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_add_photo
import org.meshtastic.core.resources.image_compose_add_text
import org.meshtastic.core.resources.image_compose_clear
import org.meshtastic.core.resources.image_compose_color_black
import org.meshtastic.core.resources.image_compose_color_blue
import org.meshtastic.core.resources.image_compose_color_brown
import org.meshtastic.core.resources.image_compose_color_cyan
import org.meshtastic.core.resources.image_compose_color_gray
import org.meshtastic.core.resources.image_compose_color_green
import org.meshtastic.core.resources.image_compose_color_orange
import org.meshtastic.core.resources.image_compose_color_pink
import org.meshtastic.core.resources.image_compose_color_purple
import org.meshtastic.core.resources.image_compose_color_red
import org.meshtastic.core.resources.image_compose_color_white
import org.meshtastic.core.resources.image_compose_color_yellow
import org.meshtastic.core.resources.image_compose_fill
import org.meshtastic.core.resources.image_compose_redo
import org.meshtastic.core.resources.image_compose_remove_photo
import org.meshtastic.core.resources.image_compose_rotate
import org.meshtastic.core.resources.image_compose_size_medium
import org.meshtastic.core.resources.image_compose_tool_arrow
import org.meshtastic.core.resources.image_compose_tool_ellipse
import org.meshtastic.core.resources.image_compose_tool_line
import org.meshtastic.core.resources.image_compose_tool_move_photo
import org.meshtastic.core.resources.image_compose_tool_pen
import org.meshtastic.core.resources.image_compose_tool_rectangle
import org.meshtastic.core.resources.image_compose_tool_text
import org.meshtastic.core.resources.image_compose_undo
import org.meshtastic.core.resources.image_compose_width
import org.meshtastic.core.resources.image_compose_width_thick
import org.meshtastic.core.resources.image_compose_width_thin
import org.meshtastic.core.resources.image_compose_zoom
import org.meshtastic.core.ui.component.rememberHoistedSliderState
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.MeshtasticIcons

private const val HALF_LUMINANCE = 0.5f

private class Swatch(val argb: Long, val name: StringResource)

// Drawing colors, not UI colors: each is exact in the format's 4 bits a channel.
private val SWATCHES =
    listOf(
        Swatch(0xFF000000, Res.string.image_compose_color_black),
        Swatch(0xFFFFFFFF, Res.string.image_compose_color_white),
        Swatch(0xFFDD2222, Res.string.image_compose_color_red),
        Swatch(0xFF22AA44, Res.string.image_compose_color_green),
        Swatch(0xFF2255DD, Res.string.image_compose_color_blue),
        Swatch(0xFFFFCC00, Res.string.image_compose_color_yellow),
        Swatch(0xFF888888, Res.string.image_compose_color_gray),
        Swatch(0xFFFF8800, Res.string.image_compose_color_orange),
        Swatch(0xFF8833CC, Res.string.image_compose_color_purple),
        Swatch(0xFFFF66AA, Res.string.image_compose_color_pink),
        Swatch(0xFF885522, Res.string.image_compose_color_brown),
        Swatch(0xFF22CCDD, Res.string.image_compose_color_cyan),
    )

private val TOOL_NAMES =
    mapOf(
        ImageTool.Pen to Res.string.image_compose_tool_pen,
        ImageTool.Line to Res.string.image_compose_tool_line,
        ImageTool.Arrow to Res.string.image_compose_tool_arrow,
        ImageTool.Rectangle to Res.string.image_compose_tool_rectangle,
        ImageTool.Ellipse to Res.string.image_compose_tool_ellipse,
        ImageTool.Text to Res.string.image_compose_tool_text,
        ImageTool.MovePhoto to Res.string.image_compose_tool_move_photo,
    )

private val LINE_WIDTHS =
    mapOf(
        WIDTH_THIN to Res.string.image_compose_width_thin,
        WIDTH_MEDIUM to Res.string.image_compose_size_medium,
        WIDTH_THICK to Res.string.image_compose_width_thick,
    )

/** Every control under the canvas. */
@Composable
internal fun ImageComposeControls(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    onAddText: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolRow(state, onAction, onAddText)
        SwatchRow(selected = state.argb, onSelect = { onAction(ImageAction.SelectColor(it)) })
        val width = stringResource(Res.string.image_compose_width)
        ChoiceRow(
            choices = LINE_WIDTHS,
            selected = state.width,
            onSelect = { onAction(ImageAction.SelectWidth(it)) },
            modifier = Modifier.semantics { contentDescription = width },
        )
        PhotoRow(state, onAction, onPickPhoto)
        HistoryRow(state, onAction, onClear)
    }
}

/** One chip for each of [choices], of which one is selected. */
@Composable
internal fun <T> ChoiceRow(
    choices: Map<T, StringResource>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (value, name) ->
            FilterChip(
                selected = value == selected,
                onClick = { onSelect(value) },
                label = { Text(stringResource(name)) },
            )
        }
    }
}

@Composable
private fun ToolRow(state: ImageComposeUiState, onAction: (ImageAction) -> Unit, onAddText: () -> Unit) {
    val tools = if (state.sketch.photo == null) TOOL_NAMES - ImageTool.MovePhoto else TOOL_NAMES
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceRow(choices = tools, selected = state.tool, onSelect = { onAction(ImageAction.SelectTool(it)) })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.fill,
                onClick = { onAction(ImageAction.ToggleFill) },
                label = { Text(stringResource(Res.string.image_compose_fill)) },
            )
            if (state.tool == ImageTool.Text) {
                TextButton(onClick = onAddText) { Text(stringResource(Res.string.image_compose_add_text)) }
            }
        }
    }
}

@Composable
private fun SwatchRow(selected: Int, onSelect: (Int) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().selectableGroup()) {
        SWATCHES.forEach { swatch ->
            val argb = swatch.argb.toInt()
            val color = Color(argb)
            val name = stringResource(swatch.name)
            Box(
                modifier =
                Modifier.size(48.dp)
                    .selectable(selected = argb == selected, role = Role.RadioButton) { onSelect(argb) }
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(32.dp)
                        .clip(CircleShape)
                        .background(color)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                )
                if (argb == selected) {
                    Icon(
                        imageVector = MeshtasticIcons.Check,
                        contentDescription = null,
                        tint = if (color.luminance() > HALF_LUMINANCE) Color.Black else Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoRow(state: ImageComposeUiState, onAction: (ImageAction) -> Unit, onPickPhoto: () -> Unit) {
    val photo = state.sketch.photo
    Column {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onPickPhoto) { Text(stringResource(Res.string.image_compose_add_photo)) }
            if (photo != null) {
                TextButton(onClick = { onAction(ImageAction.RotatePhoto) }) {
                    Text(stringResource(Res.string.image_compose_rotate))
                }
                TextButton(onClick = { onAction(ImageAction.RemovePhoto) }) {
                    Text(stringResource(Res.string.image_compose_remove_photo))
                }
            }
        }
        if (photo != null) {
            val transform = state.sketch.transform
            // Committed when the thumb is let go, so that a drag is one undo step.
            var zoom by remember(transform) { mutableFloatStateOf(transform.zoom) }
            val label = stringResource(Res.string.image_compose_zoom)
            Text(label, style = MaterialTheme.typography.labelMedium)
            Slider(
                state = rememberHoistedSliderState(zoom, valueRange = 1f..PhotoTransform.MAX_ZOOM),
                onValueChange = { zoom = it },
                modifier = Modifier.semantics { contentDescription = label },
                onValueChangeFinished = {
                    onAction(ImageAction.Transform(transform.moved(photo, 0f, 0f, zoom / transform.zoom)))
                },
            )
        }
    }
}

@Composable
private fun HistoryRow(state: ImageComposeUiState, onAction: (ImageAction) -> Unit, onClear: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        TextButton(onClick = { onAction(ImageAction.Undo) }, enabled = state.canUndo) {
            Text(stringResource(Res.string.image_compose_undo))
        }
        TextButton(onClick = { onAction(ImageAction.Redo) }, enabled = state.canRedo) {
            Text(stringResource(Res.string.image_compose_redo))
        }
        TextButton(onClick = onClear, enabled = !state.sketch.isEmpty) {
            Text(stringResource(Res.string.image_compose_clear))
        }
    }
}
