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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_close
import org.meshtastic.core.resources.image_compose_photo_unreadable
import org.meshtastic.core.resources.image_compose_send
import org.meshtastic.core.resources.image_compose_title
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.util.rememberOpenFileLauncher

/** Where a text goes when it was not placed by a tap. */
private const val TEXT_INSET = 16f

/** Composes an im4 image for one conversation. */
@Composable
fun ImageComposeScreen(viewModel: ImageComposeViewModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pickPhoto = rememberOpenFileLauncher { uri -> uri?.let(viewModel::pickPhoto) }
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(state.sent) { if (state.sent) close() }
    ImageComposeContent(
        state = state,
        onAction = viewModel::onAction,
        onPickPhoto = { pickPhoto("image/*") },
        onSend = viewModel::send,
        onClose = onClose,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageComposeContent(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onPickPhoto: () -> Unit,
    onSend: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var textX by rememberSaveable { mutableStateOf<Float?>(null) }
    var textY by rememberSaveable { mutableStateOf(TEXT_INSET) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val unreadable = stringResource(Res.string.image_compose_photo_unreadable)
    val action by rememberUpdatedState(onAction)
    LaunchedEffect(state.photoUnreadable) {
        if (state.photoUnreadable) {
            snackbar.showSnackbar(unreadable)
            action(ImageAction.PhotoErrorShown)
        }
    }
    fun addTextAt(at: Offset) {
        textX = at.x
        textY = at.y
    }
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.image_compose_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(MeshtasticIcons.Close, stringResource(Res.string.image_compose_close))
                    }
                },
                actions = {
                    TextButton(onClick = onSend, enabled = state.canSend) {
                        Text(stringResource(Res.string.image_compose_send))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.weight(1f, fill = false).widthIn(max = 480.dp)) {
                ImageCanvas(
                    state = state,
                    onAction = onAction,
                    onTextAt = ::addTextAt,
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
            }
            ByteMeter(state.encode, state.maxBytes, Modifier.padding(vertical = 8.dp))
            ImageComposeControls(
                state = state,
                onAction = onAction,
                onPickPhoto = onPickPhoto,
                onAddText = { addTextAt(Offset(TEXT_INSET, TEXT_INSET)) },
                onClear = { confirmClear = true },
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            )
        }
    }
    textX?.let { x ->
        ImageTextDialog(
            at = Offset(x, textY),
            argb = state.argb,
            onAdd = { onAction(ImageAction.Add(it)) },
            onDismiss = { textX = null },
        )
    }
    if (confirmClear) {
        ClearImageDialog(onClear = { onAction(ImageAction.Clear) }, onDismiss = { confirmClear = false })
    }
}
