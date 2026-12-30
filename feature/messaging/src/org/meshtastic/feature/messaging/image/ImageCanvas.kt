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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_empty
import org.meshtastic.core.resources.image_compose_photo_loading
import org.meshtastic.core.resources.image_compose_preview
import org.meshtastic.core.ui.im4.Im4Image
import org.meshtastic.core.ui.im4.argbImageBitmap
import org.meshtastic.kim4.Im4Document
import org.meshtastic.kim4.Im4Raster
import kotlin.math.roundToInt

private val HINT_COLOR = Color.DarkGray

/**
 * What the image is composed on. It shows what the receiver gets, with the shape under the finger or the selection
 * drawn over it, and the source photo while the encoded image is behind. With the Photo tool on Crop the finger moves
 * the photo.
 */
@Composable
internal fun ImageCanvas(state: ImageComposeUiState, onAction: (ImageAction) -> Unit, modifier: Modifier = Modifier) {
    var live by remember { mutableStateOf<SketchItem?>(null) }
    var moving by remember { mutableStateOf<PhotoTransform?>(null) }
    val photo = remember(state.sketch.photo, state.sketch.quarterTurns) { state.sketch.turnedPhoto() }
    val measurer = rememberTextMeasurer()
    val sans = MaterialTheme.typography.bodyMedium.fontFamily
    val shape = state.sketch.shape
    val bitmap = remember(photo) { photo?.let { argbImageBitmap(it.argb, it.width, it.height) } }
    val preview = stringResource(Res.string.image_compose_preview)
    val description = (listOf(preview) + state.encode.preview?.document?.texts.orEmpty()).joinToString(" ")
    val typing = state.typing
    val outline = remember(state.sketch.items, shape, state.selected, state.encode, typing == null) { state.outline() }
    // The items the preview was encoded from, which is not known of one first seen while the next is on its way.
    val encoded = remember(state.encode.preview) { state.sketch.items.takeIf { state.encode !is EncodeState.Working } }
    val stale = encoded != state.sketch.items
    val cells = remember(state.encode.preview) { state.encode.preview?.document?.photoCells() }
    val actions = canvasActions(state, onAction)
    val selection = selectionDescription(state)
    // The moved photo stays put until the state has caught up, which then shows the source itself.
    LaunchedEffect(state.sketch.transform) { moving = null }
    Box(
        modifier = modifier.aspectRatio(shape.aspect).background(Color.White).excludeSystemGestures(),
        contentAlignment = Alignment.Center,
    ) {
        // The encoded image still has the caption being edited, so the canvas draws the source without it.
        val hidden = typing?.index
        state.encode.preview
            ?.takeIf { hidden == null }
            ?.let {
                // The canvas below names itself for the whole stack.
                Im4Image(it.document, Modifier.fillMaxSize().clearAndSetSemantics {})
            }
        Canvas(
            Modifier.fillMaxSize()
                .canvasFocus(state, onAction)
                .canvasInput(state, onAction, photo, onFraming = { moving = it }, onLive = { live = it })
                .semantics {
                    contentDescription = description
                    if (selection != null) stateDescription = selection
                    customActions = actions
                },
        ) {
            val scale = size.width / shape.width
            fun draw(item: SketchItem) = drawItem(item, scale, measurer, sans)
            clipRect {
                drawSource(state, photo, Backdrop(bitmap, cells), moving, stale, ::draw)
                live?.let(::draw)
                drawMarks(state, scale)
            }
            outline?.let { (bounds, handles) -> drawSelection(bounds, handles, scale) }
        }
        typing?.let { CaptionField(it, state.sketch.frame, sans, onAction, Modifier.matchParentSize()) }
        val idle = live == null && typing == null && !state.restoring && !state.photoLoading
        if (state.sketch.isEmpty && idle && !state.photoMode) DrawHint()
        if (state.photoLoading) LoadingPhoto()
    }
}

/** The pointer input of the canvas, with the cursor that says what a drag will do. */
@Composable
private fun Modifier.canvasInput(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    photo: ArgbPhoto?,
    onFraming: (PhotoTransform?) -> Unit,
    onLive: (SketchItem?) -> Unit,
): Modifier {
    val current by rememberUpdatedState(state)
    val action by rememberUpdatedState(onAction)
    val framing by rememberUpdatedState(onFraming)
    val live by rememberUpdatedState(onLive)
    val haptics = LocalHapticFeedback.current
    val shape = state.sketch.shape
    val typing = state.typing != null
    return pointerHoverIcon(state.pointer()).pointerInput(
        state.tool,
        state.photoGroup,
        state.eyedropping,
        typing,
        photo,
        shape,
    ) {
        val input =
            CanvasInput(
                state = { current },
                onAction = {
                    // An eraser takes a whole item away at a touch.
                    if (it is ImageAction.Erase && current.itemAt(it.at) != null) {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                    action(it)
                },
                onLive = { live(it) },
                onTick = { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) },
            )
        canvasGestures(photo, input, onFraming = { framing(it) })
    }
}

private fun ImageComposeUiState.pointer(): PointerIcon = when {
    tool.draws -> PointerIcon.Crosshair
    tool == ImageTool.Text -> PointerIcon.Text
    tool == ImageTool.Select || photoGroup == PhotoGroup.Crop -> PointerIcon.Hand
    else -> PointerIcon.Default
}

/** A photo to draw behind the items: the [source], and the [cells] it was last encoded as. */
private class Backdrop(val source: ImageBitmap?, val cells: ImageBitmap?)

/** The photo of an encoded image without what was drawn on it, or null when it has none. */
private fun Im4Document.photoCells(): ImageBitmap? = figures
    .firstOrNull()
    ?.let { it as? Im4Raster }
    ?.takeIf { it.width == width && it.height == height }
    ?.let { argbImageBitmap(it.toArgbArray(), it.width, it.height) }

/** What is drawn over the image to help with editing it: the guides, and what makes it too big. */
private fun DrawScope.drawMarks(state: ImageComposeUiState, scale: Float) {
    state.heaviest
        ?.takeIf { state.typing == null && it != state.selected }
        ?.let { drawHeaviest(state.boundsOf(it), scale) }
    state.guides.forEach { drawGuide(it, scale) }
}

/** The bounds and handles of the selection, while no caption is being typed. */
private fun ImageComposeUiState.outline() = selected
    ?.takeIf { typing == null && it in sketch.items.indices }
    ?.let { index ->
        val bounds = boundsOf(index)
        bounds to sketch.items[index].handles(bounds)
    }

/** The image with the caption being typed, for where there is no room to type on the image itself. */
@Composable
internal fun CaptionPreview(state: ImageComposeUiState, modifier: Modifier = Modifier) {
    val photo = remember(state.sketch.photo, state.sketch.quarterTurns) { state.sketch.turnedPhoto() }
    val bitmap = remember(photo) { photo?.let { argbImageBitmap(it.argb, it.width, it.height) } }
    val measurer = rememberTextMeasurer()
    val sans = MaterialTheme.typography.bodyMedium.fontFamily
    val shape = state.sketch.shape
    Canvas(modifier.aspectRatio(shape.aspect, matchHeightConstraintsFirst = true).clearAndSetSemantics {}) {
        val scale = size.width / shape.width
        clipRect {
            drawRect(Color.White)
            if (photo != null && bitmap != null) drawCrop(bitmap, state.sketch.transform.crop(photo, shape.aspect))
            state.sketch.items.forEachIndexed { index, item ->
                if (index != state.typing?.index) drawItem(item, scale, measurer, sans)
            }
            state.typing?.let { drawItem(it.draft, scale, measurer, sans) }
        }
    }
}

/**
 * The photo with the drawing over it, until the encoder has caught up. A [stale] preview holds an older drawing, which
 * would show an item twice, so only its photo is kept. The caption being edited is left out.
 */
private fun DrawScope.drawSource(
    state: ImageComposeUiState,
    photo: ArgbPhoto?,
    backdrop: Backdrop,
    moving: PhotoTransform?,
    stale: Boolean,
    draw: (SketchItem) -> Unit,
) {
    val hidden = state.typing?.index
    val unseen = state.encode.preview == null
    val behind = state.showItems && (stale || photo == null || unseen)
    val covered = behind || hidden != null
    val transform = moving ?: state.sketch.transform.takeIf { state.showSource || covered }
    val cells = backdrop.cells?.takeIf { moving == null && !state.showSource }
    val source = transform != null && photo != null && backdrop.source != null
    if (source && cells != null) {
        val whole = IntSize(size.width.roundToInt(), size.height.roundToInt())
        drawImage(cells, dstSize = whole, filterQuality = FilterQuality.None)
    } else if (source) {
        drawCrop(backdrop.source, transform.crop(photo, state.sketch.shape.aspect))
    }
    // Without a photo the items are all there is, so they replace the last encoded image instead of covering it.
    if (!source && (covered || unseen)) drawRect(Color.White)
    if (source || covered) {
        state.sketch.items.forEachIndexed { index, item -> if (index != hidden) draw(item) }
    }
}

/** What the fingers on the canvas do, which depends on the tool, the eyedropper and whether a caption is open. */
private suspend fun PointerInputScope.canvasGestures(
    photo: ArgbPhoto?,
    input: CanvasInput,
    onFraming: (PhotoTransform?) -> Unit,
) {
    val opened = input.state()
    val shape = opened.sketch.shape
    when {
        opened.eyedropping -> tap(shape) { input.onAction(ImageAction.Eyedrop(it)) }

        opened.photoMode ->
            if (photo != null && opened.photoGroup == PhotoGroup.Crop) {
                movePhoto(
                    photo,
                    shape,
                    start = { input.state().sketch.transform },
                    onMove = onFraming,
                    onDone = {
                        if (it == input.state().sketch.transform) onFraming(null)
                        input.onAction(ImageAction.Transform(it))
                    },
                    onCancel = { onFraming(null) },
                )
            }

        // A tap outside the field finishes the caption.
        opened.typing != null -> tap(shape) { input.onAction(ImageAction.FinishTyping) }

        else -> compose(shape, input)
    }
}

/** Only words, so that a stroke can start anywhere. */
@Composable
private fun DrawHint() {
    Text(
        text = stringResource(Res.string.image_compose_empty),
        modifier = Modifier.padding(16.dp),
        style = MaterialTheme.typography.bodyLarge,
        color = HINT_COLOR,
        textAlign = TextAlign.Center,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LoadingPhoto() {
    val opening = stringResource(Res.string.image_compose_photo_loading)
    ContainedLoadingIndicator(
        Modifier.semantics {
            contentDescription = opening
            liveRegion = LiveRegionMode.Polite
        },
    )
}
