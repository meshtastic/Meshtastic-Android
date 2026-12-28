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

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.dp

/** A line or shape shorter than this, in sketch units, is a slipped finger. */
private const val MIN_SHAPE = 4f

/** How far from a handle a finger still takes it: half the touch target. */
private val HANDLE_REACH = 24.dp

/** What the canvas gestures read and report. */
internal class CanvasInput(
    val state: () -> ImageComposeUiState,
    val onAction: (ImageAction) -> Unit,
    /** The item under the finger, not yet part of the sketch. */
    val onLive: (SketchItem?) -> Unit,
    /** Whether the selected item is being moved or resized. */
    val onMoving: (Boolean) -> Unit,
)

/** Selects, moves, resizes and draws, in sketch units. */
internal suspend fun PointerInputScope.compose(shape: ImageShape, input: CanvasInput) {
    awaitPointerEventScope {
        var takingOver: PointerInputChange? = null
        while (true) takingOver = follow(takingOver ?: awaitNextDown(), shape, input)
    }
}

/**
 * The next pointer to follow: a finger landing alone, or a stylus landing at any time. Waiting for every pointer to
 * lift, as awaitEachGesture does, would lose every stroke after the first while a palm rests.
 */
private suspend fun AwaitPointerEventScope.awaitNextDown(): PointerInputChange {
    while (true) {
        val event = awaitPointerEvent()
        val down =
            event.changes.firstOrNull { change ->
                change.changedToDown() && (change.isStylus || event.changes.count { it.pressed } == 1)
            }
        if (down != null) return down
    }
}

private val PointerInputChange.isStylus: Boolean
    get() = type == PointerType.Stylus || type == PointerType.Eraser

/** Follows [down] until it lifts. Returns the stylus that took over from a finger, if one did. */
private suspend fun AwaitPointerEventScope.follow(
    down: PointerInputChange,
    shape: ImageShape,
    input: CanvasInput,
): PointerInputChange? {
    down.consume()
    val scale = shape.width / size.width
    val gesture = CanvasGesture(input, down, scale, HANDLE_REACH.toPx() * scale)
    // A canceled gesture may end this coroutine instead of sending an event, as a restart of the input does.
    try {
        return track(down, gesture)
    } finally {
        gesture.abandonUnlessDone()
    }
}

private suspend fun AwaitPointerEventScope.track(
    down: PointerInputChange,
    gesture: CanvasGesture,
): PointerInputChange? {
    do {
        val event = awaitPointerEvent()
        val stylus = event.stylusTakingOver(down)
        val change = event.changes.firstOrNull { it.id == down.id }
        // A gesture the system takes back arrives already consumed. A palm taken back leaves a stylus stroke alone.
        val taken = if (down.isStylus) change?.isConsumed == true else event.changes.any { it.isConsumed }
        if (stylus != null || taken) {
            gesture.abandon()
            return stylus
        }
        if (down.type == PointerType.Touch && event.changes.count { it.pressed } > 1) gesture.secondFinger()
        if (gesture.pinching) {
            gesture.pinch(event.calculateZoom())
        } else if (change != null) {
            gesture.moveTo(change.position, change.positionChanged(), viewConfiguration.touchSlop)
        }
        event.changes.forEach { it.consume() }
    } while (if (gesture.pinching) event.changes.any { it.pressed } else change?.pressed == true)
    gesture.release()
    return null
}

/** A stylus landing while a finger is down. While a stylus is down, fingers are not followed. */
private fun PointerEvent.stylusTakingOver(down: PointerInputChange): PointerInputChange? =
    changes.firstOrNull { it.isStylus && it.changedToDown() }?.takeIf { down.type == PointerType.Touch }

private sealed interface Mode {
    /** It may yet turn out to be a tap. */
    data object Undecided : Mode

    data class Resize(val handle: Int, val from: Offset) : Mode

    data object Move : Mode

    data object Pinch : Mode

    data object Draw : Mode

    data object Erase : Mode

    /** Nothing more comes of it. */
    data object Spent : Mode
}

private class CanvasGesture(
    private val input: CanvasInput,
    down: PointerInputChange,
    private val scale: Float,
    reach: Float,
) {
    private val origin = down.position
    private val start = origin * scale
    private val opened = input.state()
    private val grab = opened.grabAt(start, reach)
    private val points = mutableListOf(start)
    private var last = start
    private var zoom = 1f
    private var done = false
    private var mode: Mode =
        when {
            down.type == PointerType.Eraser -> Mode.Erase.also { input.onAction(ImageAction.Erase(start)) }
            opened.tool == ImageTool.Pen -> Mode.Draw
            else -> Mode.Undecided
        }

    val pinching: Boolean
        get() = mode == Mode.Pinch

    private val changing: Boolean
        get() = mode is Mode.Resize || mode == Mode.Move || mode == Mode.Pinch || mode == Mode.Erase

    fun moveTo(position: Offset, moved: Boolean, slop: Float) {
        if (!moved) return
        val at = position * scale
        points += at
        if (mode == Mode.Undecided && (position - origin).getDistance() > slop) mode = decide()
        when (val current = mode) {
            is Mode.Resize -> input.onAction(ImageAction.DragHandle(current.handle, current.from + (at - start)))

            Mode.Move -> {
                input.onAction(ImageAction.Drag(at - last))
                last = at
            }

            Mode.Draw -> input.onLive(gestureItem(input.state(), points.toList()))

            Mode.Erase -> input.onAction(ImageAction.Erase(at))

            else -> Unit
        }
    }

    /** What a drag is, by where it began. */
    private fun decide(): Mode = when (grab) {
        is Grab.Handle -> resizing(grab.index)

        Grab.Body -> moving()

        Grab.Nothing ->
            when {
                opened.tool == ImageTool.Select -> {
                    input.onAction(ImageAction.SelectAt(start))
                    if (opened.itemAt(start) != null) moving() else Mode.Spent
                }

                // With nothing selected, a finger that wandered still places a caption.
                opened.tool == ImageTool.Text && opened.selected == null -> Mode.Undecided

                else -> {
                    if (opened.selected != null) input.onAction(ImageAction.Deselect)
                    if (opened.tool == ImageTool.Text) Mode.Spent else Mode.Draw
                }
            }
    }

    private fun resizing(handle: Int): Mode {
        val index = checkNotNull(opened.selected)
        val item = opened.sketch.items[index]
        input.onMoving(true)
        return Mode.Resize(handle, item.handles(opened.sketch.boundsOf(index))[handle])
    }

    private fun moving(): Mode {
        input.onMoving(true)
        return Mode.Move
    }

    /** Pinches the selection, or drops an unfinished stroke. A move or resize already under way goes on. */
    fun secondFinger() {
        if (changing || mode == Mode.Spent) return
        if (opened.selected != null && mode != Mode.Draw) {
            input.onMoving(true)
            mode = Mode.Pinch
        } else {
            abandon()
        }
    }

    fun pinch(change: Float) {
        zoom *= change
        input.onAction(ImageAction.Pinch(zoom))
    }

    fun release() {
        done = true
        when {
            mode == Mode.Undecided -> tap()

            mode == Mode.Draw -> {
                val item = gestureItem(input.state(), points.toList())
                input.onLive(null)
                item?.let { input.onAction(ImageAction.Add(it)) }
            }

            changing -> {
                input.onMoving(false)
                input.onAction(ImageAction.GestureEnd)
            }
        }
    }

    fun abandonUnlessDone() {
        if (!done) abandon()
    }

    fun abandon() {
        done = true
        input.onLive(null)
        if (changing) {
            input.onMoving(false)
            input.onAction(ImageAction.GestureCancel)
        }
        mode = Mode.Spent
    }

    private fun tap() {
        // The text tool opens whatever caption it touches, rather than starting another on top of it.
        val caption =
            opened.itemAt(start)?.takeIf {
                opened.tool == ImageTool.Text && opened.sketch.items[it] is SketchItem.Label
            }
        if (caption != null) input.onAction(ImageAction.EditText(caption)) else tapElsewhere()
    }

    private fun tapElsewhere() {
        val selected = opened.selected
        val selecting = opened.tool == ImageTool.Select
        val onSelection =
            selected != null &&
                grab != Grab.Nothing &&
                !(selecting && opened.itemAt(start).let { it != null && it != selected })
        when {
            // A second tap on a caption opens it.
            onSelection ->
                if (opened.selectedItem() is SketchItem.Label) {
                    input.onAction(ImageAction.EditText(checkNotNull(selected)))
                }

            selecting -> input.onAction(ImageAction.SelectAt(start))

            selected != null -> input.onAction(ImageAction.Deselect)

            opened.tool == ImageTool.Text -> input.onAction(ImageAction.StartTyping(start))
        }
    }
}

/** What a finger at [at] takes hold of on the selected item. */
internal fun ImageComposeUiState.grabAt(at: Offset, reach: Float): Grab {
    val index = selected
    val item = selectedItem()
    if (index == null || item == null) return Grab.Nothing
    val bounds = boundsOf(index)
    return grab(at, item.handles(bounds), bounds, reach)
}

/** Calls [onTap] where each finger lands. */
internal suspend fun PointerInputScope.tap(shape: ImageShape, onTap: (Offset) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        onTap(down.position * (shape.width / size.width))
    }
}

/** What a drag through [points] draws, or null when the tool draws nothing from it. */
internal fun gestureItem(state: ImageComposeUiState, points: List<Offset>): SketchItem? {
    val start = points.first()
    val end = points.last()
    val long = (end - start).getDistance() >= MIN_SHAPE
    val spansArea = long && start.x != end.x && start.y != end.y
    return when (state.tool) {
        ImageTool.Pen -> SketchItem.Stroke(points, state.argb, state.width, state.fill)

        ImageTool.Line,
        ImageTool.Arrow,
        ->
            SketchItem.Line(start, end, state.argb, state.width, state.tool == ImageTool.Arrow).takeIf { long }

        ImageTool.Rectangle,
        ImageTool.Ellipse,
        ->
            SketchItem.Box(start, end, state.argb, state.width, state.tool == ImageTool.Ellipse, state.fill).takeIf {
                spansArea
            }

        ImageTool.Select,
        ImageTool.Text,
        -> null
    }
}

/** Drags and pinches the photo, and hands over the result when the last finger lifts. */
internal suspend fun PointerInputScope.movePhoto(
    photo: ArgbPhoto,
    shape: ImageShape,
    start: () -> PhotoTransform,
    onMove: (PhotoTransform) -> Unit,
    onDone: (PhotoTransform) -> Unit,
    onCancel: () -> Unit,
) {
    awaitEachGesture {
        awaitFirstDown().consume()
        var transform = start()
        var done = false
        try {
            do {
                val event = awaitPointerEvent()
                // A gesture the system takes back arrives already consumed.
                if (event.changes.any { it.isConsumed }) return@awaitEachGesture
                val pan = event.calculatePan() / size.width.toFloat()
                transform = transform.moved(photo, shape.aspect, pan.x, pan.y, event.calculateZoom())
                event.changes.forEach { it.consume() }
                onMove(transform)
            } while (event.changes.any { it.pressed })
            done = true
            onDone(transform)
        } finally {
            if (!done) onCancel()
        }
    }
}
