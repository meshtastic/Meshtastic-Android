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
import androidx.compose.ui.unit.dp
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
private val CANVAS_MAX = 480.dp
private val PANEL_WIDTH = 360.dp
private val MEDIUM_WIDTH = 600.dp
private val EXPANDED_WIDTH = 840.dp

/** Composes an im4 image for one conversation. */
@Composable
fun ImageComposeScreen(viewModel: ImageComposeViewModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pickPhoto = rememberImagePicker(viewModel::pickPhoto)
    val close by rememberUpdatedState(onClose)
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.sent) { if (state.sent) close() }
    val typing = state.typing != null
    val unsaved = !state.sketch.isEmpty || state.typing?.draft?.text?.isNotBlank() == true
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = typing || unsaved,
        onBackCompleted = { if (typing) viewModel.onAction(ImageAction.CancelTyping) else confirmDiscard = true },
    )
    if (confirmDiscard) {
        DiscardImageDialog(onDiscard = onClose, onDismiss = { confirmDiscard = false })
    }
    ImageComposeContent(
        state = state,
        onAction = viewModel::onAction,
        onPickPhoto = pickPhoto,
        onSend = viewModel::send,
        onClose = { if (unsaved) confirmDiscard = true else onClose() },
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
    Scaffold(
        modifier = modifier.editorShortcuts(state, onAction),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            ImageTopBar(state, onAction, onSend, onClose) {
                onAction(ImageAction.Clear)
                cleared = true
            }
        },
    ) { padding ->
        ImageEditor(
            state = state,
            onAction = onAction,
            onPickPhoto = onPickPhoto,
            modifier =
            Modifier.fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .padding(horizontal = 16.dp),
        )
    }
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
            IconButton(onClick = { onAction(ImageAction.Undo) }, enabled = state.canUndo) {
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
 * leaves room for little more than the canvas and the caption's controls.
 */
@Composable
private fun ImageEditor(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val typing = state.typing != null
    val tools = state.tab == ImageTab.Draw && !typing
    val addText = { onAction(ImageAction.StartTyping(Offset(TEXT_INSET, TEXT_INSET))) }
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= EXPANDED_WIDTH || (maxWidth > maxHeight && maxWidth >= MEDIUM_WIDTH)
        val panelWidth = minOf(PANEL_WIDTH, maxWidth / 2)
        val canvasCap = maxHeight * if (typing) TYPING_CANVAS_SHARE else CANVAS_SHARE
        val short = maxHeight < SHORT_HEIGHT
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (tools) ToolBar(state.tool, onAction, vertical = true)
                        val canvas = Modifier.weight(1f, fill = false).sizeIn(maxWidth = CANVAS_MAX)
                        EditorCanvas(state, onAction, onPickPhoto, canvas)
                    }
                    if (!(typing && short)) {
                        val meter = Modifier.widthIn(max = CANVAS_MAX).padding(vertical = 8.dp)
                        ByteMeter(state.encode, state.maxBytes, meter)
                    }
                }
                val beside = Modifier.width(panelWidth).fillMaxHeight()
                ImagePanel(state, onAction, onPickPhoto, addText, atScreenStart = false, modifier = beside)
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val capped = Modifier.sizeIn(maxWidth = CANVAS_MAX, maxHeight = canvasCap)
                EditorCanvas(state, onAction, onPickPhoto, capped)
                if (tools) ToolBar(state.tool, onAction, vertical = false, Modifier.padding(top = 8.dp))
                if (!typing) ByteMeter(state.encode, state.maxBytes, Modifier.padding(vertical = 8.dp))
                val under = Modifier.fillMaxWidth().weight(1f)
                ImagePanel(state, onAction, onPickPhoto, addText, atScreenStart = true, modifier = under)
            }
        }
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
    onAddText: () -> Unit,
    atScreenStart: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (state.typing == null) Tabs(state.tab, onAction)
        // Each tab keeps its own scroll position.
        key(state.tab) {
            val scrolling = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)
            when (state.tab) {
                ImageTab.Draw -> DrawPanel(state, onAction, onAddText, scrolling)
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
