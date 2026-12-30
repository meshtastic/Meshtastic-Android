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

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4EncodeResult
import org.meshtastic.kim4.Im4Encoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val INK = 0xFF000000.toInt()
private const val BLUE = 0xFF0000FF.toInt()

@OptIn(ExperimentalTestApi::class)
class ImageCanvasDrawingTest {
    private val box =
        SketchItem.Box(Offset(60f, 60f), Offset(180f, 180f), INK, WIDTH_THIN, ellipse = false, fill = true)

    private fun ComposeUiTest.show(state: ImageComposeUiState, direction: LayoutDirection = LayoutDirection.Ltr) =
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalLayoutDirection provides direction) {
                AppTheme { ImageCanvas(state, onAction = {}, Modifier.size(320.dp)) }
            }
        }

    @Test
    fun aNewShapeStaysInSightUntilItIsEncoded() = runComposeUiTest {
        show(
            ImageComposeUiState(
                maxBytes = 163,
                sketch = ImageSnapshot(items = listOf(box)),
                encode = EncodeState.Working(preview = null),
            ),
        )

        val pixels = onNodeWithContentDescription("Image preview").captureToImage().toPixelMap()
        assertEquals(Color.Black, pixels[120, 120])
        assertEquals(Color.White, pixels[250, 250])
    }

    @Test
    fun aPhotoThatDoesNotFitStaysInSightUnderTheDrawing() = runComposeUiTest {
        val photo = ArgbPhoto(4, 4, IntArray(16) { BLUE })
        show(
            ImageComposeUiState(
                maxBytes = 163,
                sketch = ImageSnapshot(items = listOf(box), photo = photo),
                encode = EncodeState.TooBig(closest = null),
            ),
        )

        val pixels = onNodeWithContentDescription("Image preview").captureToImage().toPixelMap()
        assertEquals(Color.Black, pixels[120, 120])
        assertEquals(Color.Blue, pixels[250, 250])
    }

    @Test
    fun aNewImageIsWhiteBeforeAnythingIsDrawn() = runComposeUiTest {
        show(ImageComposeUiState(maxBytes = 163))

        val pixels = onNodeWithContentDescription("Image preview").captureToImage().toPixelMap()
        assertEquals(Color.White, pixels[20, 20])
    }

    @Test
    fun aMovedShapeOverAPhotoIsNotLeftBehindWhileItIsEncodedAgain() = runComposeUiTest {
        val before = ImageSnapshot(items = listOf(box), photo = ArgbPhoto(4, 4, IntArray(16) { BLUE }))
        val encoding = assertIs<Im4EncodeResult.Encoded>(Im4Encoder.fit(before.toSketch(), 163)).encoding
        var state by
            mutableStateOf(
                ImageComposeUiState(maxBytes = 163, sketch = before, encode = EncodeState.Fits(encoding, true)),
            )
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                AppTheme { ImageCanvas(state, onAction = {}, Modifier.size(320.dp)) }
            }
        }
        waitForIdle()

        val after = before.copy(items = listOf(box.moved(Offset(100f, 100f))))
        state = state.copy(sketch = after, encode = EncodeState.Working(encoding))

        val pixels = onNodeWithContentDescription("Image preview").captureToImage().toPixelMap()
        assertEquals(Color.Blue, pixels[70, 70])
        assertEquals(Color.Black, pixels[220, 220])
    }

    @Test
    fun aCaptionIsTypedWhereItWillBeDrawnInARightToLeftLanguage() = runComposeUiTest {
        val draft = SketchItem.Label("Hi", Offset(200f, 100f), TEXT_MEDIUM, INK, 0, 80f, Im4Align.Left)
        val typing = Typing(index = null, anchor = draft.at, draft = draft)
        show(ImageComposeUiState(maxBytes = 163, typing = typing), LayoutDirection.Rtl)

        assertEquals(200f, onNodeWithContentDescription("Text").fetchSemanticsNode().boundsInRoot.left)
    }
}
