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

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_clear
import org.meshtastic.core.resources.image_compose_close
import org.meshtastic.core.resources.image_compose_more
import org.meshtastic.core.resources.image_compose_place_shape
import org.meshtastic.core.resources.image_compose_redo
import org.meshtastic.core.resources.image_compose_send
import org.meshtastic.core.resources.image_compose_tool_arrow
import org.meshtastic.core.resources.image_compose_tool_ellipse
import org.meshtastic.core.resources.image_compose_tool_line
import org.meshtastic.core.resources.image_compose_tool_pen
import org.meshtastic.core.resources.image_compose_tool_photo
import org.meshtastic.core.resources.image_compose_tool_rectangle
import org.meshtastic.core.resources.image_compose_tool_select
import org.meshtastic.core.resources.image_compose_tool_shape
import org.meshtastic.core.resources.image_compose_tool_text
import org.meshtastic.core.resources.image_compose_undo
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.AddPhotoAlternate
import org.meshtastic.core.ui.icon.ArrowTool
import org.meshtastic.core.ui.icon.ClearAll
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.Edit
import org.meshtastic.core.ui.icon.EllipseTool
import org.meshtastic.core.ui.icon.LineTool
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.More
import org.meshtastic.core.ui.icon.RectangleTool
import org.meshtastic.core.ui.icon.Redo
import org.meshtastic.core.ui.icon.SelectPointer
import org.meshtastic.core.ui.icon.TextTool
import org.meshtastic.core.ui.icon.Undo

/** The toolbar in thumb reach, with Send beside it. */
@Composable
internal fun EditorBar(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolBar(state.tool, onAction, Modifier.weight(1f), shape = state.shapeTool)
        SendButton(state.canSend, onSend)
    }
}

@Composable
internal fun SendButton(enabled: Boolean, onSend: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onSend,
        modifier = modifier,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        Text(stringResource(Res.string.image_compose_send))
    }
}

/** Select, Pen, Shape, Text and Photo. Shape opens the [shape] used last. */
@Composable
internal fun ToolBar(
    selected: ImageTool,
    onAction: (ImageAction) -> Unit,
    modifier: Modifier = Modifier,
    shape: ImageTool = ImageTool.Rectangle,
) {
    // Large text or a narrow window leaves less room than the tools take.
    Row(modifier.horizontalScroll(rememberScrollState()).selectableGroup()) {
        listOf(ImageTool.Select, ImageTool.Pen, shape, ImageTool.Text, ImageTool.Photo).forEach { tool ->
            val look = tool.look()
            val name = if (tool.isShape) Res.string.image_compose_tool_shape else look.second
            ToolButton(look.first, name, chosen = tool == selected || (tool.isShape && selected.isShape)) {
                onAction(ImageAction.SelectTool(tool))
            }
        }
    }
}

/** The four kinds of shape, and placing one without a drag. */
@Composable
internal fun ShapeRow(selected: ImageTool, onAction: (ImageAction) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(modifier, itemVerticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.selectableGroup()) {
            ImageTool.entries
                .filter { it.isShape }
                .forEach { tool ->
                    val (icon, name) = tool.look()
                    ToolButton(icon, name, chosen = tool == selected) { onAction(ImageAction.SelectTool(tool)) }
                }
        }
        FilledTonalButton(onClick = { onAction(ImageAction.PlaceShape) }) {
            Text(stringResource(Res.string.image_compose_place_shape))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ToolButton(icon: ImageVector, name: StringResource, chosen: Boolean, onClick: () -> Unit) {
    val inView = remember { BringIntoViewRequester() }
    // The open tool must not be cut off.
    LaunchedEffect(chosen) {
        if (chosen) {
            withFrameNanos {}
            inView.bringIntoView()
        }
    }
    FilledIconToggleButton(
        checked = chosen,
        onCheckedChange = { onClick() },
        shapes = IconButtonDefaults.toggleableShapes(),
        modifier = Modifier.bringIntoViewRequester(inView).semantics { role = Role.RadioButton },
    ) {
        LabelTooltipIcon(icon, stringResource(name))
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
    ImageTool.Photo -> MeshtasticIcons.AddPhotoAlternate to Res.string.image_compose_tool_photo
}

/** Under the canvas: leaving, how full the image is, and what takes a step back. */
@Composable
internal fun MeterRow(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onClose: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) {
            LabelTooltipIcon(MeshtasticIcons.Close, stringResource(Res.string.image_compose_close))
        }
        ByteMeter(state, Modifier.weight(1f).padding(horizontal = 4.dp))
        IconButton(onClick = { onAction(ImageAction.Undo) }, enabled = state.canUndo) {
            LabelTooltipIcon(MeshtasticIcons.Undo, stringResource(Res.string.image_compose_undo))
        }
        IconButton(onClick = { onAction(ImageAction.Redo) }, enabled = state.canRedo) {
            LabelTooltipIcon(MeshtasticIcons.Redo, stringResource(Res.string.image_compose_redo))
        }
        MoreMenu(canClear = !state.sketch.isEmpty, onClear)
    }
}

@Composable
private fun MoreMenu(canClear: Boolean, onClear: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            LabelTooltipIcon(MeshtasticIcons.More, stringResource(Res.string.image_compose_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.image_compose_clear)) },
                leadingIcon = { Icon(MeshtasticIcons.ClearAll, contentDescription = null) },
                enabled = canClear,
                onClick = {
                    open = false
                    onClear()
                },
            )
        }
    }
}
