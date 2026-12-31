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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_add_text
import org.meshtastic.core.resources.image_compose_delete
import org.meshtastic.core.resources.image_compose_deselect
import org.meshtastic.core.resources.image_compose_duplicate
import org.meshtastic.core.resources.image_compose_edit_text
import org.meshtastic.core.resources.image_compose_element
import org.meshtastic.core.resources.image_compose_larger
import org.meshtastic.core.resources.image_compose_move_down
import org.meshtastic.core.resources.image_compose_move_left
import org.meshtastic.core.resources.image_compose_move_resize
import org.meshtastic.core.resources.image_compose_move_right
import org.meshtastic.core.resources.image_compose_move_up
import org.meshtastic.core.resources.image_compose_next_element
import org.meshtastic.core.resources.image_compose_place_shape
import org.meshtastic.core.resources.image_compose_previous_element
import org.meshtastic.core.resources.image_compose_smaller
import org.meshtastic.core.resources.image_compose_tool_arrow
import org.meshtastic.core.resources.image_compose_tool_ellipse
import org.meshtastic.core.resources.image_compose_tool_line
import org.meshtastic.core.resources.image_compose_tool_pen
import org.meshtastic.core.resources.image_compose_tool_rectangle
import org.meshtastic.core.resources.image_compose_tool_text
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.Add
import org.meshtastic.core.ui.icon.Copy
import org.meshtastic.core.ui.icon.Delete
import org.meshtastic.core.ui.icon.KeyboardArrowDown
import org.meshtastic.core.ui.icon.KeyboardArrowLeft
import org.meshtastic.core.ui.icon.KeyboardArrowRight
import org.meshtastic.core.ui.icon.KeyboardArrowUp
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.OpenWith
import org.meshtastic.core.ui.icon.Remove
import org.meshtastic.core.ui.icon.SkipNext
import org.meshtastic.core.ui.icon.SkipPrevious
import org.meshtastic.core.ui.icon.TextTool

/** How far the move buttons and arrow keys carry an item, in sketch units. */
internal const val NUDGE = 8f

private const val LARGER = 1.25f
private const val SMALLER = 1 / LARGER

/** One thing to do to the selected item without dragging it. */
private class Adjustment(val name: StringResource, val action: ImageAction)

private val NUDGES =
    listOf(
        Adjustment(Res.string.image_compose_move_left, ImageAction.Nudge(Offset(-NUDGE, 0f))),
        Adjustment(Res.string.image_compose_move_right, ImageAction.Nudge(Offset(NUDGE, 0f))),
        Adjustment(Res.string.image_compose_move_up, ImageAction.Nudge(Offset(0f, -NUDGE))),
        Adjustment(Res.string.image_compose_move_down, ImageAction.Nudge(Offset(0f, NUDGE))),
    )

private val MOVES =
    NUDGES +
        listOf(
            Adjustment(Res.string.image_compose_smaller, ImageAction.Resize(SMALLER)),
            Adjustment(Res.string.image_compose_larger, ImageAction.Resize(LARGER)),
        )

/** What can be done with the selection, so that nothing needs a drag, and the steps through the elements. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SelectionRow(state: ImageComposeUiState, onAction: (ImageAction) -> Unit, modifier: Modifier = Modifier) {
    val count = state.sketch.items.size
    val selected = state.selected
    var adjusting by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        // Which element it is is only spoken, so that the buttons fit one row of a narrow phone.
        val element = selectionDescription(state)
        FlowRow(
            Modifier.semantics {
                if (element != null) {
                    contentDescription = element
                    liveRegion = LiveRegionMode.Polite
                }
            },
        ) {
            if (selected != null) {
                ItemButton(MeshtasticIcons.Delete, Res.string.image_compose_delete) {
                    onAction(ImageAction.Delete(selected))
                }
                if (state.selectedItem() is SketchItem.Label) {
                    ItemButton(MeshtasticIcons.TextTool, Res.string.image_compose_edit_text) {
                        onAction(ImageAction.EditText(selected))
                    }
                }
                ItemButton(MeshtasticIcons.Copy, Res.string.image_compose_duplicate) {
                    onAction(ImageAction.Duplicate)
                }
                FilledIconToggleButton(
                    checked = adjusting,
                    onCheckedChange = { adjusting = it },
                    shapes = IconButtonDefaults.toggleableShapes(),
                ) {
                    LabelTooltipIcon(MeshtasticIcons.OpenWith, stringResource(Res.string.image_compose_move_resize))
                }
            }
            if (state.tool == ImageTool.Select) {
                ItemButton(
                    MeshtasticIcons.SkipPrevious,
                    Res.string.image_compose_previous_element,
                    enabled = count > 0,
                ) {
                    onAction(ImageAction.StepSelection(-1))
                }
                ItemButton(MeshtasticIcons.SkipNext, Res.string.image_compose_next_element, enabled = count > 0) {
                    onAction(ImageAction.StepSelection(1))
                }
            }
        }
        AnimatedVisibility(selected != null && adjusting) {
            LeftToRight {
                FlowRow { MOVES.forEach { ItemButton(it.icon(), it.name) { onAction(it.action) } } }
            }
        }
    }
}

/** Buttons that move a photo that is larger than the image a step each, off where its edge is already in view. */
@Composable
internal fun PanRow(sketch: ImageSnapshot, onAction: (ImageAction) -> Unit) {
    if (NUDGES.none { sketch.panned((it.action as ImageAction.Nudge).by / NUDGE) != null }) return
    LeftToRight {
        FlowRow {
            NUDGES.forEach { nudge ->
                val pan = sketch.panned((nudge.action as ImageAction.Nudge).by / NUDGE)
                ItemButton(nudge.icon(), nudge.name, enabled = pan != null) { pan?.let(onAction) }
            }
        }
    }
}

/** Arrows point the way they move things, so they neither mirror nor swap places. */
@Composable
private fun LeftToRight(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/** The selected element in words: what it is, what tells it from the others, and its number. */
@Composable
internal fun selectionDescription(state: ImageComposeUiState): String? {
    val index = state.selected
    val item = state.selectedItem()
    if (index == null || item == null) return null
    val kind =
        when (item) {
            is SketchItem.Stroke -> Res.string.image_compose_tool_pen

            is SketchItem.Line ->
                if (item.arrow) Res.string.image_compose_tool_arrow else Res.string.image_compose_tool_line

            is SketchItem.Box ->
                if (item.ellipse) Res.string.image_compose_tool_ellipse else Res.string.image_compose_tool_rectangle

            is SketchItem.Label -> Res.string.image_compose_tool_text
        }
    val detail = if (item is SketchItem.Label) item.text else swatchName(item.argb)?.let { stringResource(it) }
    val number = stringResource(Res.string.image_compose_element, index + 1, state.sketch.items.size)
    return listOfNotNull(stringResource(kind), detail, number).joinToString()
}

@Composable
private fun Adjustment.icon(): ImageVector = when (val adjust = action) {
    is ImageAction.Nudge ->
        when {
            adjust.by.x < 0 -> MeshtasticIcons.KeyboardArrowLeft
            adjust.by.x > 0 -> MeshtasticIcons.KeyboardArrowRight
            adjust.by.y < 0 -> MeshtasticIcons.KeyboardArrowUp
            else -> MeshtasticIcons.KeyboardArrowDown
        }

    is ImageAction.Resize -> if (adjust.factor < 1) MeshtasticIcons.Remove else MeshtasticIcons.Add

    else -> MeshtasticIcons.OpenWith
}

@Composable
private fun ItemButton(icon: ImageVector, name: StringResource, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { LabelTooltipIcon(icon, stringResource(name)) }
}

/** The same, offered on the canvas to assistive technology, along with what starts or changes a selection. */
@Composable
internal fun canvasActions(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
): List<CustomAccessibilityAction> {
    val offered =
        when {
            state.typing != null -> emptyList()

            state.photoMode ->
                NUDGES.mapNotNull { nudge ->
                    state.sketch.panned((nudge.action as ImageAction.Nudge).by / NUDGE)?.let {
                        Adjustment(nudge.name, it)
                    }
                }

            else ->
                selectionActions(state) +
                    STEPS.filter { state.sketch.items.isNotEmpty() } +
                    ADD_TEXT +
                    listOf(PLACE_SHAPE).filter { state.tool.isShape }
        }
    return offered.map { adjustment ->
        CustomAccessibilityAction(stringResource(adjustment.name)) {
            onAction(adjustment.action)
            true
        }
    }
}

private val STEPS =
    listOf(
        Adjustment(Res.string.image_compose_next_element, ImageAction.StepSelection(1)),
        Adjustment(Res.string.image_compose_previous_element, ImageAction.StepSelection(-1)),
    )

private val ADD_TEXT = Adjustment(Res.string.image_compose_add_text, AddText)

private val PLACE_SHAPE = Adjustment(Res.string.image_compose_place_shape, ImageAction.PlaceShape)

private fun selectionActions(state: ImageComposeUiState): List<Adjustment> {
    val index = state.selected ?: return emptyList()
    val text = Adjustment(Res.string.image_compose_edit_text, ImageAction.EditText(index))
    return listOf(
        Adjustment(Res.string.image_compose_delete, ImageAction.Delete(index)),
        Adjustment(Res.string.image_compose_duplicate, ImageAction.Duplicate),
        Adjustment(Res.string.image_compose_deselect, ImageAction.Deselect),
    ) + listOf(text).filter { state.selectedItem() is SketchItem.Label } + MOVES
}
