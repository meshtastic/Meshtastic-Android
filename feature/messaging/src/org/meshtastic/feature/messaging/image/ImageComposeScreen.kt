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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_clear
import org.meshtastic.core.resources.image_compose_cleared
import org.meshtastic.core.resources.image_compose_close
import org.meshtastic.core.resources.image_compose_photo_unreadable
import org.meshtastic.core.resources.image_compose_redo
import org.meshtastic.core.resources.image_compose_save_failed
import org.meshtastic.core.resources.image_compose_send
import org.meshtastic.core.resources.image_compose_send_failed
import org.meshtastic.core.resources.image_compose_tab_draw
import org.meshtastic.core.resources.image_compose_tab_photo
import org.meshtastic.core.resources.image_compose_title
import org.meshtastic.core.resources.image_compose_undo
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.ClearAll
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Redo
import org.meshtastic.core.ui.icon.Undo

/** Where a text goes when it was not placed by a tap. */
private const val TEXT_INSET = 16f

private const val CANVAS_SHARE = 0.45f
private const val TYPING_CANVAS_SHARE = 0.65f
private val SHORT_HEIGHT = 360.dp

/** With less of the window than this above the keyboard, the text on a canvas is too small to read. */
private val TYPING_MIN_WINDOW = 320.dp

/** The seven tools and the toolbar's own padding, and the meter under the canvas. */
private val TOOLBAR_LENGTH = 352.dp
private val METER_SPACE = 56.dp
private val TOOL_COLUMN = 64.dp
private val SIDE = 16.dp

/** A window too narrow for a toolbar beside the canvas still gives the canvas a third. */
private const val NARROWEST_CANVAS = 3
private val CANVAS_MAX = 480.dp
private val MEDIUM_WIDTH = 600.dp
private val EXPANDED_WIDTH = 840.dp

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
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = typing || unsaved || state.hasDraft,
        onBackCompleted = {
            when {
                typing -> viewModel.onAction(ImageAction.CancelTyping)
                unsaved -> confirmDiscard = true
                else -> viewModel.saveDraft(close = true)
            }
        },
    )
    if (confirmDiscard) {
        CloseImageDialog(
            canSave = state.canSaveDraft,
            onSave = { viewModel.saveDraft(close = true) },
            onDiscard = viewModel::discardDraft,
            onDismiss = { confirmDiscard = false },
        )
    }
    ImageComposeContent(
        state = state,
        onAction = viewModel::onAction,
        onPickPhoto = pickPhoto,
        onSend = viewModel::send,
        onClose = { if (unsaved) confirmDiscard = true else viewModel.saveDraft(close = true) },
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
    val unreadable = stringResource(Res.string.image_compose_photo_unreadable)
    val action by rememberUpdatedState(onAction)
    val sendFailed = stringResource(Res.string.image_compose_send_failed)
    LaunchedEffect(state.sendFailed) {
        if (state.sendFailed) {
            snackbar.showSnackbar(sendFailed)
            action(ImageAction.SendErrorShown)
        }
    }
    val saveFailed = stringResource(Res.string.image_compose_save_failed)
    LaunchedEffect(state.saveFailed) {
        if (state.saveFailed) {
            snackbar.showSnackbar(saveFailed)
            action(ImageAction.SaveErrorShown)
        }
    }
    LaunchedEffect(state.photoUnreadable) {
        if (state.photoUnreadable) {
            snackbar.showSnackbar(unreadable)
            action(ImageAction.PhotoErrorShown)
        }
    }
    val clearedMessage = stringResource(Res.string.image_compose_cleared)
    val undo = stringResource(Res.string.image_compose_undo)
    // Anything drawn after a clear takes its Undo away, which would otherwise undo that instead.
    LaunchedEffect(cleared, state.sketch.isEmpty) {
        if (!cleared) return@LaunchedEffect
        if (!state.sketch.isEmpty) {
            cleared = false
        } else {
            val result = snackbar.showSnackbar(clearedMessage, actionLabel = undo, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) action(ImageAction.Undo)
            cleared = false
        }
    }
    // The keyboard is padded out here, so that the height is what it leaves of the window.
    BoxWithConstraints(modifier.imePadding()) {
        val cramped = crampedForTyping(state.typing, maxHeight)
        Scaffold(
            modifier = Modifier.editorShortcuts(state, onAction),
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                if (!cramped) {
                    ImageTopBar(state, onAction, onSend, onClose) {
                        onAction(ImageAction.Clear)
                        cleared = true
                    }
                }
            },
        ) { padding ->
            ImageEditor(
                state = state,
                onAction = onAction,
                onPickPhoto = onPickPhoto,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageTopBar(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onSend: () -> Unit,
    onClose: () -> Unit,
    onClear: () -> Unit,
) {
    TopAppBar(
        title = { Text(stringResource(Res.string.image_compose_title)) },
        navigationIcon = {
            IconButton(onClick = onClose) {
                LabelTooltipIcon(MeshtasticIcons.Close, stringResource(Res.string.image_compose_close))
            }
        },
        actions = {
            IconButton(onClick = { onAction(ImageAction.Undo) }, enabled = state.canUndo || state.typing != null) {
                LabelTooltipIcon(MeshtasticIcons.Undo, stringResource(Res.string.image_compose_undo))
            }
            IconButton(onClick = { onAction(ImageAction.Redo) }, enabled = state.canRedo) {
                LabelTooltipIcon(MeshtasticIcons.Redo, stringResource(Res.string.image_compose_redo))
            }
            IconButton(onClick = onClear, enabled = !state.sketch.isEmpty) {
                LabelTooltipIcon(MeshtasticIcons.ClearAll, stringResource(Res.string.image_compose_clear))
            }
            Button(onClick = onSend, enabled = state.canSend) {
                Text(stringResource(Res.string.image_compose_send))
            }
        },
    )
}

/**
 * The canvas, its tools and its meter stay in view and only the panel scrolls: under them on a phone, where the canvas
 * takes at most [CANVAS_SHARE] of the height, and beside them on a wide window. While a caption is typed, the keyboard
 * leaves room for little more than the canvas and the caption's controls, and on a phone on its side not even that.
 */
@Composable
private fun ImageEditor(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    cramped: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val typing = state.typing
        val width = maxWidth - SIDE * 2
        val wide = width >= EXPANDED_WIDTH || (width > maxHeight && width >= MEDIUM_WIDTH)
        val inset = Modifier.padding(horizontal = SIDE)
        when {
            typing != null && cramped -> {
                val frame = state.sketch.frame
                CaptionBar(typing, frame, onAction, inset.fillMaxWidth().padding(vertical = 4.dp))
            }

            wide -> WideEditor(state, onAction, onPickPhoto, width, maxHeight, inset)

            else -> TallEditor(state, onAction, onPickPhoto, maxHeight)
        }
    }
}

@Composable
private fun WideEditor(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val typing = state.typing != null
    val tools = state.tab == ImageTab.Draw && !typing
    // A vertical toolbar must show every tool, or it goes across the top of the panel instead.
    val beside = height >= TOOLBAR_LENGTH + METER_SPACE
    // The canvas column is no wider than the canvas, and leaves the panel room for a toolbar where it can.
    val frame = state.sketch.frame
    val canvasWidth = minOf(CANVAS_MAX, (height - METER_SPACE) * (frame.width / frame.height))
    val column = canvasWidth + if (beside) TOOL_COLUMN + 8.dp else 0.dp
    val canvasColumn = minOf(column, maxOf(width - SIDE - TOOLBAR_LENGTH, width / NARROWEST_CANVAS))
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.width(canvasColumn), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tools && beside) ToolBar(state.tool, onAction, vertical = true)
                val canvas = Modifier.weight(1f, fill = false).sizeIn(maxWidth = CANVAS_MAX)
                EditorCanvas(state, onAction, onPickPhoto, canvas)
            }
            if (!(typing && height < SHORT_HEIGHT)) {
                val meter = Modifier.widthIn(max = CANVAS_MAX).padding(vertical = 8.dp)
                ByteMeter(state.encode, state.maxBytes, state.sketch.photo != null, meter)
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (tools && !beside) {
                ToolBar(state.tool, onAction, vertical = false, Modifier.align(Alignment.CenterHorizontally))
            }
            ImagePanel(state, onAction, onPickPhoto, atScreenStart = false, Modifier.weight(1f))
        }
    }
}

@Composable
private fun TallEditor(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val typing = state.typing != null
    val canvasCap = height * if (typing) TYPING_CANVAS_SHARE else CANVAS_SHARE
    // The toolbar alone takes the whole width, which its seven tools need on a narrow phone.
    val inset = Modifier.padding(horizontal = SIDE)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val capped = inset.sizeIn(maxWidth = CANVAS_MAX, maxHeight = canvasCap)
        EditorCanvas(state, onAction, onPickPhoto, capped)
        if (state.tab == ImageTab.Draw && !typing) {
            ToolBar(state.tool, onAction, vertical = false, Modifier.padding(top = 8.dp))
        }
        if (!typing) ByteMeter(state.encode, state.maxBytes, state.sketch.photo != null, inset.padding(vertical = 8.dp))
        ImagePanel(state, onAction, onPickPhoto, atScreenStart = true, inset.fillMaxWidth().weight(1f))
    }
}

@Composable
private fun EditorCanvas(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ImageCanvas(
        state = state,
        onAction = onAction,
        onPickPhoto = onPickPhoto,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
    )
}

/** The Draw and Photo tabs, and the scrolling controls of the one that is open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImagePanel(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    atScreenStart: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (state.typing == null) Tabs(state.tab, onAction)
        // Each tab keeps its own scroll position.
        key(state.tab) {
            val scroll = rememberScrollState()
            // The selection's buttons are first in the panel, so a new selection scrolls back to them.
            LaunchedEffect(state.selected) { if (state.selected != null) scroll.animateScrollTo(0) }
            val scrolling = Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = 8.dp)
            when (state.tab) {
                ImageTab.Draw -> {
                    val addText = { onAction(ImageAction.StartTyping(Offset(TEXT_INSET, TEXT_INSET))) }
                    DrawPanel(state, onAction, addText, scrolling)
                }

                ImageTab.Photo -> PhotoPanel(state, onAction, onPickPhoto, atScreenStart, scrolling)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Tabs(selected: ImageTab, onAction: (ImageAction) -> Unit) {
    PrimaryTabRow(selectedTabIndex = selected.ordinal) {
        ImageTab.entries.forEach { tab ->
            val name =
                when (tab) {
                    ImageTab.Draw -> Res.string.image_compose_tab_draw
                    ImageTab.Photo -> Res.string.image_compose_tab_photo
                }
            Tab(
                selected = tab == selected,
                onClick = { onAction(ImageAction.SelectTab(tab)) },
                text = { Text(stringResource(name)) },
            )
        }
    }
}
