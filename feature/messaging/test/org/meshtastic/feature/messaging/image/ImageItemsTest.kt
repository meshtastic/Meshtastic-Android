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
import org.meshtastic.kim4.Im4Align
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val INK = 0xFF000000.toInt()

class ImageItemsTest {
    private val frame = Size(320f, 320f)

    private fun box(end: Offset) =
        SketchItem.Box(Offset(100f, 100f), end, INK, WIDTH_MEDIUM, ellipse = false, fill = false)

    private val label = SketchItem.Label("hi", Offset(40f, 40f), 36f, INK, 0, 60f, Im4Align.Left)
    private val labelBounds = Rect(40f, 40f, 100f, 82f)

    @Test
    fun aLargeItemIsHeldByAHandleItsBodyOrNotAtAll() {
        val bounds = Rect(40f, 40f, 240f, 240f)
        val handles = box(Offset(200f, 200f)).handles(bounds)

        assertEquals(Grab.Handle(2), grab(Offset(210f, 190f), handles, bounds, reach = 24f))
        assertEquals(Grab.Body, grab(Offset(150f, 130f), handles, bounds, reach = 24f))
        assertEquals(Grab.Nothing, grab(Offset(290f, 290f), handles, bounds, reach = 24f))
    }

    @Test
    fun anItemSmallerThanTheReachStillMovesByItsMiddle() {
        val small = box(Offset(116f, 116f))
        val bounds = Rect(100f, 100f, 116f, 116f)

        assertEquals(Grab.Body, grab(Offset(108f, 108f), small.handles(bounds), bounds, reach = 24f))
        assertEquals(Grab.Handle(0), grab(Offset(99f, 99f), small.handles(bounds), bounds, reach = 24f))
    }

    @Test
    fun aCornerDraggedPastItsOppositeStopsEightUnitsFromIt() {
        val resized = box(Offset(200f, 200f)).resized(2, Offset(20f, 150f), Rect.Zero, frame) as SketchItem.Box

        assertEquals(Offset(100f, 100f), resized.start)
        assertEquals(Offset(108f, 150f), resized.end)
    }

    @Test
    fun aLineEndCannotComeWithinEightUnitsOfTheOther() {
        val line = SketchItem.Line(Offset(100f, 100f), Offset(200f, 100f), INK, WIDTH_MEDIUM, arrow = true)

        val resized = line.resized(1, Offset(101f, 100f), Rect.Zero, frame) as SketchItem.Line
        val shrunk = line.scaled(0.01f, Rect.Zero, frame) as SketchItem.Line

        assertEquals(Offset(108f, 100f), resized.end)
        assertEquals(8f, shrunk.end.x - shrunk.start.x, absoluteTolerance = 0.01f)
    }

    @Test
    fun aStrokeScalesEvenlyAboutTheOppositeCorner() {
        val stroke = SketchItem.Stroke(listOf(Offset(10f, 10f), Offset(50f, 30f)), INK, WIDTH_MEDIUM, fill = false)

        // Corner 2 is the bottom right, so dragging it to twice the diagonal doubles both axes about (10, 10).
        val resized = stroke.resized(2, Offset(90f, 50f), Rect.Zero, frame) as SketchItem.Stroke

        assertEquals(listOf(Offset(10f, 10f), Offset(90f, 50f)), resized.points)
    }

    @Test
    fun aCaptionResizesItsFontWithinTwelveToSeventyTwoAndItsBoxFollows() {
        val grown = label.resized(0, Offset(900f, 900f), labelBounds, frame) as SketchItem.Label
        val shrunk = label.resized(0, Offset(41f, 41f), labelBounds, frame) as SketchItem.Label

        assertEquals(72f, grown.size)
        assertEquals(120f, grown.boxWidth)
        assertEquals(12f, shrunk.size)
        assertEquals(20f, shrunk.boxWidth)
    }

    @Test
    fun aCaptionIsPlacedInsideTheImage() {
        val draft = label.copy(align = Im4Align.Center)

        val placed = placeCaption(draft, Offset(315f, 310f), lineWidth = 100f, frame) { 50f }

        assertTrue(abs(placed.at.x + placed.boxWidth - 320f) < 0.01f, "right edge ${placed.at.x + placed.boxWidth}")
        assertEquals(270f, placed.at.y)
    }

    @Test
    fun resettingTheCropKeepsTheShape() {
        val cropped =
            ImageSnapshot(shape = ImageShape.Portrait, quarterTurns = 1, transform = PhotoTransform(zoom = 2f))

        assertEquals(ImageSnapshot(shape = ImageShape.Portrait), ImageAction.ResetCrop.applyTo(cropped))
    }

    @Test
    fun aDragSnapsALineToADiagonalAndShiftSquaresABox() {
        val line = snapEnd(Offset(100f, 100f), Offset(200f, 196f), true, false, frame, reach = 6f)
        val square = snapEnd(Offset(100f, 100f), Offset(200f, 130f), false, true, frame, reach = 6f)

        assertTrue(abs(line.point.x - line.point.y) < 0.01f, "end ${line.point}")
        assertEquals(Offset(200f, 200f), square.point)
    }

    @Test
    fun aShapePlacedWithoutADragIsTheLastShapeUsedAndStaysSelected() {
        val state =
            ImageComposeUiState(maxBytes = 163)
                .applied(ImageAction.SelectTool(ImageTool.Ellipse))
                .applied(ImageAction.SelectTool(ImageTool.Select))
                .applied(ImageAction.PlaceShape)

        assertTrue(assertIs<SketchItem.Box>(state.sketch.items.single()).ellipse)
        assertEquals(0, state.selected)
    }

    @Test
    fun aCaptionOverAPhotoStartsWithABackgroundUntilTheUserTurnsItOff() {
        val photo = ArgbPhoto(1, 1, intArrayOf(INK))
        val opened = ImageComposeUiState(maxBytes = 163, sketch = ImageSnapshot(photo = photo))

        val first = opened.applied(ImageAction.SelectTool(ImageTool.Text))
        val refused = first.applied(ImageAction.ToggleTextBackground).applied(ImageAction.CancelTyping)
        val second = refused.applied(ImageAction.SelectTool(ImageTool.Text))

        assertTrue(checkNotNull(first.typing).draft.boxArgb != 0)
        assertEquals(0, checkNotNull(second.typing).draft.boxArgb)
    }
}
