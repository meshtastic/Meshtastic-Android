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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.unit.Density
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val INK = 0xFF000000.toInt()

/** A canvas of 320 pixels, so that a pixel is a sketch unit. A scene, because a test node cannot send a stylus. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ImageStylusTest {
    private val actions = mutableListOf<ImageAction>()
    private var taken = false
    private var scene: ImageComposeScene? = null

    @AfterTest fun close() = scene?.close() ?: Unit

    private fun show(state: ImageComposeUiState) {
        val stealing =
            Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (taken) event.changes.forEach { it.consume() }
                    }
                }
            }
        scene =
            ImageComposeScene(320, 320, Density(1f)) {
                AppTheme {
                    Box(stealing.fillMaxSize()) {
                        ImageCanvas(state, { actions += it }, onPickPhoto = {}, Modifier.fillMaxSize())
                    }
                }
            }
                .also { it.render() }
    }

    private fun send(type: PointerEventType, vararg pointers: ComposeScenePointer) {
        checkNotNull(scene).sendPointerEvent(type, pointers.toList())
    }

    private fun palm(pressed: Boolean = true) =
        ComposeScenePointer(PointerId(1), Offset(280f, 300f), pressed, PointerType.Touch)

    private fun pen(id: Long, at: Offset, pressed: Boolean = true, type: PointerType = PointerType.Stylus) =
        ComposeScenePointer(PointerId(id), at, pressed, type)

    @Test
    fun everyStylusStrokeRegistersWhileAPalmRests() {
        show(ImageComposeUiState(maxBytes = 163))
        send(PointerEventType.Press, palm())

        listOf(2L to 40f, 3L to 120f).forEach { (id, y) ->
            send(PointerEventType.Press, palm(), pen(id, Offset(20f, y)))
            send(PointerEventType.Move, palm(), pen(id, Offset(90f, y)))
            send(PointerEventType.Release, palm(), pen(id, Offset(90f, y), pressed = false))
        }
        send(PointerEventType.Release, palm(pressed = false))

        val ends = actions.map { assertIs<SketchItem.Stroke>(assertIs<ImageAction.Add>(it).item).points.last() }
        assertEquals(listOf(Offset(90f, 40f), Offset(90f, 120f)), ends)
    }

    @Test
    fun anEraserGestureTheSystemTakesBackIsCanceled() {
        val line = SketchItem.Line(Offset(20f, 20f), Offset(200f, 20f), INK, WIDTH_THIN, arrow = false)
        show(ImageComposeUiState(maxBytes = 163, sketch = ImageSnapshot(items = listOf(line))))

        send(PointerEventType.Press, pen(2, Offset(60f, 20f), type = PointerType.Eraser))
        taken = true
        send(PointerEventType.Move, pen(2, Offset(90f, 20f), type = PointerType.Eraser))

        assertEquals(listOf(ImageAction.Erase(Offset(60f, 20f)), ImageAction.GestureCancel), actions)
    }
}
