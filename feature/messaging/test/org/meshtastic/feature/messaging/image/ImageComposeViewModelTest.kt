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
import androidx.compose.ui.input.key.Key
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4EncodeOptions
import org.meshtastic.kim4.Im4EncodeOptionsBuilder
import org.meshtastic.kim4.Im4EncodeSession
import org.meshtastic.kim4.Im4Encoder
import org.meshtastic.kim4.Im4Look
import org.meshtastic.kim4.Im4Sketch
import org.meshtastic.kim4.Im4Text
import org.meshtastic.kim4.im4Sketch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DIRECT = "0!abcd1234"
private const val CHANNEL = "0^all"
private const val OVERFLOWING_TEXTS = 200
private const val BLACK = 0xFF000000.toInt()
private const val RED = 0xFFDD2222.toInt()
private const val DEBOUNCE_MARGIN = 200L
private const val DRAG_EVENTS = 3

class ImageComposeViewModelTest : ImageComposeViewModelFixture() {
    private val offered = mutableListOf<Int>()

    // Sessions only come from the real encoder, so these sketches decide what a result is.
    private val small = im4Sketch(SKETCH_SIDE, SKETCH_SIDE) { dot(10f, 10f, BLACK, 10f) }
    private val overflowing =
        im4Sketch(SKETCH_SIDE, SKETCH_SIDE) {
            repeat(OVERFLOWING_TEXTS) { text("Checkpoint number $it", 0f, it.toFloat(), 24f, BLACK) }
        }

    @Test
    fun undoRestoresThePhotoAndTheStrokes() = run {
        val viewModel = viewModel()
        val photo = ArgbPhoto(2, 2, IntArray(4) { BLACK })
        viewModel.add(dot(10f))
        viewModel.setPhoto(photo)
        viewModel.onAction(ImageAction.RemovePhoto)

        viewModel.onAction(ImageAction.Undo)
        assertEquals(photo, viewModel.state.value.sketch.photo)
        assertEquals(listOf<SketchItem>(dot(10f)), viewModel.state.value.sketch.items)

        viewModel.onAction(ImageAction.Undo)
        assertNull(viewModel.state.value.sketch.photo)
        assertEquals(listOf<SketchItem>(dot(10f)), viewModel.state.value.sketch.items)
    }

    @Test
    fun redoIsDroppedByANewEdit() = run {
        val viewModel = viewModel()
        viewModel.add(dot(10f))
        viewModel.onAction(ImageAction.Undo)
        viewModel.add(dot(20f))

        viewModel.onAction(ImageAction.Redo)

        assertEquals(listOf<SketchItem>(dot(20f)), viewModel.state.value.sketch.items)
        assertFalse(viewModel.state.value.canRedo)
    }

    @Test
    fun aTooBigResultDisablesSend() = run {
        val viewModel =
            viewModel(
                encoder = { sketch, options ->
                    Im4Encoder.start(if (sketch.elementCount == 1) small else overflowing, options)
                },
            )
        viewModel.add(dot(10f))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.canSend)

        viewModel.add(dot(20f))
        advanceUntilIdle()

        assertIs<EncodeState.TooBig>(viewModel.state.value.encode)
        assertFalse(viewModel.state.value.canSend)
        viewModel.send()
        advanceUntilIdle()
        assertEquals(0, sent.size)
    }

    @Test
    fun aStaleEncodeIsDropped() = run {
        lateinit var viewModel: ImageComposeViewModel
        var starts = 0
        viewModel =
            viewModel(
                encoder = { _, options ->
                    // The user draws again while the first encode is still in a step.
                    if (starts++ == 0) viewModel.add(dot(20f))
                    Im4Encoder.start(small, options)
                },
            )
        viewModel.add(dot(10f))

        testScheduler.advanceTimeBy(DEBOUNCE_MARGIN)
        runCurrent()

        assertIs<EncodeState.Working>(viewModel.state.value.encode)
        advanceUntilIdle()
        assertIs<EncodeState.Fits>(viewModel.state.value.encode)
    }

    @Test
    fun aDirectMessageReplyGets212Bytes() = run {
        val viewModel = viewModel(DIRECT, replyId = 7, encoder = recordingBudget())
        viewModel.add(dot(10f))
        advanceUntilIdle()

        assertEquals(212, viewModel.state.value.maxBytes)
        assertEquals(listOf(212), offered)
    }

    @Test
    fun aChannelGets163() = run {
        val viewModel = viewModel(CHANNEL, encoder = recordingBudget())
        viewModel.add(dot(10f))
        advanceUntilIdle()

        assertEquals(163, viewModel.state.value.maxBytes)
        assertEquals(listOf(163), offered)
        assertNotNull(viewModel.state.value.encode.preview)
    }

    @Test
    fun movingAnElementIsOneUndoStep() = run {
        val viewModel = viewModel()
        viewModel.add(dot(10f))
        viewModel.onAction(ImageAction.SelectAt(Offset(10f, 10f)))

        repeat(DRAG_EVENTS) { viewModel.onAction(ImageAction.Drag(Offset(20f, 0f))) }
        viewModel.onAction(ImageAction.GestureEnd)

        val moved = dot(10f).moved(Offset(DRAG_EVENTS * 20f, 0f))
        assertEquals(listOf(moved), viewModel.state.value.sketch.items)
        viewModel.onAction(ImageAction.Undo)
        assertEquals(listOf<SketchItem>(dot(10f)), viewModel.state.value.sketch.items)
    }

    @Test
    fun anOvertakenSessionIsCanceled() = run {
        lateinit var viewModel: ImageComposeViewModel
        val sessions = mutableListOf<Im4EncodeSession>()
        viewModel =
            viewModel(
                encoder = { sketch, options ->
                    if (sessions.isEmpty()) viewModel.add(dot(20f))
                    Im4Encoder.start(sketch, options).also { sessions += it }
                },
            )
        viewModel.add(dot(10f))
        advanceUntilIdle()

        assertTrue(sessions.first().isFinished)
        assertFalse(sessions.first().isRefined)
    }

    @Test
    fun aSliderDragIsOneUndoStep() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.setPhoto(ArgbPhoto(2, 2, IntArray(4) { BLACK }))

        listOf(0.1f, 0.2f, 0.3f).forEach {
            viewModel.onAction(ImageAction.Slide(ImageAction.Adjust(PhotoAdjust(brightness = it))))
        }
        viewModel.onAction(ImageAction.GestureEnd)
        viewModel.onAction(ImageAction.Undo)

        assertEquals(PhotoAdjust(), viewModel.state.value.sketch.adjust)
    }

    @Test
    fun undoHistoryKeepsThreePhotos() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        val photos = List(5) { ArgbPhoto(2, 2, IntArray(4) { BLACK }) }
        photos.forEach { viewModel.setPhoto(it) }

        val restored = buildList {
            while (viewModel.state.value.canUndo) {
                viewModel.onAction(ImageAction.Undo)
                add(viewModel.state.value.sketch.photo)
            }
        }

        assertEquals(listOf<ArgbPhoto?>(photos[3], photos[2], photos[1]), restored)
    }

    @Test
    fun aFailedSendKeepsTheImage() = run {
        val viewModel = viewModel()
        sendFails = true
        viewModel.add(dot(10f))
        advanceUntilIdle()

        viewModel.send()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.sent)
        assertTrue(state.sendFailed)
        assertTrue(state.canSend)
        assertEquals(listOf<SketchItem>(dot(10f)), state.sketch.items)
    }

    @Test
    fun aSlippedFingerDrawsNoShape() {
        val state = ImageComposeUiState(maxBytes = 163, tool = ImageTool.Line)

        assertNull(gestureItem(state, listOf(Offset(10f, 10f), Offset(13f, 10f))))
        assertNotNull(gestureItem(state, listOf(Offset(10f, 10f), Offset(14f, 10f))))
    }

    /** For tests of the editor's state, where encoding a photo would only take time. */
    private fun drawingOnly() = SketchEncoder { _, options -> Im4Encoder.start(small, options) }

    @Test
    fun aNewShapeIsSelectedAndAPenStrokeIsNot() = run {
        val viewModel = viewModel(encoder = drawingOnly())

        viewModel.add(square())
        assertEquals(0, viewModel.state.value.selected)

        viewModel.add(dot(10f))
        assertNull(viewModel.state.value.selected)
    }

    @Test
    fun restylingTheSelectionIsOneUndoStep() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(square())

        viewModel.onAction(ImageAction.SelectColor(RED))
        assertEquals(RED, viewModel.state.value.sketch.items.single().argb)
        assertEquals(RED, viewModel.state.value.argb)
        viewModel.onAction(ImageAction.Undo)

        assertEquals(listOf<SketchItem>(square()), viewModel.state.value.sketch.items)
    }

    @Test
    fun aCanceledGestureChangesNothing() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(square())

        viewModel.onAction(ImageAction.Drag(Offset(20f, 0f)))
        viewModel.onAction(ImageAction.GestureCancel)
        viewModel.onAction(ImageAction.Undo)

        // The only step left was adding the square.
        assertEquals(emptyList(), viewModel.state.value.sketch.items)
        assertFalse(viewModel.state.value.canUndo)
    }

    @Test
    fun aPinchIsMeasuredFromWhereItBegan() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(square())

        listOf(1.5f, 2f).forEach { viewModel.onAction(ImageAction.Pinch(it)) }
        viewModel.onAction(ImageAction.GestureEnd)

        val pinched = viewModel.state.value.sketch.items.single() as SketchItem.Box
        assertEquals(Offset(0f, 0f), pinched.start)
        assertEquals(Offset(200f, 200f), pinched.end)
    }

    @Test
    fun aTypedCaptionIsAddedAndSelectedAndEmptyTextAddsNothing() = run {
        val viewModel = viewModel(encoder = drawingOnly())

        viewModel.onAction(ImageAction.StartTyping(Offset(16f, 16f)))
        viewModel.onAction(ImageAction.FinishTyping)
        assertEquals(emptyList(), viewModel.state.value.sketch.items)
        assertFalse(viewModel.state.value.canUndo)

        viewModel.onAction(ImageAction.StartTyping(Offset(16f, 16f)))
        viewModel.type("hi ")
        viewModel.onAction(ImageAction.FinishTyping)

        assertEquals("hi", (viewModel.state.value.sketch.items.single() as SketchItem.Label).text)
        assertEquals(0, viewModel.state.value.selected)
    }

    @Test
    fun emptyingAnEditedCaptionDeletesItAndCancelKeepsIt() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(caption())

        viewModel.onAction(ImageAction.EditText(0))
        viewModel.type("")
        viewModel.onAction(ImageAction.CancelTyping)
        assertEquals(listOf<SketchItem>(caption()), viewModel.state.value.sketch.items)

        viewModel.onAction(ImageAction.EditText(0))
        viewModel.type("")
        viewModel.onAction(ImageAction.FinishTyping)
        assertEquals(emptyList(), viewModel.state.value.sketch.items)
    }

    @Test
    fun closingAnUnchangedCaptionRecordsNothing() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(caption())

        viewModel.onAction(ImageAction.EditText(0))
        // Another measurement of the same text places its box a little differently.
        val draft = checkNotNull(viewModel.state.value.typing).draft
        viewModel.onAction(ImageAction.Type(draft.copy(boxWidth = draft.boxWidth + 1f)))
        viewModel.onAction(ImageAction.FinishTyping)
        viewModel.onAction(ImageAction.Undo)

        assertEquals(emptyList(), viewModel.state.value.sketch.items)
    }

    @Test
    fun anyOtherActionFinishesTheCaption() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.onAction(ImageAction.StartTyping(Offset(16f, 16f)))
        viewModel.type("hi")

        viewModel.onAction(ImageAction.SelectTool(ImageTool.Photo))

        assertNull(viewModel.state.value.typing)
        assertEquals(1, viewModel.state.value.sketch.items.size)
    }

    @Test
    fun shortcutsAreSilentWhileTyping() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(square())
        val selected = viewModel.state.value
        assertEquals(ImageAction.Delete(0), selected.shortcut(Key.Backspace, command = false, shift = false))

        viewModel.onAction(ImageAction.StartTyping(Offset(16f, 16f)))

        assertNull(viewModel.state.value.shortcut(Key.Z, command = true, shift = false))
    }

    @Test
    fun sendFinishesAnOpenCaptionAndSendsOnceItFits() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(dot(10f))
        advanceUntilIdle()
        viewModel.onAction(ImageAction.StartTyping(Offset(16f, 16f)))
        viewModel.type("hi")

        viewModel.send()

        assertNull(viewModel.state.value.typing)
        assertTrue(viewModel.state.value.sendQueued)
        assertEquals(0, sent.size)
        advanceUntilIdle()
        assertEquals(1, sent.size)
        assertTrue(viewModel.state.value.sent)
    }

    @Test
    fun anEditDropsAQueuedSend() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(dot(10f))
        viewModel.send()

        viewModel.add(dot(20f))
        advanceUntilIdle()

        assertFalse(viewModel.state.value.sendQueued)
        assertEquals(0, sent.size)
    }

    @Test
    fun anEditRestartsTheLastSessionUnlessTheLookChanges() = run {
        var started = 0
        var restarted = 0
        val encoder =
            object : SketchEncoder {
                override fun start(sketch: Im4Sketch, options: Im4EncodeOptions): Im4EncodeSession {
                    started++
                    return Im4Encoder.start(small, options)
                }

                override fun restart(
                    previous: Im4EncodeSession,
                    sketch: Im4Sketch,
                    options: Im4EncodeOptions,
                ): Im4EncodeSession {
                    restarted++
                    return Im4Encoder.start(small, options)
                }
            }
        val viewModel = viewModel(encoder = encoder)

        viewModel.add(dot(10f))
        advanceUntilIdle()
        viewModel.add(dot(20f))
        advanceUntilIdle()
        assertEquals(1 to 1, started to restarted)

        viewModel.onAction(ImageAction.SetLook(Im4Look.LineArt))
        advanceUntilIdle()
        assertEquals(2 to 1, started to restarted)
    }

    @Test
    fun theNextEditorStartsWithTheLastBrushButNeverOnText() = run {
        val first = viewModel(encoder = drawingOnly())
        first.onAction(ImageAction.SelectTool(ImageTool.Arrow))
        first.onAction(ImageAction.SelectColor(RED))
        first.onAction(ImageAction.SelectWidth(WIDTH_THICK))
        advanceUntilIdle()
        first.onAction(ImageAction.SelectTool(ImageTool.Text))
        first.onAction(ImageAction.CancelTyping)
        advanceUntilIdle()

        val next = viewModel(encoder = drawingOnly()).state.value

        assertEquals(ImageTool.Arrow, next.tool)
        assertEquals(ImageTool.Arrow, next.shapeTool)
        assertEquals(RED, next.argb)
        assertEquals(WIDTH_THICK, next.width)
    }

    @Test
    fun undoWhileTypingTakesBackOnlyTheTyping() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(dot(10f))
        viewModel.onAction(ImageAction.StartTyping(Offset(16f, 16f)))
        viewModel.type("hi")

        viewModel.onAction(ImageAction.Undo)

        assertNull(viewModel.state.value.typing)
        assertEquals(listOf<SketchItem>(dot(10f)), viewModel.state.value.sketch.items)

        viewModel.onAction(ImageAction.Redo)
        assertEquals("hi", (viewModel.state.value.sketch.items.last() as SketchItem.Label).text)
    }

    @Test
    fun undoOfAnEmptyCaptionLeavesTheDrawing() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(dot(10f))
        viewModel.onAction(ImageAction.StartTyping(Offset(16f, 16f)))

        viewModel.onAction(ImageAction.Undo)

        assertNull(viewModel.state.value.typing)
        assertEquals(listOf<SketchItem>(dot(10f)), viewModel.state.value.sketch.items)
    }

    @Test
    fun aPhotoIsPannedByStepsUntilItsEdge() {
        val photo = ArgbPhoto(4, 4, IntArray(16) { BLACK })
        val whole = ImageSnapshot(photo = photo)
        assertNull(whole.panned(Offset(1f, 0f)))

        val zoomed = whole.copy(transform = PhotoTransform(zoom = 2f))
        val moved = assertNotNull(zoomed.panned(Offset(1f, 0f))).transform
        // Moving the photo right brings what is left of it into view.
        assertEquals(0.45f, moved.centerX, 0.001f)
        assertEquals(0.5f, moved.centerY, 0.001f)
        assertNull(whole.copy(transform = PhotoTransform(2f, 0.25f, 0.5f)).panned(Offset(1f, 0f)))
    }

    @Test
    fun oneEraserGestureIsOneUndoStepAndACanceledOneRestores() = run {
        val viewModel = viewModel(encoder = drawingOnly())
        viewModel.add(dot(10f))
        viewModel.add(dot(100f))
        val both = viewModel.state.value.sketch.items
        fun erase() = listOf(10f, 100f).forEach { viewModel.onAction(ImageAction.Erase(Offset(it, it))) }

        erase()
        viewModel.onAction(ImageAction.GestureCancel)
        assertEquals(both, viewModel.state.value.sketch.items)

        erase()
        viewModel.onAction(ImageAction.GestureEnd)
        assertEquals(emptyList(), viewModel.state.value.sketch.items)
        viewModel.onAction(ImageAction.Undo)
        assertEquals(both, viewModel.state.value.sketch.items)
    }

    @Test
    fun aCaptionIsFramedWhereTheEncodedImageDrawsIt() = run {
        val viewModel = viewModel()
        viewModel.add(SketchItem.Label("Hi", Offset(41f, 103f), TEXT_MEDIUM, BLACK, RED, 190f, Im4Align.Left))
        advanceUntilIdle()

        val state = viewModel.state.value
        val document = assertIs<EncodeState.Fits>(state.encode).encoding.document
        val text = document.figures.filterIsInstance<Im4Text>().single()
        val scale = SKETCH_SIDE / document.width
        // One line, as tall as kim4 lays it out in whatever font.
        val height = text.layout { 0f }.boxHeight
        val drawn = Rect(Offset(text.x, text.y) * scale, Size(text.boxWidth, height) * scale)

        assertEquals(drawn, state.boundsOf(0))
        assertEquals(0, state.itemAt(Offset(drawn.center.x, drawn.bottom + SELECT_SLOP - 0.1f)))
        assertNull(state.itemAt(Offset(drawn.center.x, drawn.bottom + SELECT_SLOP + 0.1f)))
    }

    private fun square() = SketchItem.Box(
        Offset(50f, 50f),
        Offset(150f, 150f),
        BLACK,
        WIDTH_MEDIUM,
        ellipse = false,
        fill = false,
    )

    private fun caption() = SketchItem.Label("old", Offset(20f, 20f), TEXT_MEDIUM, BLACK, 0, 70f, Im4Align.Left)

    private fun ImageComposeViewModel.type(text: String) =
        onAction(ImageAction.Type(checkNotNull(state.value.typing).draft.copy(text = text)))

    private fun recordingBudget() = SketchEncoder { sketch: Im4Sketch, options: Im4EncodeOptions ->
        offered += options.maxBytes
        Im4Encoder.start(sketch, Im4EncodeOptionsBuilder(options.maxBytes).build())
    }
}
