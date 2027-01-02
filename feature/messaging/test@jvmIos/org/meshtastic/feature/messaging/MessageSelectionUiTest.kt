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

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * Screen-level regression coverage for the selection wiring the message screen carries in [rememberMessageSelectionUi]:
 * a copy with no admitted rows writes no clipboard and keeps the selection, while a copy with admitted rows writes once
 * and clears; a database switch dismisses a pending delete dialog and nothing is dispatched; the confirmation reaches
 * the repository with the ids and row token captured when the dialog was initiated, and a late stale confirmation
 * dispatches nothing against the switch's database.
 *
 * Lifetime is documented on [MessageSelectionUi]: the selection and the dialog acting on it are screen-lifetime state —
 * a process restart starts clean, and an Activity recreation (any configuration change that recreates the screen)
 * clears them too, unlike a same-database list reload, which re-carries the row token and keeps both. Bare local row
 * ids are never restored, so they can never be re-adopted under an unrelated database.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MessageSelectionUiTest {

    // The copy's clipboard write launches through the composition scope, which resolves to Main.
    @BeforeTest fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun resetMain() = Dispatchers.resetMain()

    @Test
    fun copyWithNoAdmittedRowsWritesNoClipboardAndKeepsSelection() = runComposeUiTest {
        val clipboard = RecordingClipboard()
        val sourceA = DatabaseSource()
        // The same database presents rows, but none of them is selected: nothing is admitted, so nothing may be
        // written and the selection must survive.
        val visible = mutableStateOf(listOf<Message?>(message(2, sourceA)))
        val selectionUi = show(clipboard, DeleteRecorder(), mutableStateOf(sourceA), visible)

        selectionUi.selection.toggle(message(1, sourceA))
        waitUntil { onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Copy").performClick()
        waitForIdle()

        assertEquals(0, clipboard.writes.size)
        assertEquals(setOf(1L), selectionUi.selection.selectedIds.value)
    }

    @Test
    fun copyWithAdmittedRowsWritesClipboardOnceAndClearsSelection() = runComposeUiTest {
        val clipboard = RecordingClipboard()
        val sourceA = DatabaseSource()
        val visible = mutableStateOf(listOf<Message?>(message(1, sourceA), message(2, sourceA)))
        val selectionUi = show(clipboard, DeleteRecorder(), mutableStateOf(sourceA), visible)

        selectionUi.selection.toggle(message(1, sourceA))
        waitUntil { onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Copy").performClick()
        waitUntil { clipboard.writes.isNotEmpty() }
        waitForIdle()

        assertEquals(1, clipboard.writes.size)
        // The written text itself is asserted in the JVM-only MessageSelectionUiClipboardTest: reading a clip entry
        // back is a platform API that iOS does not implement, so this shared test pins only the write count.
        assertEquals(emptySet<Long>(), selectionUi.selection.selectedIds.value)
    }

    @Test
    fun databaseSwitchDismissesPendingDeleteAndNothingIsDispatched() = runComposeUiTest {
        val recorder = DeleteRecorder()
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        val selectionUi =
            show(RecordingClipboard(), recorder, published, mutableStateOf(listOf<Message?>(message(1, sourceA))))

        selectionUi.selection.toggle(message(1, sourceA))
        waitUntil { onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Delete").performClick()
        waitUntil { onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty() }

        published.value = sourceB
        waitUntil { onAllNodesWithText("Delete").fetchSemanticsNodes().isEmpty() }
        waitForIdle()

        assertEquals(0, recorder.calls.size)
        assertEquals(emptySet<Long>(), selectionUi.selection.selectedIds.value)
    }

    @Test
    fun deleteConfirmDispatchesTheIdsAndTokenCapturedWhenTheDialogOpened() = runComposeUiTest {
        val recorder = DeleteRecorder()
        val sourceA = DatabaseSource()
        val selectionUi =
            show(
                RecordingClipboard(),
                recorder,
                mutableStateOf<DatabaseSource?>(sourceA),
                mutableStateOf(listOf<Message?>(message(1, sourceA))),
            )

        selectionUi.selection.toggle(message(1, sourceA))
        waitUntil { onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Delete").performClick()
        waitUntil { onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty() }

        // The confirmation acts on what the dialog captured: the selection mutating behind the open dialog
        // (cleared, then re-selected on another uuid of the same database) can neither retag nor extend it.
        selectionUi.selection.toggle(message(1, sourceA))
        selectionUi.selection.toggle(message(2, sourceA))
        onNodeWithText("Delete").performClick()
        waitForIdle()

        assertEquals(1, recorder.calls.size)
        assertEquals(listOf(1L), recorder.calls[0].first)
        assertSame(sourceA, recorder.calls[0].second)
        assertEquals(emptySet<Long>(), selectionUi.selection.selectedIds.value)
    }

    @Test
    fun sameSourceReloadKeepsSelectionAndPendingDeleteWhileRestorationStartsClean() = runComposeUiTest {
        val clipboard = RecordingClipboard()
        val recorder = DeleteRecorder()
        val sourceA = DatabaseSource()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        val visible = mutableStateOf(listOf<Message?>(message(1, sourceA), message(2, sourceA)))
        val harness = SaveRestoreHarness()
        val probe = SaveableProbe()
        var ui: MessageSelectionUi? = null
        setContent {
            MaterialTheme {
                harness.Content {
                    CompositionLocalProvider(LocalClipboard provides clipboard) {
                        val selectionUi =
                            rememberMessageSelectionUi(
                                messageSource = published.value,
                                deleteMessages = recorder::deleteMessages,
                            )
                        ui = selectionUi
                        selectionUi.SelectionTopBar(searching = { false }, visibleSnapshot = { visible.value })
                        selectionUi.DeleteDialogIfPending()
                    }
                    probe.Install()
                }
            }
        }
        waitUntil { ui != null }
        val selectionUi = ui!!
        selectionUi.selection.toggle(message(1, sourceA))
        waitUntil { onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Delete").performClick()
        waitUntil { onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty() }

        // A same-source reload replaces the presented rows under the same token: the selection and the pending
        // delete survive it.
        visible.value = listOf(message(1, sourceA))
        waitForIdle()
        assertEquals(setOf(1L), selectionUi.selection.selectedIds.value)
        waitUntil { onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty() }

        // A configuration change saves the saveable state, disposes the composition, and restores it. The probe is
        // set before the save and must come back from the saved values, proving the cycle really ran both halves:
        // the selection and the pending delete are plain remember state, so a restored composition starts clean and
        // nothing can be dispatched against it.
        probe.set(7)
        waitForIdle()
        assertEquals(7, probe.observed)
        harness.saveAndRestore(this)
        assertEquals(7, probe.observed, "the probe must be restored from saved state, not re-initialized")
        assertEquals(emptySet<Long>(), ui!!.selection.selectedIds.value)
        waitUntil { onAllNodesWithText("Delete").fetchSemanticsNodes().isEmpty() }
        assertEquals(0, recorder.calls.size)
    }

    @Test
    fun copyFollowsAClipboardChangeWithoutResettingTheSelection() = runComposeUiTest {
        val stale = RecordingClipboard()
        val fresh = RecordingClipboard()
        val recorder = DeleteRecorder()
        val sourceA = DatabaseSource()
        val provided = mutableStateOf<Clipboard>(stale)
        val visible = mutableStateOf(listOf<Message?>(message(1, sourceA)))
        var ui: MessageSelectionUi? = null
        setContent {
            CompositionLocalProvider(LocalClipboard provides provided.value) {
                MaterialTheme {
                    val selectionUi =
                        rememberMessageSelectionUi(messageSource = sourceA, deleteMessages = recorder::deleteMessages)
                    ui = selectionUi
                    selectionUi.SelectionTopBar(searching = { false }, visibleSnapshot = { visible.value })
                }
            }
        }
        waitUntil { ui != null }
        ui!!.selection.toggle(message(1, sourceA))
        waitUntil { onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Copy").performClick()
        waitUntil { stale.writes.isNotEmpty() }
        waitForIdle()

        // Re-select before the swap, so the rebuild the new clipboard causes is what must keep the selection.
        ui!!.selection.toggle(message(1, sourceA))
        waitUntil { onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }

        // The platform hands the screen a different clipboard: the holder follows it and the selection survives
        // the rebuild, so the next copy captures through the current clipboard, never the stale one.
        provided.value = fresh
        waitForIdle()
        assertEquals(setOf(1L), ui!!.selection.selectedIds.value)
        onNodeWithContentDescription("Copy").performClick()
        waitUntil { fresh.writes.isNotEmpty() }
        waitForIdle()

        assertEquals(1, stale.writes.size)
        assertEquals(1, fresh.writes.size)
    }

    @Test
    fun lateStaleConfirmationAfterTheSwitchDispatchesNothing() = runComposeUiTest {
        val recorder = DeleteRecorder()
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        val selectionUi =
            show(RecordingClipboard(), recorder, published, mutableStateOf(listOf<Message?>(message(1, sourceA))))

        selectionUi.selection.toggle(message(1, sourceA))
        waitUntil { onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Delete").performClick()
        waitUntil { onAllNodesWithText("Delete").fetchSemanticsNodes().isNotEmpty() }

        published.value = sourceB
        waitUntil { onAllNodesWithText("Delete").fetchSemanticsNodes().isEmpty() }
        // A confirmation captured before the switch, firing late, must not dispatch against the new database. The
        // dialog's confirm callback is confirmDelete itself; the button's captured OnClick cannot be replayed once
        // the node detaches (its click feedback reads CompositionLocals), so the state-level callback is the proof.
        selectionUi.confirmDelete()
        waitForIdle()

        assertEquals(0, recorder.calls.size)
    }

    private fun ComposeUiTest.show(
        clipboard: Clipboard,
        recorder: DeleteRecorder,
        published: State<DatabaseSource?>,
        visible: State<List<Message?>>,
    ): MessageSelectionUi {
        var ui: MessageSelectionUi? = null
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MaterialTheme {
                    val selectionUi =
                        rememberMessageSelectionUi(
                            messageSource = published.value,
                            deleteMessages = recorder::deleteMessages,
                        )
                    ui = selectionUi
                    selectionUi.SelectionTopBar(searching = { false }, visibleSnapshot = { visible.value })
                    selectionUi.DeleteDialogIfPending()
                }
            }
        }
        waitUntil { ui != null }
        return ui!!
    }

    private class RecordingClipboard : Clipboard {
        val writes = mutableListOf<ClipEntry?>()

        private var entry: ClipEntry? = null

        override suspend fun getClipEntry(): ClipEntry? = entry

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            writes += clipEntry
            entry = clipEntry
        }
    }

    private class DeleteRecorder {
        val calls = mutableListOf<Pair<List<Long>, DatabaseSource?>>()

        fun deleteMessages(ids: List<Long>, source: DatabaseSource?) = calls.add(ids to source)
    }

    private fun message(number: Long, source: DatabaseSource?) = Message(
        text = "message $number",
        time = "10:00",
        fromLocal = false,
        status = MessageStatus.RECEIVED,
        snr = 2.5f,
        rssi = -90,
        hopsAway = 0,
        uuid = number,
        receivedTime = 0L,
        node = NodePreviewParameterProvider().minnieMouse,
        read = true,
        routingError = 0,
        packetId = number.toInt(),
        emojis = emptyList(),
        replyId = null,
        source = source,
    )
}
