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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview

/** A phone on its side, with the tools and properties beside the canvas. */
@Composable
fun ImageComposeLandscapeSample() {
    Screen(remember { encoded(ImageSnapshot(items = DRAWING)) }, Modifier)
}

/** A caption typed on a phone on its side, at the height the keyboard leaves. */
@Composable
fun ImageComposeLandscapeTypingSample() {
    Screen(
        remember {
            val typing = Typing(index = null, anchor = CAPTION.at, draft = CAPTION)
            encoded(ImageSnapshot(items = DRAWING)).copy(tool = ImageTool.Text, typing = typing)
        },
        Modifier,
    )
}

@Preview(widthDp = 834, heightDp = 387)
@Composable
private fun ImageComposeLandscapePreview() {
    ImageComposeLandscapeSample()
}

@Preview(widthDp = 914, heightDp = 128)
@Composable
private fun ImageComposeLandscapeTypingPreview() {
    ImageComposeLandscapeTypingSample()
}
