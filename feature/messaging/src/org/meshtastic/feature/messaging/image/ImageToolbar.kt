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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.VerticalFloatingToolbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_tool_arrow
import org.meshtastic.core.resources.image_compose_tool_ellipse
import org.meshtastic.core.resources.image_compose_tool_line
import org.meshtastic.core.resources.image_compose_tool_pen
import org.meshtastic.core.resources.image_compose_tool_rectangle
import org.meshtastic.core.resources.image_compose_tool_select
import org.meshtastic.core.resources.image_compose_tool_text
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.ArrowTool
import org.meshtastic.core.ui.icon.Edit
import org.meshtastic.core.ui.icon.EllipseTool
import org.meshtastic.core.ui.icon.LineTool
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.RectangleTool
import org.meshtastic.core.ui.icon.SelectPointer
import org.meshtastic.core.ui.icon.TextTool

/** The drawing tools, floating beside the canvas and never over it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ToolBar(
    selected: ImageTool,
    onAction: (ImageAction) -> Unit,
    vertical: Boolean,
    modifier: Modifier = Modifier,
) {
    // A small screen leaves the toolbar less room than the tools take.
    if (vertical) {
        Box(modifier.verticalScroll(rememberScrollState())) {
            VerticalFloatingToolbar(expanded = true) {
                ImageTool.entries.forEach { Tool(it, it == selected, onAction) }
            }
        }
    } else {
        Box(modifier.horizontalScroll(rememberScrollState())) {
            HorizontalFloatingToolbar(expanded = true) {
                ImageTool.entries.forEach { Tool(it, it == selected, onAction) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Tool(tool: ImageTool, chosen: Boolean, onAction: (ImageAction) -> Unit) {
    val (icon, name) = tool.look()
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
        onCheckedChange = { onAction(ImageAction.SelectTool(tool)) },
        shapes = IconButtonDefaults.toggleableShapes(),
        modifier = Modifier.bringIntoViewRequester(inView),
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
}
