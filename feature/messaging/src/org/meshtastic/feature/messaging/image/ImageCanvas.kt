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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_empty
import org.meshtastic.core.resources.image_compose_preview
import org.meshtastic.core.ui.im4.Im4Image
import org.meshtastic.core.ui.im4.argbImageBitmap
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val ARROW_TURN = 150.0 * PI / 180.0
private const val ARROW_HEAD_WIDTHS = 3

/**
 * The square the image is composed on. It shows what the receiver gets, with the shape under the finger drawn over it,
 * and the source photo while that is being moved.
 */
@Composable
internal fun ImageCanvas(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onTextAt: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    var live by remember { mutableStateOf<SketchItem?>(null) }
    var moving by remember { mutableStateOf<PhotoTransform?>(null) }
    val current by rememberUpdatedState(state)
    val action by rememberUpdatedState(onAction)
    val textAt by rememberUpdatedState(onTextAt)
    val photo = state.sketch.photo
    val bitmap = remember(photo) { photo?.let { argbImageBitmap(it.argb, it.width, it.height) } }
    val preview = stringResource(Res.string.image_compose_preview)
    val description = (listOf(preview) + state.encode.preview?.document?.texts.orEmpty()).joinToString(" ")
    Box(
        modifier =
        modifier
            .aspectRatio(1f)
            .clearAndSetSemantics { contentDescription = description }
            .pointerInput(state.tool, photo) {
                if (current.tool == ImageTool.MovePhoto && photo != null) {
                    movePhoto(photo, { current.sketch.transform }, { moving = it }) {
                        action(ImageAction.Transform(it))
                        moving = null
                    }
                } else {
                    draw({ current }, { live = it }, { textAt(it) }) {
                        action(ImageAction.Add(it))
                        live = null
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        state.encode.preview?.let { Im4Image(it.document, Modifier.fillMaxSize()) }
        if (state.sketch.isEmpty && live == null) {
            Text(
                text = stringResource(Res.string.image_compose_empty),
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            val transform = moving
            clipRect {
                if (transform != null && photo != null && bitmap != null) {
                    val crop = transform.crop(photo)
                    drawImage(
                        image = bitmap,
                        srcOffset = IntOffset(crop.left.roundToInt(), crop.top.roundToInt()),
                        srcSize = IntSize(crop.side.roundToInt(), crop.side.roundToInt()),
                        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    )
                }
                live?.let { drawItem(it, size.width / SKETCH_SIDE) }
            }
        }
    }
}

/** Follows one pointer from down to up and makes the current tool's item from it, in sketch units. */
private suspend fun PointerInputScope.draw(
    state: () -> ImageComposeUiState,
    onLive: (SketchItem?) -> Unit,
    onTextAt: (Offset) -> Unit,
    onDone: (SketchItem) -> Unit,
) {
    awaitEachGesture {
        val scale = SKETCH_SIDE / size.width
        val down = awaitFirstDown()
        down.consume()
        val points = mutableListOf(down.position * scale)
        do {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (change.positionChanged()) points += change.position * scale
            change.consume()
            onLive(gestureItem(state(), points.toList()))
        } while (change.pressed)
        val item = gestureItem(state(), points.toList())
        onLive(null)
        if (state().tool == ImageTool.Text) onTextAt(down.position * scale) else item?.let(onDone)
    }
}

/** What a drag through [points] draws, or null when the tool draws nothing from it. */
private fun gestureItem(state: ImageComposeUiState, points: List<Offset>): SketchItem? {
    val start = points.first()
    val end = points.last()
    val spansArea = start.x != end.x && start.y != end.y
    return when (state.tool) {
        ImageTool.Pen -> SketchItem.Stroke(points, state.argb, state.width, state.fill)

        ImageTool.Line,
        ImageTool.Arrow,
        ->
            SketchItem.Line(start, end, state.argb, state.width, state.tool == ImageTool.Arrow).takeIf { start != end }

        ImageTool.Rectangle,
        ImageTool.Ellipse,
        ->
            SketchItem.Box(start, end, state.argb, state.width, state.tool == ImageTool.Ellipse, state.fill).takeIf {
                spansArea
            }

        ImageTool.Text,
        ImageTool.MovePhoto,
        -> null
    }
}

/** Drags and pinches the photo, and hands over the result when the last finger lifts. */
private suspend fun PointerInputScope.movePhoto(
    photo: ArgbPhoto,
    start: () -> PhotoTransform,
    onMove: (PhotoTransform) -> Unit,
    onDone: (PhotoTransform) -> Unit,
) {
    awaitEachGesture {
        awaitFirstDown().consume()
        var transform = start()
        do {
            val event = awaitPointerEvent()
            val pan = event.calculatePan() / size.width.toFloat()
            transform = transform.moved(photo, pan.x, pan.y, event.calculateZoom())
            event.changes.forEach { it.consume() }
            onMove(transform)
        } while (event.changes.any { it.pressed })
        onDone(transform)
    }
}

private fun DrawScope.drawItem(item: SketchItem, scale: Float) {
    fun stroke(width: Float) = Stroke(width = width * scale, cap = StrokeCap.Square, join = StrokeJoin.Miter)

    when (item) {
        is SketchItem.Stroke -> {
            val path = pathThrough(item.points, scale)
            if (item.fill) {
                path.close()
                drawPath(path, Color(item.argb))
            }
            drawPath(path, Color(item.argb), style = stroke(item.width))
        }

        is SketchItem.Line -> {
            drawPath(pathThrough(listOf(item.start, item.end), scale), Color(item.argb), style = stroke(item.width))
            if (item.arrow) drawArrowHead(item, scale)
        }

        is SketchItem.Box -> {
            val bounds = Rect(item.start * scale, item.end * scale).normalized()
            val styles = listOfNotNull(stroke(item.width), Fill.takeIf { item.fill })
            styles.forEach {
                if (item.ellipse) {
                    drawOval(Color(item.argb), bounds.topLeft, Size(bounds.width, bounds.height), style = it)
                } else {
                    drawRect(Color(item.argb), bounds.topLeft, Size(bounds.width, bounds.height), style = it)
                }
            }
        }

        // Text is placed by its dialog, never dragged.
        is SketchItem.Label -> Unit
    }
}

private fun Rect.normalized() = Rect(minOf(left, right), minOf(top, bottom), maxOf(left, right), maxOf(top, bottom))

private fun pathThrough(points: List<Offset>, scale: Float): Path = Path().apply {
    val first = points.first() * scale
    moveTo(first.x, first.y)
    // A single point still has to paint a dot.
    points.forEach { lineTo(it.x * scale, it.y * scale) }
}

private fun DrawScope.drawArrowHead(line: SketchItem.Line, scale: Float) {
    val travel = atan2((line.end.y - line.start.y).toDouble(), (line.end.x - line.start.x).toDouble())
    listOf(travel + ARROW_TURN, travel - ARROW_TURN).forEach { angle ->
        val length = ARROW_HEAD_WIDTHS * line.width
        val tip = line.end + Offset((length * cos(angle)).toFloat(), (length * sin(angle)).toFloat())
        drawLine(Color(line.argb), line.end * scale, tip * scale, line.width * scale, StrokeCap.Square)
    }
}
