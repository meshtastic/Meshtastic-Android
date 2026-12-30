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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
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
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_empty
import org.meshtastic.core.resources.image_compose_photo_loading
import org.meshtastic.core.resources.image_compose_preview
import org.meshtastic.core.ui.im4.Im4Image
import org.meshtastic.core.ui.im4.argbImageBitmap

/**
 * What the image is composed on. It shows what the receiver gets, with the shape under the finger or the selection
 * drawn over it, and the source photo while that is being moved. On the Photo tab the finger moves the photo.
 */
@Composable
internal fun ImageCanvas(state: ImageComposeUiState, onAction: (ImageAction) -> Unit, modifier: Modifier = Modifier) {
    var live by remember { mutableStateOf<SketchItem?>(null) }
    var moving by remember { mutableStateOf<PhotoTransform?>(null) }
    var dragging by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(state)
    val action by rememberUpdatedState(onAction)
    val haptics = LocalHapticFeedback.current
    val photo = remember(state.sketch.photo, state.sketch.quarterTurns) { state.sketch.turnedPhoto() }
    val measurer = rememberTextMeasurer()
    val sans = MaterialTheme.typography.bodyMedium.fontFamily
    val shape = state.sketch.shape
    val bitmap = remember(photo) { photo?.let { argbImageBitmap(it.argb, it.width, it.height) } }
    val preview = stringResource(Res.string.image_compose_preview)
    val description = (listOf(preview) + state.encode.preview?.document?.texts.orEmpty()).joinToString(" ")
    val selected = state.selectedItem()
    val typing = state.typing
    val outline = remember(state.sketch.items, shape, state.selected, state.encode, typing == null) { state.outline() }
    val actions = canvasActions(state, onAction)
    val selection = selectionDescription(state)
    // The moved photo stays put until the state has caught up, which then shows the source itself.
    LaunchedEffect(state.sketch.transform) { moving = null }
    val gestures =
        Modifier.pointerInput(state.tab, state.tool, state.eyedropping, typing != null, photo, shape) {
            canvasGestures(
                photo,
                state = { current },
                onAction = {
                    // An eraser takes a whole item away at a touch.
                    if (it is ImageAction.Erase && current.itemAt(it.at) != null) {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                    action(it)
                },
                onFraming = { moving = it },
                onLive = { live = it },
                onDragging = { dragging = it },
            )
        }
    Box(
        modifier = modifier.aspectRatio(shape.aspect).excludeSystemGestures(),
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
            Modifier.fillMaxSize().canvasFocus(state, onAction).then(gestures).semantics {
                contentDescription = description
                if (selection != null) stateDescription = selection
                customActions = actions
            },
        ) {
            val scale = size.width / shape.width
            fun draw(item: SketchItem) = drawItem(item, scale, measurer, sans)
            clipRect {
                drawSource(state, photo, bitmap, moving, ::draw)
                live?.let(::draw)
                if (dragging) selected?.let(::draw)
            }
            outline?.let { (bounds, handles) -> drawSelection(bounds, handles, scale) }
        }
        typing?.let { CaptionField(it, state.sketch.frame, sans, onAction, Modifier.matchParentSize()) }
        val idle = live == null && typing == null && !state.restoring && !state.photoLoading
        if (state.sketch.isEmpty && idle && state.tab == ImageTab.Draw) DrawHint()
        if (state.photoLoading) LoadingPhoto()
    }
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
 * The source as it will be framed, with the drawing over it, until the encoder has caught up. The caption being edited
 * is left out of it.
 */
private fun DrawScope.drawSource(
    state: ImageComposeUiState,
    photo: ArgbPhoto?,
    bitmap: ImageBitmap?,
    moving: PhotoTransform?,
    draw: (SketchItem) -> Unit,
) {
    val hidden = state.typing?.index
    val unseen = state.showItems && state.encode.preview == null
    val transform = moving ?: state.sketch.transform.takeIf { state.showSource || hidden != null || unseen }
    val source = transform != null && photo != null && bitmap != null
    if (source) drawCrop(bitmap, transform.crop(photo, state.sketch.shape.aspect))
    // Without a photo the items are all there is, so they replace the last encoded image instead of covering it.
    val replaced = state.showItems && (photo == null || state.encode.preview == null)
    // With nothing encoded yet, the placeholder behind a new caption would hide black text.
    val blank = state.typing != null && state.encode.preview == null
    if (!source && (hidden != null || blank || replaced)) drawRect(Color.White)
    if (source || hidden != null || state.showItems) {
        state.sketch.items.forEachIndexed { index, item -> if (index != hidden) draw(item) }
    }
}

/** What the fingers on the canvas do, which depends on the tab, the eyedropper and whether a caption is open. */
private suspend fun PointerInputScope.canvasGestures(
    photo: ArgbPhoto?,
    state: () -> ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onFraming: (PhotoTransform?) -> Unit,
    onLive: (SketchItem?) -> Unit,
    onDragging: (Boolean) -> Unit,
) {
    val opened = state()
    val shape = opened.sketch.shape
    when {
        opened.tab == ImageTab.Photo ->
            if (photo != null) {
                movePhoto(
                    photo,
                    shape,
                    start = { state().sketch.transform },
                    onMove = onFraming,
                    onDone = {
                        if (it == state().sketch.transform) onFraming(null)
                        onAction(ImageAction.Transform(it))
                    },
                    onCancel = { onFraming(null) },
                )
            }

        opened.eyedropping -> tap(shape) { onAction(ImageAction.Eyedrop(it)) }

        // A tap outside the field finishes the caption.
        opened.typing != null -> tap(shape) { onAction(ImageAction.FinishTyping) }

        else -> compose(shape, CanvasInput(state, onAction, onLive, onDragging))
    }
}

/** Only words, so that a stroke can start anywhere. */
@Composable
private fun DrawHint() {
    Text(
        text = stringResource(Res.string.image_compose_empty),
        modifier = Modifier.padding(16.dp),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
