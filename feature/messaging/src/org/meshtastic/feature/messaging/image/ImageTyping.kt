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

internal const val TEXT_INSET = 16f

/** Starts a caption without a tap on the canvas. */
internal val AddText = ImageAction.StartTyping(Offset(TEXT_INSET, TEXT_INSET))

internal fun ImageComposeUiState.startedTyping(at: Offset): ImageComposeUiState {
    val box = if (newCaptionBackground) captionBox(argb) else 0
    val draft = SketchItem.Label("", at, textSize, argb, box, textSize, textAlign)
    return copy(typing = Typing(index = null, anchor = at, draft = draft), selected = null, eyedropping = false)
}

internal fun ImageComposeUiState.editing(index: Int): ImageComposeUiState {
    val label = sketch.items.getOrNull(index) as? SketchItem.Label ?: return this
    val anchor = Offset(label.at.x + label.boxWidth * label.align.anchor, label.at.y)
    return copy(typing = Typing(index, anchor, label), selected = index, eyedropping = false)
}

internal fun ImageComposeUiState.typed(): ImageComposeUiState {
    val open = typing ?: return this
    val closed = copy(typing = null, eyedropping = false)
    val label = open.draft.copy(text = open.draft.text.trim())
    val index = open.index
    return when {
        index == null -> if (label.text.isEmpty()) closed else closed.edited(ImageAction.Add(label))

        label.text.isEmpty() -> closed.edited(ImageAction.Delete(index))

        // Opening and closing a caption must not move it, whatever this device measures.
        label.looksLike(sketch.items[index]) -> closed

        else -> closed.copy(sketch = sketch.replacing(index, label), selected = index)
    }
}

private fun SketchItem.Label.looksLike(other: SketchItem): Boolean =
    other is SketchItem.Label && copy(at = other.at, boxWidth = other.boxWidth, height = other.height) == other
