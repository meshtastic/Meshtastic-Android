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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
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
import org.meshtastic.core.resources.image_compose_tool_arrow
import org.meshtastic.core.resources.image_compose_tool_ellipse
import org.meshtastic.core.resources.image_compose_tool_line
import org.meshtastic.core.resources.image_compose_tool_pen
import org.meshtastic.core.resources.image_compose_tool_rectangle
import org.meshtastic.core.resources.image_compose_tool_select
import org.meshtastic.core.resources.image_compose_tool_text
import org.meshtastic.core.resources.image_compose_width
import org.meshtastic.core.resources.image_compose_width_thick
import org.meshtastic.core.resources.image_compose_width_thin
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.ArrowTool
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.Edit
import org.meshtastic.core.ui.icon.EllipseTool
import org.meshtastic.core.ui.icon.Eyedropper
import org.meshtastic.core.ui.icon.FillColor
import org.meshtastic.core.ui.icon.LineTool
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.RectangleTool
import org.meshtastic.core.ui.icon.SelectPointer
import org.meshtastic.core.ui.icon.TextTool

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

/** The tools, the colors, and what the selected tool can change. */
@Composable
internal fun DrawPanel(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onAddText: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ToolRow(state.tool, onAction)
        SwatchRow(state, onAction)
        when (state.tool) {
            ImageTool.Select -> SelectionRow(state, onAction)

            ImageTool.Text ->
                TextButton(onClick = onAddText) { Text(stringResource(Res.string.image_compose_add_text)) }

            else -> StrokeRow(state, onAction)
        }
    }
}

@Composable
private fun ToolRow(selected: ImageTool, onAction: (ImageAction) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()) {
        ImageTool.entries.forEach { tool ->
            val (icon, name) = tool.look()
            val shape = MaterialTheme.shapes.medium
            val chosen = tool == selected
            // A filled, outlined box marks the selection by shape as well as color.
            val mark =
                if (chosen) {
                    Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
                        .border(2.dp, MaterialTheme.colorScheme.onSecondaryContainer, shape)
                } else {
                    Modifier
                }
            val inView = remember { BringIntoViewRequester() }
            // A short, wide screen leaves the row narrower than the tools, and the open one must not be cut off.
            LaunchedEffect(chosen) {
                if (chosen) {
                    withFrameNanos {}
                    inView.bringIntoView()
                }
            }
            Box(
                modifier =
                Modifier.bringIntoViewRequester(inView).size(48.dp).clip(shape).then(mark).selectable(
                    selected = chosen,
                    role = Role.RadioButton,
                ) {
                    onAction(ImageAction.SelectTool(tool))
                },
                contentAlignment = Alignment.Center,
            ) {
                LabelTooltipIcon(icon, stringResource(name))
            }
        }
    }
}

@Composable
private fun ImageTool.look(): Pair<ImageVector, StringResource> = when (this) {
    ImageTool.Select -> MeshtasticIcons.SelectPointer to Res.string.image_compose_tool_select
    ImageTool.Pen -> MeshtasticIcons.Edit to Res.string.image_compose_tool_pen
    ImageTool.Line -> MeshtasticIcons.LineTool to Res.string.image_compose_tool_line
    ImageTool.Arrow -> MeshtasticIcons.ArrowTool to Res.string.image_compose_tool_arrow
    ImageTool.Rectangle -> MeshtasticIcons.RectangleTool to Res.string.image_compose_tool_rectangle
    ImageTool.Ellipse -> MeshtasticIcons.EllipseTool to Res.string.image_compose_tool_ellipse
    ImageTool.Text -> MeshtasticIcons.TextTool to Res.string.image_compose_tool_text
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
                Swatch(argb, stringResource(Res.string.image_compose_picked_color), state.argb == argb) {
                    onAction(ImageAction.SelectColor(argb))
                }
            }
        }
        SWATCHES.forEach { swatch ->
            val argb = swatch.argb.toInt()
            Swatch(argb, stringResource(swatch.name), state.argb == argb) { onAction(ImageAction.SelectColor(argb)) }
        }
    }
}

@Composable
private fun Eyedropper(active: Boolean, onClick: () -> Unit) {
    val mark =
        if (active) {
            Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
                .border(2.dp, MaterialTheme.colorScheme.onSecondaryContainer, CircleShape)
        } else {
            Modifier
        }
    Box(
        modifier =
        Modifier.size(48.dp).clip(CircleShape).then(mark).selectable(active, role = Role.Button) { onClick() },
        contentAlignment = Alignment.Center,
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

/** Line width, and Fill for the tools that close a shape. */
@Composable
private fun StrokeRow(state: ImageComposeUiState, onAction: (ImageAction) -> Unit) {
    val width = stringResource(Res.string.image_compose_width)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChoiceRow(
            choices = LINE_WIDTHS,
            selected = state.width,
            onSelect = { onAction(ImageAction.SelectWidth(it)) },
            modifier = Modifier.semantics { contentDescription = width },
        )
        if (state.tool != ImageTool.Line && state.tool != ImageTool.Arrow) {
            FilterChip(
                selected = state.fill,
                onClick = { onAction(ImageAction.ToggleFill) },
                label = { Text(stringResource(Res.string.image_compose_fill)) },
                leadingIcon = { Icon(MeshtasticIcons.FillColor, contentDescription = null, Modifier.size(18.dp)) },
            )
        }
    }
}
