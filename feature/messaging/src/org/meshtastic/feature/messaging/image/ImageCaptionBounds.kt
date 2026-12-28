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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.meshtastic.kim4.Im4Text
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Close enough to any font's line height to count the lines of a caption from its height. */
private const val ROUGH_LINE_HEIGHT = 1.2f

/**
 * Where the encoded image draws the caption at [index]. The encoder rounds it to its own cells and may raise it, so
 * this is not quite where the sketch has it. Null for anything else, and while the encoding is not of this sketch.
 */
internal fun ImageComposeUiState.encodedCaptionBounds(index: Int): Rect? {
    val label = sketch.items.getOrNull(index) as? SketchItem.Label
    val document = (encode as? EncodeState.Fits)?.encoding?.document
    if (label == null || document == null) return null
    val texts = document.figures.filterIsInstance<Im4Text>()
    val labels = sketch.items.filterIsInstance<SketchItem.Label>()
    // Captions are encoded in order. Should one be missing, there is no telling which is which.
    val text = texts.takeIf { it.size == labels.size }?.get(sketch.items.take(index).count { it is SketchItem.Label })
    return text?.let {
        val scale = sketch.shape.width / document.width
        val lines = (label.height / (label.size * ROUGH_LINE_HEIGHT)).roundToInt().coerceAtLeast(1)
        val height = lines * ceil(it.fontSize * LINE_HEIGHT)
        Rect(Offset(it.x, it.y) * scale, Size(it.boxWidth, height) * scale)
    }
}
