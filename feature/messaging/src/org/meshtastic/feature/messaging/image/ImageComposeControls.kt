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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.done
import org.meshtastic.core.resources.image_compose_add_text
import org.meshtastic.core.resources.image_compose_color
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
import org.meshtastic.core.resources.image_compose_eyedropper
import org.meshtastic.core.resources.image_compose_fill
import org.meshtastic.core.resources.image_compose_picked_color
import org.meshtastic.core.resources.image_compose_size_medium
import org.meshtastic.core.resources.image_compose_text_background
import org.meshtastic.core.resources.image_compose_width
import org.meshtastic.core.resources.image_compose_width_thick
import org.meshtastic.core.resources.image_compose_width_thin
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.Eyedropper
import org.meshtastic.core.ui.icon.FillColor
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

private val LINE_WIDTHS =
    mapOf(
        WIDTH_THIN to Res.string.image_compose_width_thin,
        WIDTH_MEDIUM to Res.string.image_compose_size_medium,
        WIDTH_THICK to Res.string.image_compose_width_thick,
    )

/** The colors, and what can be changed about the selection or, with none, about what the tool draws next. */
@Composable
internal fun DrawPanel(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onAddText: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // First, so that it stays in reach above the keyboard.
        if (state.typing != null) {
            Button(onClick = { onAction(ImageAction.FinishTyping) }) { Text(stringResource(Res.string.done)) }
        }
        SwatchRow(state, onAction)
        StyleControls(state, onAction)
        if (state.typing == null) {
            if (state.tool == ImageTool.Text && state.selected == null) {
                Button(onClick = onAddText) { Text(stringResource(Res.string.image_compose_add_text)) }
            }
            if (state.selected != null || state.tool == ImageTool.Select) SelectionRow(state, onAction)
        }
    }
}

@Composable
private fun StyleControls(state: ImageComposeUiState, onAction: (ImageAction) -> Unit) {
    val item = state.styledItem
    when {
        item is SketchItem.Label || (item == null && state.tool == ImageTool.Text) -> CaptionRows(state, onAction)

        item != null -> StrokeRow(state, fills = item.filled != null, onAction)

        state.tool != ImageTool.Select ->
            StrokeRow(state, fills = state.tool != ImageTool.Line && state.tool != ImageTool.Arrow, onAction)
    }
}

@Composable
private fun SwatchRow(state: ImageComposeUiState, onAction: (ImageAction) -> Unit) {
    val group = stringResource(Res.string.image_compose_color)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().semantics {
            contentDescription = group
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.sketch.photo != null) {
            Eyedropper(state.eyedropping) { onAction(ImageAction.ToggleEyedropper) }
            state.picked?.let { argb ->
                Swatch(argb, stringResource(Res.string.image_compose_picked_color), state.shownArgb == argb) {
                    onAction(ImageAction.SelectColor(argb))
                }
            }
        }
        SWATCHES.forEach { swatch ->
            val argb = swatch.argb.toInt()
            Swatch(argb, stringResource(swatch.name), state.shownArgb == argb) {
                onAction(ImageAction.SelectColor(argb))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Eyedropper(active: Boolean, onClick: () -> Unit) {
    FilledIconToggleButton(
        checked = active,
        onCheckedChange = { onClick() },
        shapes = IconButtonDefaults.toggleableShapes(),
    ) {
        LabelTooltipIcon(MeshtasticIcons.Eyedropper, stringResource(Res.string.image_compose_eyedropper))
    }
}

@Composable
private fun Swatch(argb: Int, name: String, selected: Boolean, onClick: () -> Unit) {
    val color = Color(argb)
    Box(
        modifier =
        Modifier.size(48.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).semantics {
            contentDescription = name
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(32.dp)
                .clip(CircleShape)
                .background(color)
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        )
        if (selected) {
            Icon(
                imageVector = MeshtasticIcons.Check,
                contentDescription = null,
                tint = if (color.luminance() > HALF_LUMINANCE) Color.Black else Color.White,
            )
        }
    }
}

/** Line width, and Fill for what closes a shape. */
@Composable
private fun StrokeRow(state: ImageComposeUiState, fills: Boolean, onAction: (ImageAction) -> Unit) {
    val width = stringResource(Res.string.image_compose_width)
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        SegmentedChoice(
            choices = LINE_WIDTHS,
            selected = state.shownWidth,
            onSelect = { onAction(ImageAction.SelectWidth(it)) },
            modifier = Modifier.semantics { contentDescription = width },
        )
        if (fills) {
            Toggle(state.shownFill, Res.string.image_compose_fill, MeshtasticIcons.FillColor) {
                onAction(ImageAction.ToggleFill)
            }
        }
    }
}

/** Size, background and alignment of a caption. */
@Composable
private fun CaptionRows(state: ImageComposeUiState, onAction: (ImageAction) -> Unit, modifier: Modifier = Modifier) =
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            SegmentedChoice(TEXT_SIZES, state.shownTextSize, { onAction(ImageAction.SelectTextSize(it)) })
            Toggle(state.shownTextBackground, Res.string.image_compose_text_background, MeshtasticIcons.FillColor) {
                onAction(ImageAction.ToggleTextBackground)
            }
        }
        SegmentedChoice(
            choices = ALIGNMENTS,
            selected = state.shownTextAlign,
            onSelect = { onAction(ImageAction.SelectTextAlign(it)) },
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        )
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Toggle(checked: Boolean, name: StringResource, icon: ImageVector, onClick: () -> Unit) {
    ToggleButton(checked = checked, onCheckedChange = { onClick() }) {
        Icon(icon, contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(name))
    }
}
