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
import org.meshtastic.kim4.Im4Raster

/** How far a duplicate lands from its original. */
private const val DUPLICATE_OFFSET = 16f

/** Half the side of a shape placed without a drag. */
private const val PLACED_HALF = 60f

/** The state after [action], for every action that is not a gesture, a photo's framing or a step through history. */
internal fun ImageComposeUiState.applied(action: ImageAction): ImageComposeUiState = when (action) {
    is ImageAction.Edit -> edited(action)

    is ImageAction.SelectPhotoGroup -> copy(photoGroup = action.group, eyedropping = false)

    is ImageAction.SelectTool -> withTool(action.tool)

    is ImageAction.SelectColor -> withColor(action.argb)

    is ImageAction.SelectWidth -> copy(width = action.width).restyled { it.widened(action.width) }

    ImageAction.ToggleFill -> (!shownFill).let { on -> copy(fill = on).restyled { it.withFill(on) } }

    is ImageAction.SelectTextSize -> withTextSize(action.size)

    ImageAction.ToggleTextBackground -> withTextBackground(!shownTextBackground)

    ImageAction.PlaceShape -> edited(ImageAction.Add(centeredShape()))

    is ImageAction.ShowGuides -> copy(guides = action.guides)

    is ImageAction.SelectTextAlign -> withTextAlign(action.align)

    ImageAction.ToggleEyedropper -> copy(eyedropping = !eyedropping)

    is ImageAction.Eyedrop -> eyedroppedCell(action.at)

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

        is ImageAction.Straighten -> next.copy(selected = next.sketch.items.lastIndex)

        is ImageAction.Delete,
        ImageAction.Clear,
        -> next.copy(selected = null)

        else -> next
    }
}

/** Only Select keeps the selection. Text with nothing being typed starts a caption at once. */
private fun ImageComposeUiState.withTool(tool: ImageTool): ImageComposeUiState {
    val next =
        copy(
            tool = tool,
            shapeTool = if (tool.isShape) tool else shapeTool,
            eyedropping = false,
            selected = selected.takeIf { tool == ImageTool.Select },
        )
    if (tool != ImageTool.Text || typing != null) return next
    return next.startedTyping(Offset(TEXT_INSET, sketch.shape.height / 2))
}

private fun ImageComposeUiState.centeredShape(): SketchItem {
    val kind = tool.takeIf { it.isShape } ?: shapeTool
    val center = Offset(sketch.shape.width / 2, sketch.shape.height / 2)
    val half = Offset(PLACED_HALF, PLACED_HALF)
    return when (kind) {
        ImageTool.Line,
        ImageTool.Arrow,
        -> {
            val reach = Offset(PLACED_HALF, 0f)
            SketchItem.Line(center - reach, center + reach, argb, width, kind == ImageTool.Arrow)
        }

        else -> SketchItem.Box(center - half, center + half, argb, width, kind == ImageTool.Ellipse, fill)
    }
}

/** Takes the color of the cell on screen under [at], or else of the source photo. */
private fun ImageComposeUiState.eyedroppedCell(at: Offset): ImageComposeUiState {
    val document = encode.preview?.document?.takeUnless { showSource } ?: return eyedropped(at)
    val column = (at.x * document.width / sketch.shape.width).toInt().coerceIn(0, document.width - 1)
    val row = (at.y * document.height / sketch.shape.height).toInt().coerceIn(0, document.height - 1)
    val color =
        document.figures.filterIsInstance<Im4Raster>().asReversed().firstNotNullOfOrNull { raster ->
            raster.argb(column - raster.x, row - raster.y).takeIf { it != 0 }
        }
    return if (color == null) eyedropped(at) else copy(picked = color).withColor(color)
}

private fun ImageComposeUiState.duplicated(): ImageComposeUiState {
    val item = selectedItem() ?: return this
    val copy = item.moved(Offset(DUPLICATE_OFFSET, DUPLICATE_OFFSET))
    return copy(sketch = sketch.copy(items = sketch.items + copy), selected = sketch.items.size)
}
