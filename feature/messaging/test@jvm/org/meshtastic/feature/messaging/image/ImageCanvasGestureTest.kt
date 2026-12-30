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
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.kim4.Im4Align
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val INK = 0xFF000000.toInt()

/** A canvas 320 pixels wide, so that a pixel is a sketch unit. */
@OptIn(ExperimentalTestApi::class)
class ImageCanvasGestureTest {
    private val actions = mutableListOf<ImageAction>()
    private val box =
        SketchItem.Box(Offset(60f, 60f), Offset(180f, 180f), INK, WIDTH_THIN, ellipse = false, fill = false)

    /** Whether something above the canvas takes the gesture back, as the system does with a palm. */
    private var taken = false

    private val stealing =
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (taken) event.changes.forEach { it.consume() }
                }
            }
        }

    private fun state(tool: ImageTool = ImageTool.Rectangle, selected: Int? = null) = ImageComposeUiState(
        maxBytes = 163,
        sketch = ImageSnapshot(items = listOf(box)),
        tool = tool,
        selected = selected,
    )

    private fun ComposeUiTest.touch(state: ImageComposeUiState, gesture: TouchInjectionScope.() -> Unit) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                AppTheme {
                    Box(stealing) { ImageCanvas(state, { actions += it }, Modifier.size(320.dp)) }
                }
            }
        }
        more(gesture)
    }

    /** Events are delivered when a block ends, so what happens between two of them needs two blocks. */
    private fun ComposeUiTest.more(gesture: TouchInjectionScope.() -> Unit) {
        onNodeWithContentDescription("Image preview").performTouchInput(gesture)
        waitForIdle()
    }

    private fun TouchInjectionScope.drag(from: Offset, to: Offset) {
        down(from)
        moveTo(to)
        up()
    }

    @Test
    fun aDragFromAHandleResizes() = runComposeUiTest {
        touch(state(selected = 0)) { drag(Offset(180f, 180f), Offset(250f, 240f)) }

        assertEquals(listOf(ImageAction.DragHandle(2, Offset(250f, 240f)), ImageAction.GestureEnd), actions)
    }

    @Test
    fun aDragFromTheSelectionsOutlineMovesItWithADrawingTool() = runComposeUiTest {
        touch(state(selected = 0)) { drag(Offset(60f, 110f), Offset(80f, 140f)) }

        assertEquals(listOf(ImageAction.Drag(Offset(20f, 30f)), ImageAction.GestureEnd), actions)
    }

    @Test
    fun aDragInsideTheSelectionsBoxDrawsANewShape() = runComposeUiTest {
        touch(state(selected = 0)) { drag(Offset(100f, 100f), Offset(140f, 130f)) }

        assertEquals(ImageAction.Deselect, actions.first())
        assertEquals(Offset(100f, 100f), assertIs<SketchItem.Box>(assertIs<ImageAction.Add>(actions.last()).item).start)
    }

    @Test
    fun aMoveNearTheCenterSnapsToItAndShowsTheGuide() = runComposeUiTest {
        touch(state(tool = ImageTool.Select, selected = 0)) { drag(Offset(120f, 110f), Offset(157f, 110f)) }

        val expected =
            listOf(
                ImageAction.ShowGuides(listOf(SnapGuide(vertical = true, at = 160f))),
                ImageAction.Drag(Offset(40f, 0f)),
                ImageAction.ShowGuides(emptyList()),
                ImageAction.GestureEnd,
            )
        assertEquals(expected, actions)
    }

    @Test
    fun aPenStrokeHeldStillBecomesALineThatUndoCanTakeBack() = runComposeUiTest {
        touch(state(tool = ImageTool.Pen)) {
            down(Offset(20f, 250f))
            moveTo(Offset(120f, 250f))
            moveTo(Offset(220f, 250f))
        }
        mainClock.advanceTimeBy(600)
        more { up() }

        assertIs<SketchItem.Stroke>(assertIs<ImageAction.Add>(actions.first()).item)
        assertIs<SketchItem.Line>(assertIs<ImageAction.Straighten>(actions.last()).item)
    }

    @Test
    fun aDragElsewhereDeselectsAndDraws() = runComposeUiTest {
        touch(state(selected = 0)) { drag(Offset(220f, 220f), Offset(300f, 300f)) }

        assertEquals(ImageAction.Deselect, actions.first())
        val drawn = assertIs<SketchItem.Box>(assertIs<ImageAction.Add>(actions.last()).item)
        assertEquals(Offset(300f, 300f), drawn.end)
    }

    @Test
    fun aTapOnEmptyCanvasOnlyDeselects() = runComposeUiTest {
        touch(state(selected = 0)) { click(Offset(260f, 260f)) }

        assertEquals(listOf<ImageAction>(ImageAction.Deselect), actions)
    }

    @Test
    fun oneTapWithTheTextToolStartsACaptionEvenWithASelection() = runComposeUiTest {
        touch(state(tool = ImageTool.Text, selected = 0)) { click(Offset(260f, 260f)) }

        assertEquals(listOf<ImageAction>(ImageAction.StartTyping(Offset(260f, 260f))), actions)
    }

    @Test
    fun theTextToolOpensAnyCaptionItTaps() = runComposeUiTest {
        val caption = SketchItem.Label("Hi", Offset(200f, 200f), TEXT_MEDIUM, INK, 0, 80f, Im4Align.Left)
        val drawn = state(tool = ImageTool.Text, selected = 0)
        touch(drawn.copy(sketch = ImageSnapshot(items = listOf(box, caption)))) { click(Offset(230f, 220f)) }

        assertEquals(listOf<ImageAction>(ImageAction.EditText(1)), actions)
    }

    @Test
    fun aCanceledMoveIsPutBack() = runComposeUiTest {
        touch(state(tool = ImageTool.Select, selected = 0)) {
            down(Offset(120f, 110f))
            moveTo(Offset(150f, 150f))
        }
        taken = true
        more { up() }

        assertEquals(ImageAction.GestureCancel, actions.last())
    }

    @Test
    fun aCanceledStrokeLeavesNothing() = runComposeUiTest {
        touch(state(tool = ImageTool.Pen)) {
            down(Offset(20f, 20f))
            moveTo(Offset(100f, 100f))
        }
        taken = true
        more { up() }

        assertEquals(emptyList<ImageAction>(), actions)
    }

    @Test
    fun aSecondFingerDropsTheUnfinishedStroke() = runComposeUiTest {
        touch(state(tool = ImageTool.Pen)) {
            down(0, Offset(20f, 20f))
            moveTo(0, Offset(100f, 100f))
            down(1, Offset(200f, 200f))
            up(0)
            up(1)
        }

        assertEquals(emptyList<ImageAction>(), actions)
    }

    @Test
    fun aSecondFingerDoesNotTurnAMoveIntoAPinch() = runComposeUiTest {
        touch(state(tool = ImageTool.Select, selected = 0)) {
            down(0, Offset(120f, 110f))
            moveTo(0, Offset(140f, 140f))
            down(1, Offset(280f, 280f))
            moveTo(1, Offset(300f, 300f))
            up(1)
            up(0)
        }

        assertEquals(listOf(ImageAction.Drag(Offset(20f, 30f)), ImageAction.GestureEnd), actions)
    }

    @Test
    fun twoFingersScaleTheSelection() = runComposeUiTest {
        touch(state(selected = 0)) {
            down(0, Offset(100f, 120f))
            down(1, Offset(140f, 120f))
            moveTo(0, Offset(80f, 120f))
            moveTo(1, Offset(160f, 120f))
            up(0)
            up(1)
        }

        val last = actions.filterIsInstance<ImageAction.Pinch>().last()
        assertTrue(last.factor > 1.5f, "factor ${last.factor}")
        assertEquals(ImageAction.GestureEnd, actions.last())
    }
}
