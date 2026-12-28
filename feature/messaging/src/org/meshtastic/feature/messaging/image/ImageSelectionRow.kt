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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_delete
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
import org.meshtastic.core.resources.image_compose_previous_element
import org.meshtastic.core.resources.image_compose_smaller
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.Add
import org.meshtastic.core.ui.icon.Copy
import org.meshtastic.core.ui.icon.Delete
import org.meshtastic.core.ui.icon.ExpandLess
import org.meshtastic.core.ui.icon.ExpandMore
import org.meshtastic.core.ui.icon.KeyboardArrowDown
import org.meshtastic.core.ui.icon.KeyboardArrowLeft
import org.meshtastic.core.ui.icon.KeyboardArrowRight
import org.meshtastic.core.ui.icon.KeyboardArrowUp
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.OpenInFull
import org.meshtastic.core.ui.icon.Remove
import org.meshtastic.core.ui.icon.TextTool

/** How far the move buttons and arrow keys carry an item, in sketch units. */
internal const val NUDGE = 8f

private const val LARGER = 1.25f
private const val SMALLER = 1 / LARGER

/** One thing to do to the selected item without dragging it. */
private class Adjustment(val name: StringResource, val action: ImageAction)

private val MOVES =
    listOf(
        Adjustment(Res.string.image_compose_move_left, ImageAction.Nudge(Offset(-NUDGE, 0f))),
        Adjustment(Res.string.image_compose_move_right, ImageAction.Nudge(Offset(NUDGE, 0f))),
        Adjustment(Res.string.image_compose_move_up, ImageAction.Nudge(Offset(0f, -NUDGE))),
        Adjustment(Res.string.image_compose_move_down, ImageAction.Nudge(Offset(0f, NUDGE))),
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
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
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
                    LabelTooltipIcon(MeshtasticIcons.OpenInFull, stringResource(Res.string.image_compose_move_resize))
                }
            }
            if (state.tool == ImageTool.Select) {
                ItemButton(
                    MeshtasticIcons.ExpandLess,
                    Res.string.image_compose_previous_element,
                    enabled = count > 0,
                ) {
                    onAction(ImageAction.StepSelection(-1))
                }
                ItemButton(MeshtasticIcons.ExpandMore, Res.string.image_compose_next_element, enabled = count > 0) {
                    onAction(ImageAction.StepSelection(1))
                }
            }
            if (selected != null) {
                Text(
                    text = stringResource(Res.string.image_compose_element, selected + 1, count),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (selected != null && adjusting) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MOVES.forEach { ItemButton(it.icon(), it.name) { onAction(it.action) } }
            }
        }
    }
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

    else -> MeshtasticIcons.OpenInFull
}

@Composable
private fun ItemButton(icon: ImageVector, name: StringResource, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { LabelTooltipIcon(icon, stringResource(name)) }
}

/** The same, offered on the canvas to assistive technology. */
@Composable
internal fun selectionActions(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
): List<CustomAccessibilityAction> {
    val index = state.selected ?: return emptyList()
    val common =
        listOf(
            Adjustment(Res.string.image_compose_delete, ImageAction.Delete(index)),
            Adjustment(Res.string.image_compose_duplicate, ImageAction.Duplicate),
        )
    val text =
        listOf(Adjustment(Res.string.image_compose_edit_text, ImageAction.EditText(index))).filter {
            state.selectedItem() is SketchItem.Label
        }
    return (common + text + MOVES).map { adjustment ->
        CustomAccessibilityAction(stringResource(adjustment.name)) {
            onAction(adjustment.action)
            true
        }
    }
}
