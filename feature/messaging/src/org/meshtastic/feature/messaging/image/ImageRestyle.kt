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

import org.meshtastic.kim4.Im4Align

internal fun ImageComposeUiState.withColor(color: Int): ImageComposeUiState =
    copy(argb = color, eyedropping = false).restyled { it.recolored(color) }

internal fun ImageComposeUiState.withTextSize(size: Float): ImageComposeUiState {
    val bounds = selected?.takeIf { typing == null && selectedItem() is SketchItem.Label }?.let(sketch::boundsOf)
    return copy(textSize = size).restyled { item ->
        when {
            item !is SketchItem.Label -> item

            // The canvas lays a typed caption out again, so only the size matters here.
            bounds == null -> item.copy(size = size)

            else -> item.sized(size, bounds, sketch.frame)
        }
    }
}

internal fun ImageComposeUiState.withTextBackground(on: Boolean): ImageComposeUiState =
    copy(textBackground = on, textBackgroundChosen = true).restyled {
        if (it is SketchItem.Label) it.copy(boxArgb = if (on) captionBox(it.argb) else 0) else it
    }

internal fun ImageComposeUiState.withTextAlign(align: Im4Align): ImageComposeUiState =
    copy(textAlign = align).restyled { if (it is SketchItem.Label) it.copy(align = align) else it }

/** Applies [change] to the caption being typed, or else to the selected item. */
internal fun ImageComposeUiState.restyled(change: (SketchItem) -> SketchItem): ImageComposeUiState {
    val open = typing ?: return changeSelected { item, _ -> change(item) }
    return copy(typing = open.copy(draft = change(open.draft) as SketchItem.Label))
}

internal fun ImageComposeUiState.changeSelected(change: (SketchItem, Int) -> SketchItem): ImageComposeUiState {
    val index = selected
    val item = selectedItem()
    if (index == null || item == null) return this
    return copy(sketch = sketch.replacing(index, change(item, index)))
}

internal fun ImageSnapshot.replacing(index: Int, item: SketchItem): ImageSnapshot =
    copy(items = items.mapIndexed { at, old -> if (at == index) item else old })
