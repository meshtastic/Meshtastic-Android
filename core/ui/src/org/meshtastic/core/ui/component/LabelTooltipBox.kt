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
package org.meshtastic.core.ui.component

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Hover and long-press area around a [LabelTooltipIcon]: the container of the icon button it sits in. */
private val ICON_ANCHOR_SIZE = 40.dp

/**
 * A plain tooltip showing [text] on hover or long press of [content], silent to accessibility services.
 *
 * [TooltipBox] makes its anchor a second, unnamed control around [content], so the anchor is hidden, and Android hides
 * everything inside it as well. Put this inside a control, never around one, and name the enclosing node instead.
 *
 * When [hoverOnly] is true, [TooltipBox]'s own pointer handling is disabled so touch long-press reaches the enclosing
 * control, while mouse hover on desktop/web still displays the tooltip.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabelTooltipBox(
    text: String,
    modifier: Modifier = Modifier,
    hoverOnly: Boolean = false,
    content: @Composable () -> Unit,
) {
    if (hoverOnly) {
        val tooltipState = rememberTooltipState()
        val hoverInteractionSource = remember { MutableInteractionSource() }
        val isHovered by hoverInteractionSource.collectIsHoveredAsState()
        LaunchedEffect(isHovered) {
            if (isHovered) {
                tooltipState.show()
            } else {
                tooltipState.dismiss()
            }
        }
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(text) } },
            state = tooltipState,
            enableUserInput = false,
            modifier = modifier.semantics { hideFromAccessibility() },
            content = { Box(modifier = Modifier.hoverable(hoverInteractionSource)) { content() } },
        )
    } else {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(text) } },
            state = rememberTooltipState(),
            modifier = modifier.semantics { hideFromAccessibility() },
            content = content,
        )
    }
}

/** The icon of an icon-only button: [text] is both the button's description and (by default) its tooltip. */
@Composable
fun LabelTooltipIcon(
    imageVector: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    tooltipText: String = text,
    hoverOnly: Boolean = false,
) {
    // Described outside the hidden anchor, so the description merges into the enclosing button.
    Box(modifier = modifier.semantics { contentDescription = text }) {
        LabelTooltipBox(text = tooltipText, hoverOnly = hoverOnly) {
            Box(modifier = Modifier.size(ICON_ANCHOR_SIZE), contentAlignment = Alignment.Center) {
                Icon(imageVector = imageVector, contentDescription = null, modifier = Modifier.size(24.dp), tint = tint)
            }
        }
    }
}
