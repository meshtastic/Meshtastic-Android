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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

/** With less of the window than this above the keyboard, the text on a canvas is too small to read. */
private val TYPING_MIN_WINDOW = 320.dp

/** Below this height the palette takes one row, so that the canvas keeps the width. */
private val SHORT_HEIGHT = 700.dp

/** The property row keeps one height for every tool, so that nothing jumps. */
private val PANEL_HEIGHT = 176.dp
private val SHORT_PANEL_HEIGHT = 112.dp

private val SIDE = 16.dp

/** A window too narrow for the canvas and the whole toolbar side by side scrolls the toolbar. */
private val NARROWEST_PANEL = 344.dp
private val WIDEST_PANEL = 400.dp
private val MEDIUM_WIDTH = 600.dp
private val EXPANDED_WIDTH = 840.dp

private const val CRAMPED_CANVAS_SHARE = 3

/** Composes an im4 image for one conversation. */
@Composable
fun ImageComposeScreen(viewModel: ImageComposeViewModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pickPhoto = rememberImagePicker(viewModel::pickPhoto)
    val close by rememberUpdatedState(onClose)
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.sent, state.closed) { if (state.sent || state.closed) close() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.saveDraft() }
    val typing = state.typing != null
    val unsaved = !state.sketch.isEmpty || state.typing?.draft?.text?.isNotBlank() == true
    LaunchedEffect(state.saveFailed) { if (state.saveFailed) confirmDiscard = true }
    // Unsent work is only asked about where it cannot be kept.
    val leave: () -> Unit = {
        if (unsaved && !state.canSaveDraft) confirmDiscard = true else viewModel.saveDraft(close = true)
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = typing || unsaved || state.hasDraft,
        onBackCompleted = { if (typing) viewModel.onAction(ImageAction.FinishTyping) else leave() },
    )
    if (confirmDiscard) {
        CloseImageDialog(onDiscard = viewModel::discardDraft, onDismiss = { confirmDiscard = false })
    }
    ImageComposeContent(
        state = state,
        onAction = { if (!viewModel.state.value.restoring) viewModel.onAction(it) },
        onPickPhoto = pickPhoto,
        onSend = viewModel::send,
        onClose = leave,
        modifier = modifier,
    )
}

@Composable
internal fun ImageComposeContent(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    onSend: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var cleared by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    EditorMessages(state, onAction, snackbar, cleared) { cleared = false }
    val clear = {
        onAction(ImageAction.Clear)
        cleared = true
    }
    // The keyboard is padded out here, so that the height is what it leaves of the window.
    BoxWithConstraints(modifier.imePadding()) {
        val cramped = crampedForTyping(state.typing, maxHeight)
        Scaffold(
            modifier = Modifier.editorShortcuts(state, onAction),
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            val meter: @Composable (Modifier) -> Unit = { MeterRow(state, onAction, onClose, clear, it) }
            ImageEditor(
                state = state,
                onAction = onAction,
                onPickPhoto = onPickPhoto,
                onSend = onSend,
                meter = meter,
                cramped = cramped,
                modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            )
        }
    }
}

/**
 * Whether the keyboard leaves no room for a canvas to type on. Latched for one caption, so that a keyboard closing and
 * opening again does not swap the field under it.
 */
@Composable
private fun crampedForTyping(typing: Typing?, height: Dp): Boolean {
    val cramped = remember(typing?.index, typing?.anchor) { BooleanArray(1) }
    if (typing != null && height < TYPING_MIN_WINDOW) cramped[0] = true
    return cramped[0]
}

/**
 * The canvas as wide as it can be, with the meter under it, one property row and the toolbar. On a wide window the
 * properties and the toolbar are beside the canvas. While a caption is typed on a phone on its side, the keyboard
 * leaves room only for a field and a small preview.
 */
@Composable
private fun ImageEditor(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    onSend: () -> Unit,
    meter: @Composable (Modifier) -> Unit,
    cramped: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val typing = state.typing
        val previewWidth = maxWidth / CRAMPED_CANVAS_SHARE
        val wide = maxWidth >= EXPANDED_WIDTH || (maxWidth > maxHeight && maxWidth >= MEDIUM_WIDTH)
        when {
            typing != null && cramped -> {
                Row(
                    Modifier.padding(horizontal = SIDE, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val preview = Modifier.widthIn(max = previewWidth).canvasFrame()
                    CaptionPreview(state, preview)
                    CaptionBar(typing, state.sketch.frame, onAction, Modifier.weight(1f))
                    SendButton(state.canSend, onSend)
                }
            }

            wide -> WideEditor(state, onAction, onPickPhoto, onSend, meter, maxWidth)

            else -> TallEditor(state, onAction, onPickPhoto, onSend, meter, maxHeight)
        }
    }
}

@Composable
private fun WideEditor(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    onSend: () -> Unit,
    meter: @Composable (Modifier) -> Unit,
    width: Dp,
    modifier: Modifier = Modifier,
) {
    val typing = state.typing != null
    Row(modifier.fillMaxSize()) {
        Column(Modifier.weight(1f)) {
            EditorCanvas(state, onAction, Modifier.weight(1f).fillMaxWidth())
            if (!typing) meter(Modifier.fillMaxWidth())
        }
        Column(Modifier.width((width / 2).coerceIn(NARROWEST_PANEL, WIDEST_PANEL))) {
            val rows = Modifier.weight(1f).fillMaxWidth()
            PropertyPanel(state, onAction, onPickPhoto, onSend, oneRow = false, atScreenStart = false, rows)
            if (!typing) EditorBar(state, onAction, onSend)
        }
    }
}

@Composable
private fun TallEditor(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    onSend: () -> Unit,
    meter: @Composable (Modifier) -> Unit,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val typing = state.typing != null
    val short = typing || height < SHORT_HEIGHT
    Column(modifier.fillMaxSize()) {
        EditorCanvas(state, onAction, Modifier.weight(1f).fillMaxWidth())
        if (!typing) meter(Modifier.fillMaxWidth())
        val row = Modifier.fillMaxWidth().height(if (short) SHORT_PANEL_HEIGHT else PANEL_HEIGHT)
        PropertyPanel(state, onAction, onPickPhoto, onSend, oneRow = short, atScreenStart = true, row)
        if (!typing) EditorBar(state, onAction, onSend)
    }
}

@Composable
private fun EditorCanvas(state: ImageComposeUiState, onAction: (ImageAction) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        ImageCanvas(state = state, onAction = onAction, modifier = Modifier.canvasFrame())
    }
}

/** White as the receiver sees it, with an edge that shows on a light screen. */
@Composable
private fun Modifier.canvasFrame(): Modifier = background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline)
