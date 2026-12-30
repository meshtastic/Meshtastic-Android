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

import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4Encoder
import org.meshtastic.kim4.Im4Look
import org.meshtastic.kim4.im4Sketch
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DIRECT_KEY = "x01/0!abcd1234"
private const val INK = 0xFF000000.toInt()

private class MemoryDrafts : ImageDraftStore {
    val files = mutableMapOf<String, ByteArray>()
    var full = false
    override val keeps = true

    override suspend fun read(key: String) = files[key]

    override suspend fun write(key: String, bytes: ByteArray): Boolean {
        if (!full) files[key] = bytes
        return !full
    }

    override suspend fun delete(key: String) {
        files -= key
    }

    override fun observe(key: String) = flowOf(key in files)

    // Everything else counts as old, so a sweep that is not told which draft is open would lose it.
    override suspend fun sweep(keeping: String) {
        files.keys.retainAll(setOf(keeping))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ImageDraftTest : ImageComposeViewModelFixture() {
    private val drafts = MemoryDrafts()

    private val small = im4Sketch(SKETCH_SIDE, SKETCH_SIDE) { dot(10f, 10f, INK, 10f) }

    private fun open(): ImageComposeViewModel {
        draftStore = drafts
        return viewModel(encoder = { _, options -> Im4Encoder.start(small, options) })
    }

    private val sketch =
        ImageSnapshot(
            items =
            listOf(
                SketchItem.Stroke(listOf(Offset(1f, 2f), Offset(3f, 4f)), INK, WIDTH_THIN, fill = true),
                SketchItem.Line(Offset(5f, 6f), Offset(7f, 8f), INK, WIDTH_THICK, arrow = true),
                SketchItem.Box(Offset(9f, 10f), Offset(11f, 12f), INK, WIDTH_MEDIUM, ellipse = true, fill = false),
                SketchItem.Label("Camp \u00e9", Offset(13f, 14f), TEXT_LARGE, INK, -1, 90f, Im4Align.Right, 71f),
            ),
            photo = ArgbPhoto(2, 1, intArrayOf(INK, -1)),
            quarterTurns = 3,
            transform = PhotoTransform(zoom = 2f, centerX = 0.25f, centerY = 0.75f),
            adjust = PhotoAdjust(brightness = 0.1f, contrast = -0.2f, saturation = 0.3f),
            shape = ImageShape.Portrait,
            look = Im4Look.LineArt,
            band = 2,
        )

    @Test
    fun aDraftBringsBackEverythingKept() {
        val restored = assertNotNull(decodeDraft(encodeDraft(sketch)))

        val photo = assertNotNull(restored.photo)
        assertEquals(2 to 1, photo.width to photo.height)
        assertContentEquals(intArrayOf(INK, -1), photo.argb)
        assertEquals(sketch, restored.copy(photo = sketch.photo))
    }

    @Test
    fun aDamagedOrUnknownDraftIsDeletedRatherThanOpened() = run {
        val bytes = encodeDraft(sketch)
        val unknown = bytes.copyOf().also { it[4] = 99 }
        val damaged = listOf(unknown, bytes.copyOf(bytes.size - 1), bytes + 0, byteArrayOf())
        damaged.forEach { assertNull(decodeDraft(it)) }

        drafts.files[DIRECT_KEY] = unknown
        val viewModel = open()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.sketch.isEmpty)
        assertFalse(viewModel.state.value.restoring)
        assertTrue(drafts.files.isEmpty())
    }

    @Test
    fun aSavedCaptionStillBeingTypedComesBackInTheNextEditor() = run {
        val first = open()
        first.onAction(ImageAction.StartTyping(Offset(16f, 16f)))
        first.onAction(ImageAction.Type(checkNotNull(first.state.value.typing).draft.copy(text = "hi")))
        // Saved before the stored draft has been looked for, which must not delete or lose anything.
        first.saveDraft(close = true)
        advanceUntilIdle()
        assertTrue(first.state.value.closed)

        val next = open()
        advanceUntilIdle()

        assertEquals("hi", (next.state.value.sketch.items.single() as SketchItem.Label).text)
        assertTrue(next.state.value.hasDraft)
    }

    @Test
    fun aDiscardedOrSentImageLeavesNoDraftEvenWhenTheAppThenGoesAway() = run {
        listOf<(ImageComposeViewModel) -> Unit>({ it.discardDraft() }, { it.send() }).forEach { finish ->
            drafts.files[DIRECT_KEY] = encodeDraft(ImageSnapshot(items = sketch.items.take(1)))
            val viewModel = open()
            advanceUntilIdle()

            finish(viewModel)
            advanceUntilIdle()
            viewModel.saveDraft()
            advanceUntilIdle()

            assertTrue(drafts.files.isEmpty())
        }
    }

    @Test
    fun theDiscardOfferedOnClosingDeletesTheDraft() = run {
        val viewModel = open()
        viewModel.add(dot(1f))
        viewModel.saveDraft(close = true)
        advanceUntilIdle()
        assertNotNull(drafts.files[DIRECT_KEY])

        snackbarActions.single()()
        advanceUntilIdle()

        assertTrue(drafts.files.isEmpty())
    }

    @Test
    fun closingInTheMiddleOfASendStillSendsAndKeepsNoDraft() = run {
        val viewModel = open()
        viewModel.add(dot(1f))
        advanceUntilIdle()

        viewModel.send()
        viewModel.saveDraft(close = true)
        viewModel.viewModelScope.cancel()
        advanceUntilIdle()

        assertEquals(1, sent.size)
        assertTrue(snackbarActions.isEmpty())
        assertTrue(drafts.files.isEmpty())
    }

    @Test
    fun aDraftThatCannotBeWrittenKeepsTheEditorOpen() = run {
        drafts.full = true
        val viewModel = open()
        viewModel.add(dot(1f))

        viewModel.saveDraft(close = true)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.closed)
        assertTrue(viewModel.state.value.saveFailed)
    }

    @Test
    fun theDraftIsStillWrittenWhenTheEditorIsGoneBeforeTheSaveRuns() = run {
        val viewModel = open()
        viewModel.add(dot(1f))
        advanceUntilIdle()

        viewModel.saveDraft()
        viewModel.viewModelScope.cancel()
        advanceUntilIdle()

        assertNotNull(drafts.files[DIRECT_KEY])
    }
}
