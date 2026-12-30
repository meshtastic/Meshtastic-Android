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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.dp

/** A line or shape shorter than this, in sketch units, is a slipped finger. */
private const val MIN_SHAPE = 4f

/** How far from a handle a finger still takes it: half the touch target. */
private val HANDLE_REACH = 24.dp

/** How close a drag comes to a guide or a straight angle before it snaps. */
private val SNAP_REACH = 6.dp

/** How long a pen stroke is held still at its end to be straightened. */
private const val HOLD_MILLIS = 500L

/** What the canvas gestures read and report. */
internal class CanvasInput(
    val state: () -> ImageComposeUiState,
    val onAction: (ImageAction) -> Unit,
    /** The item under the finger, not yet part of the sketch. */
    val onLive: (SketchItem?) -> Unit,
    /** A drag has snapped, or a stroke has been straightened. */
    val onTick: () -> Unit,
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
    val reach = Reach(HANDLE_REACH.toPx() * scale, SNAP_REACH.toPx() * scale)
    val gesture = CanvasGesture(input, down, scale, reach)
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
    var following = true
    while (following) {
        val wait = gesture.holdLeft()
        val event = if (wait == null) awaitPointerEvent() else withTimeoutOrNull(wait) { awaitPointerEvent() }
        if (event == null) {
            gesture.straighten()
            continue
        }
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
            gesture.moveTo(change, event.keyboardModifiers.isShiftPressed, viewConfiguration.touchSlop)
        }
        event.changes.forEach { it.consume() }
        following = if (gesture.pinching) event.changes.any { it.pressed } else change?.pressed == true
    }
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

    /** [bounds] is what the item covered before it moved. */
    data class Move(val bounds: Rect) : Mode

    data object Pinch : Mode

    data object Draw : Mode

    /** A held pen stroke, now [shape]. */
    data class Straight(val stroke: SketchItem, val shape: SketchItem) : Mode

    data object Erase : Mode

    /** Nothing more comes of it. */
    data object Spent : Mode
}

/** In sketch units, how far a finger reaches for a handle and a drag for a guide. */
private class Reach(val handle: Float, val snap: Float)

private class CanvasGesture(
    private val input: CanvasInput,
    down: PointerInputChange,
    private val scale: Float,
    private val reach: Reach,
) {
    private val origin = down.position
    private val start = origin * scale
    private val opened = input.state()
    private val grab = opened.grabAt(start, reach.handle)
    private val points = mutableListOf(start)
    private var drawn: SketchItem? = null
    private var movedBy = Offset.Zero
    private var snapped = Snapped(Offset.Zero)
    private var zoom = 1f
    private var done = false

    private var now = down.uptimeMillis
    private var stillAt = origin
    private var stillSince = down.uptimeMillis
    private var holdTried = false

    private var mode: Mode =
        when {
            down.type == PointerType.Eraser -> Mode.Erase.also { input.onAction(ImageAction.Erase(start)) }
            opened.tool == ImageTool.Pen && opened.selected == null -> Mode.Draw
            else -> Mode.Undecided
        }

    val pinching: Boolean
        get() = mode == Mode.Pinch

    private val changing: Boolean
        get() = mode is Mode.Resize || mode is Mode.Move || mode == Mode.Pinch || mode == Mode.Erase

    /** How much longer a pen stroke has to be still before it is straightened, or null when it will not be. */
    fun holdLeft(): Long? = (HOLD_MILLIS - (now - stillSince)).coerceAtLeast(1L).takeIf {
        mode == Mode.Draw && opened.tool == ImageTool.Pen && !holdTried
    }

    fun straighten() {
        holdTried = true
        val stroke = drawn as? SketchItem.Stroke ?: return
        val shape = opened.sketch.straightened(stroke) ?: return
        mode = Mode.Straight(stroke, shape)
        input.onLive(shape)
        input.onTick()
    }

    fun moveTo(change: PointerInputChange, constrain: Boolean, slop: Float) {
        now = change.uptimeMillis
        if ((change.position - stillAt).getDistance() > slop) {
            stillAt = change.position
            stillSince = now
            holdTried = false
        }
        if (!change.positionChanged()) return
        val at = change.position * scale
        points += at
        if (mode == Mode.Undecided && (change.position - origin).getDistance() > slop) mode = decide()
        val frame = opened.sketch.frame
        when (val current = mode) {
            is Mode.Resize -> {
                val index = checkNotNull(opened.selected)
                val item = opened.sketch.items[index]
                val to = current.from + (at - start)
                val bounds = opened.sketch.boundsOf(index)
                val end = item.snapHandle(current.handle, to, bounds, constrain, frame, reach.snap)
                snap(end)
                input.onAction(ImageAction.DragHandle(current.handle, end.point))
            }

            is Mode.Move -> {
                val pulled = snapBounds(current.bounds.translate(at - start), frame, reach.snap)
                val wanted = at - start + pulled.point
                snap(pulled)
                input.onAction(ImageAction.Drag(wanted - movedBy))
                movedBy = wanted
            }

            Mode.Draw -> draw(at, constrain)

            Mode.Erase -> input.onAction(ImageAction.Erase(at))

            else -> Unit
        }
    }

    private fun draw(at: Offset, constrain: Boolean) {
        val tool = opened.tool
        val through =
            if (tool == ImageTool.Pen) {
                points.toList()
            } else {
                val line = tool == ImageTool.Line || tool == ImageTool.Arrow
                val end = snapEnd(start, at, line, constrain, opened.sketch.frame, reach.snap)
                snap(end)
                listOf(start, end.point)
            }
        drawn = gestureItem(input.state(), through)
        input.onLive(drawn)
    }

    /** Shows what the drag has snapped to, with a tick as it takes hold. */
    private fun snap(next: Snapped) {
        if (next.guides.any { it !in snapped.guides } || (next.angled && !snapped.angled)) input.onTick()
        if (next.guides != snapped.guides) input.onAction(ImageAction.ShowGuides(next.guides))
        snapped = next
    }

    /** What a drag is, by where it began. */
    private fun decide(): Mode = when {
        grab is Grab.Handle -> {
            val index = checkNotNull(opened.selected)
            val handles = opened.sketch.items[index].handles(opened.sketch.boundsOf(index))
            Mode.Resize(grab.index, handles[grab.index])
        }

        grab == Grab.Body -> Mode.Move(opened.boundsOf(checkNotNull(opened.selected)))

        opened.tool == ImageTool.Select -> {
            input.onAction(ImageAction.SelectAt(start))
            opened.itemAt(start)?.let { Mode.Move(opened.boundsOf(it)) } ?: Mode.Spent
        }

        // A finger that wandered still places a caption.
        opened.tool == ImageTool.Text -> Mode.Undecided

        else -> {
            if (opened.selected != null) input.onAction(ImageAction.Deselect)
            Mode.Draw
        }
    }

    /** Pinches the selection, or drops an unfinished stroke. A move or resize already under way goes on. */
    fun secondFinger() {
        if (changing || mode == Mode.Spent) return
        if (opened.selected != null && mode == Mode.Undecided) {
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
        snap(Snapped(Offset.Zero))
        when (val current = mode) {
            Mode.Undecided -> opened.tapped(start, grab)?.let(input.onAction)

            Mode.Draw -> {
                val item = if (opened.tool == ImageTool.Pen) gestureItem(input.state(), points.toList()) else drawn
                input.onLive(null)
                item?.let { input.onAction(ImageAction.Add(it)) }
            }

            // Two steps, so that undo brings back the stroke as it was drawn.
            is Mode.Straight -> {
                input.onLive(null)
                input.onAction(ImageAction.Add(current.stroke))
                input.onAction(ImageAction.Straighten(current.shape))
            }

            else -> if (changing) input.onAction(ImageAction.GestureEnd)
        }
    }

    fun abandonUnlessDone() {
        if (!done) abandon()
    }

    fun abandon() {
        done = true
        input.onLive(null)
        snap(Snapped(Offset.Zero))
        if (changing) input.onAction(ImageAction.GestureCancel)
        mode = Mode.Spent
    }
}

/** What a tap at [at] does, having taken [grab] of the selection. */
private fun ImageComposeUiState.tapped(at: Offset, grab: Grab): ImageAction? {
    val index = selected
    val top = itemAt(at)
    val onSelection = grab != Grab.Nothing && !(tool == ImageTool.Select && top != null && top != index)
    val selectedCaption = index?.takeIf { onSelection && selectedItem() is SketchItem.Label }
    return when {
        // The text tool opens whatever caption it touches, rather than starting another on top of it.
        tool == ImageTool.Text -> {
            val caption = top?.takeIf { sketch.items[it] is SketchItem.Label } ?: selectedCaption
            caption?.let(ImageAction::EditText) ?: ImageAction.StartTyping(at)
        }

        // A second tap on a caption opens it.
        onSelection -> selectedCaption?.let(ImageAction::EditText)

        tool == ImageTool.Select -> ImageAction.SelectAt(at)

        index != null -> ImageAction.Deselect

        else -> null
    }
}

/**
 * What a finger at [at] takes hold of on the selected item. A drawing tool takes it only by a handle or the item
 * itself, so that a new item can start inside its box.
 */
internal fun ImageComposeUiState.grabAt(at: Offset, reach: Float): Grab {
    val index = selected
    val item = selectedItem()
    if (index == null || item == null) return Grab.Nothing
    val bounds = boundsOf(index)
    val taken = grab(at, item.handles(bounds), bounds, reach)
    val through = taken == Grab.Body && tool.draws && !sketch.covers(index, at, ::boundsOf)
    return if (through) Grab.Nothing else taken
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
        ImageTool.Photo,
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
