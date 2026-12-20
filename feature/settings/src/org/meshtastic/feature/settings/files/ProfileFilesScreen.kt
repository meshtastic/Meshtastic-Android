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
package org.meshtastic.feature.settings.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.config_files
import org.meshtastic.core.resources.config_files_device
import org.meshtastic.core.resources.config_files_dirty
import org.meshtastic.core.resources.config_files_discard
import org.meshtastic.core.resources.config_files_intro
import org.meshtastic.core.resources.config_files_invalid
import org.meshtastic.core.resources.config_files_new
import org.meshtastic.core.resources.config_files_picker
import org.meshtastic.core.resources.config_files_read
import org.meshtastic.core.resources.config_files_save_hint
import org.meshtastic.core.resources.config_files_saved
import org.meshtastic.core.resources.config_files_secret
import org.meshtastic.core.resources.config_files_size
import org.meshtastic.core.resources.config_files_unavailable
import org.meshtastic.core.resources.config_files_unsupported
import org.meshtastic.core.resources.config_files_write
import org.meshtastic.core.resources.discard_changes
import org.meshtastic.core.resources.export_configuration
import org.meshtastic.core.resources.import_configuration
import org.meshtastic.core.resources.save
import org.meshtastic.core.ui.component.EmptyState
import org.meshtastic.core.ui.component.MainAppBar
import org.meshtastic.core.ui.component.MeshtasticDialog
import org.meshtastic.core.ui.icon.FolderOpen
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.util.rememberOpenFileLauncher
import org.meshtastic.core.ui.util.rememberSaveFileLauncher

@Composable
internal fun ProfileFilesScreen(modifier: Modifier = Modifier, viewModel: ProfileFilesViewModel = metroViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val openFile = rememberOpenFileLauncher { uri -> uri?.let(viewModel::importFile) }
    val saveFile = rememberSaveFileLauncher(viewModel::save)
    val draft = state.draft
    if (draft == null) {
        ProfileStart(
            state = state,
            onImport = { safeCatching { openFile("*/*") }.onFailure { viewModel.pickerFailed() } },
            onDevice = viewModel::fromDevice,
            onNew = viewModel::newFile,
            modifier = modifier,
        )
    } else {
        key(draft.document) {
            ProfileEditor(
                draft = draft,
                state = state,
                onClose = viewModel::close,
                onEdit = viewModel::edit,
                onSave = {
                    if (viewModel.prepareSave()) {
                        safeCatching { saveFile("profile.cfg", "application/octet-stream") }
                            .onFailure { viewModel.pickerFailed() }
                    }
                },
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun ProfileStart(
    state: ProfileState,
    onImport: () -> Unit,
    onDevice: () -> Unit,
    onNew: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(modifier = modifier) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center,
        ) {
            EmptyState(
                icon = MeshtasticIcons.FolderOpen,
                title = stringResource(Res.string.config_files),
                supportingText = stringResource(Res.string.config_files_intro),
                modifier = Modifier.widthIn(max = 480.dp),
                action = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProfileStatus(state)
                        Button(onClick = onImport, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(Res.string.import_configuration))
                        }
                        OutlinedButton(onClick = onDevice, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(Res.string.config_files_device))
                        }
                        TextButton(onClick = onNew, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(Res.string.config_files_new))
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun ProfileEditor(
    draft: ProfileDraft,
    state: ProfileState,
    onClose: () -> Unit,
    onEdit: (ProfileField, String?) -> Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var path by remember { mutableStateOf(emptyList<String>()) }
    var discard by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    val group =
        remember(path, draft) {
            path.fold(ProfileField(value = draft.fields)) { branch, name ->
                branch.children().single { it.name == name }
            }
        }
    val back: () -> Unit = {
        when {
            path.isNotEmpty() -> path = path.dropLast(1)
            draft.dirty -> discard = true
            else -> onClose()
        }
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = !state.busy,
        onBackCompleted = back,
    )
    Scaffold(
        modifier = modifier,
        topBar = {
            MainAppBar(
                title = if (path.isEmpty()) stringResource(Res.string.config_files) else group.label(),
                subtitle = if (draft.dirty) stringResource(Res.string.config_files_dirty) else null,
                canNavigateUp = !state.busy,
                onNavigateUp = back,
                ourNode = null,
                showNodeChip = false,
                onClickChip = {},
                actions = {
                    TextButton(onClick = { export = true }, enabled = !state.busy && draft.fields.isNotEmpty()) {
                        Text(stringResource(Res.string.save))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ProfileStatus(state)
            key(path) {
                LazyColumn(Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
                    items(group.children(), key = { it.name }) { field ->
                        ProfileRow(
                            field,
                            group.type.serialName,
                            !state.busy,
                            onNavigate = { path = field.path },
                            onEdit = onEdit,
                        )
                    }
                }
            }
        }
    }
    if (discard) DiscardDialog(onDismiss = { discard = false }, onClose = onClose)
    if (export) ExportDialog(onDismiss = { export = false }, onSave = onSave)
}

@Composable
private fun DiscardDialog(onDismiss: () -> Unit, onClose: () -> Unit) {
    MeshtasticDialog(
        titleRes = Res.string.config_files_discard,
        confirmTextRes = Res.string.discard_changes,
        onDismiss = onDismiss,
        onConfirm = onClose,
    )
}

@Composable
private fun ExportDialog(onDismiss: () -> Unit, onSave: () -> Unit) {
    MeshtasticDialog(
        titleRes = Res.string.export_configuration,
        message =
        stringResource(Res.string.config_files_save_hint) + "\n\n" + stringResource(Res.string.config_files_secret),
        confirmTextRes = Res.string.save,
        onDismiss = onDismiss,
        onConfirm = {
            onDismiss()
            onSave()
        },
    )
}

@Composable
private fun ProfileStatus(state: ProfileState) {
    if (state.busy) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    } else {
        state.notice?.let { ProfileMessage(it) }
    }
}

@Composable
private fun ProfileMessage(notice: ProfileNotice) {
    val resource =
        when (notice) {
            ProfileNotice.READ_FAILED -> Res.string.config_files_read
            ProfileNotice.TOO_LARGE -> Res.string.config_files_size
            ProfileNotice.INVALID -> Res.string.config_files_invalid
            ProfileNotice.UNSUPPORTED -> Res.string.config_files_unsupported
            ProfileNotice.UNAVAILABLE -> Res.string.config_files_unavailable
            ProfileNotice.PICKER_FAILED -> Res.string.config_files_picker
            ProfileNotice.WRITE_FAILED -> Res.string.config_files_write
            ProfileNotice.SAVED -> Res.string.config_files_saved
        }
    Text(
        stringResource(resource),
        modifier = Modifier.padding(16.dp),
        color =
        if (notice == ProfileNotice.SAVED) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
    )
}
