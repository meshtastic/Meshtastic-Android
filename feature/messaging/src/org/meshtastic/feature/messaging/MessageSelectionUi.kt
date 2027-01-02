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
package org.meshtastic.feature.messaging

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.ui.util.createClipEntry
import org.meshtastic.feature.messaging.component.ActionModeTopBar
import org.meshtastic.feature.messaging.component.DeleteMessageDialog
import org.meshtastic.feature.messaging.component.MessageMenuAction

/**
 * The message screen's selection flow: the screen-lifetime [MessageSelection], the delete confirmation that captures
 * what it may act on, the selection bar, and the clipboard copy.
 *
 * The selection and the dialog acting on it are screen-lifetime state: nothing is saved or restored, so a process
 * restart starts clean instead of re-adopting rows a fresh process never displayed, and an Activity recreation — any
 * configuration change that recreates the screen — clears them too, unlike a same-database list reload, which
 * re-carries the row token and keeps both. Bare local row ids are never restored, so they can never be re-adopted under
 * an unrelated database. The published token invalidates only: a database switch drops the selection and any pending
 * delete dialog, and never labels rows. A copy joins only rows the visible snapshot carries whose own token matches
 * both the selection and the published one, and writes the clipboard only when that result is non-empty. A delete
 * confirm dispatches the ids and row token captured when the dialog was initiated; the repository re-verifies that
 * token against the database it admits the write to.
 */
internal class MessageSelectionUi(
    val selection: MessageSelection,
    private val pendingDelete: MutableState<Pair<List<Long>, DatabaseSource?>?>,
    private val showDeleteDialog: MutableState<Boolean>,
    private val clipboard: Clipboard,
    private val scope: CoroutineScope,
    private val deleteMessages: (List<Long>, DatabaseSource?) -> Unit,
) {
    /** Whether any row is selected; the screen gates the bar and the fallback top bars on it. */
    val inSelectionMode: Boolean
        get() = selection.selectedIds.value.isNotEmpty()

    /** The selection-mode bar. The screen renders it in its top bar slot only while [inSelectionMode]. */
    @Composable
    fun SelectionTopBar(searching: () -> Boolean, visibleSnapshot: () -> List<Message?>) {
        ActionModeTopBar(
            selectedCount = selection.selectedIds.value.size,
            onAction = { action -> onMenuAction(action, visibleSnapshot, searching) },
        )
    }

    /** The delete confirmation, shown exactly while a delete is pending and neither confirmed nor dismissed. */
    @Composable
    fun DeleteDialogIfPending() {
        if (showDeleteDialog.value) {
            pendingDelete.value?.let { (ids, token) ->
                DeleteMessageDialog(
                    count = ids.size,
                    // The confirmation acts on the ids and the row token captured when the dialog was initiated, so
                    // whatever changed meanwhile cannot extend it; the repository re-verifies the token.
                    onConfirm = ::confirmDelete,
                    onDismiss = ::dismissDelete,
                )
            }
        }
    }

    /** Dispatches the ids and row token captured when the dialog was initiated, then closes the dialog. */
    fun confirmDelete() {
        pendingDelete.value?.let { (ids, token) ->
            deleteMessages(ids, token)
            selection.clear()
            showDeleteDialog.value = false
        }
    }

    /** Drops the pending delete without acting on it. */
    fun dismissDelete() {
        pendingDelete.value = null
        showDeleteDialog.value = false
    }

    private fun onMenuAction(
        action: MessageMenuAction,
        visibleSnapshot: () -> List<Message?>,
        searching: () -> Boolean,
    ) {
        when (action) {
            MessageMenuAction.ClipboardCopy -> {
                // Copy joins only rows the snapshot itself carries whose own token matches both the selection and
                // the published one — a plain snapshot read, no database query, no row list allocated until it acts.
                val copiedText = selection.copyText(visibleSnapshot().filterNotNull(), searching())
                // Only a non-empty copy writes: an empty result means no admitted row matched, so nothing is copied
                // and the selection stays as it is.
                if (copiedText.isNotEmpty()) {
                    scope.launch { clipboard.setClipEntry(createClipEntry(copiedText, copiedText)) }
                    selection.clear()
                }
            }

            MessageMenuAction.Delete -> {
                // Capture the initiating ids and their row token now; a database switch while the dialog is open
                // leaves a superseded token that the repository refuses.
                pendingDelete.value = selection.selectedIds.value.toList() to selection.deleteToken()
                showDeleteDialog.value = true
            }

            MessageMenuAction.Dismiss -> selection.clear()

            MessageMenuAction.SelectAll ->
                // Selects every loaded row under the one token they all carry, or deselects them.
                selection.toggleSelectAll(visibleSnapshot().filterNotNull())
        }
    }
}

/** Owns the message screen's selection flow (see [MessageSelectionUi] for the lifetime rules). */
@Composable
internal fun rememberMessageSelectionUi(
    messageSource: DatabaseSource?,
    deleteMessages: (List<Long>, DatabaseSource?) -> Unit,
): MessageSelectionUi {
    val selection = remember { MessageSelection() }
    val pendingDelete = remember { mutableStateOf<Pair<List<Long>, DatabaseSource?>?>(null) }
    val showDeleteDialog = remember { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val currentDeleteMessages by rememberUpdatedState(deleteMessages)

    // The published token invalidates only: a database switch drops the selection and any pending delete dialog,
    // while a same-database reload re-carries its token and keeps them. It never labels rows.
    LaunchedEffect(messageSource) {
        if (selection.onSourcePublished(messageSource)) {
            pendingDelete.value = null
            showDeleteDialog.value = false
        }
    }

    // Keyed on the clipboard so a clipboard handed to the screen later is used for later copies while the
    // independently remembered selection and pending delete survive the rebuild.
    return remember(clipboard) {
        MessageSelectionUi(
            selection = selection,
            pendingDelete = pendingDelete,
            showDeleteDialog = showDeleteDialog,
            clipboard = clipboard,
            scope = scope,
            // Reads the latest dispatch target at every confirm, so the once-remembered holder never holds a stale
            // reference to a screen whose contact (and with it the captured event handler) has changed.
            deleteMessages = { ids, token -> currentDeleteMessages(ids, token) },
        )
    }
}
