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

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.kim4.Im4EncodeOptionsBuilder
import org.meshtastic.kim4.Im4EncodeResult
import org.meshtastic.kim4.Im4Encoder
import org.meshtastic.kim4.Im4Look

/** The photo tab with [group] open, and the look previews the editor would have made by then. */
@Composable
private fun PhotoScreen(group: PhotoGroup, modifier: Modifier = Modifier.height(800.dp)) {
    Screen(
        remember {
            val sketch = ImageSnapshot(photo = gradient())
            val state = encoded(sketch).copy(tab = ImageTab.Photo, photoGroup = group)
            if (group != PhotoGroup.Look) {
                state
            } else {
                val documents =
                    Im4Look.entries.associateWith { look ->
                        val options = Im4EncodeOptionsBuilder(state.maxBytes).apply { look(look) }.build()
                        val result = Im4Encoder.fit(sketch.toSketch(), options)
                        (result as Im4EncodeResult.Encoded).encoding.document
                    }
                state.copy(looks = LookPreviews(sketch.lookSource, documents))
            }
        },
        modifier,
    )
}

// Public without @Preview so that :screenshot-tests can draw them.
@Composable
fun ImageComposePhotoSample() {
    PhotoScreen(PhotoGroup.Look)
}

@Composable
fun ImageComposeCropSample() {
    // Given whatever height is asked for, so that the whole group shows.
    PhotoScreen(PhotoGroup.Crop, Modifier)
}

@Composable
fun ImageComposeAdjustSample() {
    // Given whatever height is asked for, so that the whole group shows.
    PhotoScreen(PhotoGroup.Adjust, Modifier)
}

@Composable
fun ImageComposeCloseSample() {
    AppTheme { CloseImageDialog(canSave = true, onSave = {}, onDiscard = {}, onDismiss = {}) }
}

@PreviewLightDark
@Composable
private fun ImageComposePhotoPreview() {
    ImageComposePhotoSample()
}

@PreviewLightDark
@Composable
private fun ImageComposeCropPreview() {
    ImageComposeCropSample()
}

@PreviewLightDark
@Composable
private fun ImageComposeAdjustPreview() {
    ImageComposeAdjustSample()
}

/** The same question where no drafts are kept. */
@Composable
fun ImageComposeCloseNoDraftSample() {
    AppTheme { CloseImageDialog(canSave = false, onSave = {}, onDiscard = {}, onDismiss = {}) }
}

@PreviewLightDark
@Composable
private fun ImageComposeClosePreview() {
    ImageComposeCloseSample()
}
