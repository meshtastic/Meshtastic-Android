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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4EncodeOptionsBuilder
import org.meshtastic.kim4.Im4EncodeResult
import org.meshtastic.kim4.Im4Encoder
import org.meshtastic.kim4.Im4Look

private const val PREVIEW_BYTES = 163
private const val PREVIEW_PHOTO_SIDE = 64
private const val OPAQUE_BLUE = 0xFF000080.toInt()
private const val GRADIENT_STEP = 4
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val PREVIEW_LABELS = 30
private const val PREVIEW_LABEL_SIZE = 10f
private const val RED = 0xFFDD2222.toInt()
private const val BLUE = 0xFF2255DD.toInt()

private val DRAWING =
    listOf(
        SketchItem.Box(Offset(40f, 40f), Offset(200f, 150f), BLUE, WIDTH_MEDIUM, ellipse = false, fill = false),
        SketchItem.Box(Offset(180f, 160f), Offset(280f, 260f), RED, WIDTH_MEDIUM, ellipse = true, fill = true),
        SketchItem.Line(Offset(60f, 280f), Offset(180f, 180f), RED, WIDTH_MEDIUM, arrow = true),
    )

private fun gradient(): ArgbPhoto = ArgbPhoto(
    PREVIEW_PHOTO_SIDE,
    PREVIEW_PHOTO_SIDE,
    IntArray(PREVIEW_PHOTO_SIDE * PREVIEW_PHOTO_SIDE) { index ->
        val x = index % PREVIEW_PHOTO_SIDE
        val y = index / PREVIEW_PHOTO_SIDE
        OPAQUE_BLUE or (x * GRADIENT_STEP shl RED_SHIFT) or (y * GRADIENT_STEP shl GREEN_SHIFT)
    },
)

/** The screen as it is once [sketch] has been encoded to the end. */
private fun encoded(sketch: ImageSnapshot, look: Im4Look = Im4Look.Auto): ImageComposeUiState {
    val options = Im4EncodeOptionsBuilder(PREVIEW_BYTES).apply { look(look) }.build()
    val encode =
        when (val result = Im4Encoder.fit(sketch.toSketch(), options)) {
            is Im4EncodeResult.Encoded ->
                EncodeState.Fits(result.encoding, listOf(result.encoding) + result.alternatives, refined = true)

            is Im4EncodeResult.TooBig -> EncodeState.TooBig(result.closest, last = null)

            is Im4EncodeResult.Pending -> EncodeState.Empty
        }
    return ImageComposeUiState(maxBytes = PREVIEW_BYTES, sketch = sketch, encode = encode, canUndo = true)
}

@Composable
private fun Screen(state: ImageComposeUiState, modifier: Modifier = Modifier.height(800.dp)) {
    AppTheme {
        ImageComposeContent(
            state = state,
            onAction = {},
            onPickPhoto = {},
            onSend = {},
            onClose = {},
            modifier = modifier,
        )
    }
}

// Public without @Preview so that :screenshot-tests can draw them.
@Composable
fun ImageComposeEmptySample() {
    Screen(ImageComposeUiState(maxBytes = PREVIEW_BYTES))
}

@Composable
fun ImageComposeDrawingSample() {
    Screen(remember { encoded(ImageSnapshot(items = DRAWING)) })
}

@Composable
fun ImageComposePhotoSample() {
    Screen(remember { encoded(ImageSnapshot(photo = gradient()), Im4Look.Photo).copy(tab = ImageTab.Photo) })
}

@Composable
fun ImageComposeSelectedSample() {
    Screen(remember { encoded(ImageSnapshot(items = DRAWING)).copy(tool = ImageTool.Select, selected = 1) })
}

@Composable
fun ImageComposeTooBigSample() {
    val labels =
        List(PREVIEW_LABELS) {
            val at = Offset(0f, it * PREVIEW_LABEL_SIZE)
            SketchItem.Label("Checkpoint $it", at, PREVIEW_LABEL_SIZE, RED, 0, SKETCH_SIDE, Im4Align.Left)
        }
    Screen(remember { encoded(ImageSnapshot(items = labels)) })
}

/** The drawing on a window wide enough to set the controls beside the canvas. */
@Composable
fun ImageComposeWideSample() {
    Screen(remember { encoded(ImageSnapshot(items = DRAWING, shape = ImageShape.Landscape)) }, Modifier)
}

@PreviewLightDark
@Composable
private fun ImageComposeEmptyPreview() {
    ImageComposeEmptySample()
}

@PreviewLightDark
@Composable
private fun ImageComposeDrawingPreview() {
    ImageComposeDrawingSample()
}

@PreviewLightDark
@Composable
private fun ImageComposePhotoPreview() {
    ImageComposePhotoSample()
}

@PreviewLightDark
@Composable
private fun ImageComposeSelectedPreview() {
    ImageComposeSelectedSample()
}

@PreviewLightDark
@Composable
private fun ImageComposeTooBigPreview() {
    ImageComposeTooBigSample()
}

@Preview(widthDp = 960, heightDp = 600)
@Composable
private fun ImageComposeWidePreview() {
    ImageComposeWideSample()
}
