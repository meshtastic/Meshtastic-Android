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

import androidx.compose.ui.geometry.Offset

/** How far a duplicate lands from its original. */
private const val DUPLICATE_OFFSET = 16f

/** The state after [action], for every action that is not a gesture, a photo's framing or a step through history. */
internal fun ImageComposeUiState.applied(action: ImageAction): ImageComposeUiState = when (action) {
    is ImageAction.Edit -> edited(action)

    is ImageAction.SelectTab -> copy(tab = action.tab, eyedropping = false, selected = null)

    is ImageAction.SelectPhotoGroup -> copy(photoGroup = action.group, eyedropping = false)

    is ImageAction.SelectTool -> withTool(action.tool)

    is ImageAction.SelectColor -> withColor(action.argb)

    is ImageAction.SelectWidth -> copy(width = action.width).restyled { it.widened(action.width) }

    ImageAction.ToggleFill -> (!shownFill).let { on -> copy(fill = on).restyled { it.withFill(on) } }

    is ImageAction.SelectTextSize -> withTextSize(action.size)

    ImageAction.ToggleTextBackground -> withTextBackground(!shownTextBackground)

    is ImageAction.SelectTextAlign -> withTextAlign(action.align)

    ImageAction.ToggleEyedropper -> copy(eyedropping = !eyedropping)

    is ImageAction.Eyedrop -> eyedropped(action.at)

    is ImageAction.SelectAt -> copy(selected = itemAt(action.at))

    is ImageAction.StepSelection -> steppedSelection(action.step)

    ImageAction.Deselect -> copy(selected = null)

    ImageAction.Duplicate -> duplicated()

    is ImageAction.Nudge -> changeSelected { item, _ -> item.moved(action.by) }

    is ImageAction.Resize ->
        changeSelected { item, index -> item.scaled(action.factor, sketch.boundsOf(index), sketch.frame) }

    is ImageAction.StartTyping -> startedTyping(action.at)

    is ImageAction.EditText -> editing(action.index)

    is ImageAction.Type -> copy(typing = typing?.copy(draft = action.draft))

    ImageAction.FinishTyping -> typed()

    ImageAction.CancelTyping -> copy(typing = null, eyedropping = false)

    ImageAction.PhotoErrorShown -> copy(photoUnreadable = false)

    ImageAction.SendErrorShown -> copy(sendFailed = false)

    ImageAction.SaveErrorShown -> copy(saveFailed = false)

    else -> this
}

internal fun ImageComposeUiState.edited(action: ImageAction.Edit): ImageComposeUiState {
    val next = copy(sketch = action.applyTo(sketch))
    return when (action) {
        // A new shape is ready to be adjusted; a pen stroke is one of many.
        is ImageAction.Add -> next.copy(selected = sketch.items.size.takeIf { action.item !is SketchItem.Stroke })

        is ImageAction.Delete,
        ImageAction.Clear,
        -> next.copy(selected = null)

        else -> next
    }
}

/** The pen always draws, so it never has a selection. */
private fun ImageComposeUiState.withTool(tool: ImageTool): ImageComposeUiState =
    copy(tool = tool, eyedropping = false, selected = selected.takeIf { tool != ImageTool.Pen })

private fun ImageComposeUiState.duplicated(): ImageComposeUiState {
    val item = selectedItem() ?: return this
    val copy = item.moved(Offset(DUPLICATE_OFFSET, DUPLICATE_OFFSET))
    return copy(sketch = sketch.copy(items = sketch.items + copy), selected = sketch.items.size)
}
