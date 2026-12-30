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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.FileService
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.kim4.ExperimentalIm4Api
import org.meshtastic.kim4.Im4Carrier
import org.meshtastic.kim4.Im4EncodeResult
import org.meshtastic.kim4.Im4EncodeSession
import org.meshtastic.kim4.Im4PacketBudget

private const val DEBOUNCE_MILLIS = 150L
private const val PHOTO_SIDE = 2048
private const val MAX_FILE_BYTES = 32L * 1024 * 1024

private const val OPAQUE = 0xFF000000.toInt()

private suspend fun FileService.readPhoto(uri: CommonUri): ArgbPhoto? = safeCatching {
    var photo: ArgbPhoto? = null
    readAtMost(uri, MAX_FILE_BYTES + 1) { source ->
        if (!source.request(MAX_FILE_BYTES + 1)) photo = decodePhoto(source.readByteArray(), PHOTO_SIDE)
    }
    photo
}
    .getOrNull()

/** The most bytes an image to [contactKey] may take. A channel message stays small enough to be signed. */
@OptIn(ExperimentalIm4Api::class)
private fun imageByteBudget(contactKey: String, reply: Boolean): Int {
    val carrier =
        if (ContactKey(contactKey).address is NodeAddress.Broadcast) {
            Im4Carrier.SignedBroadcast
        } else {
            Im4Carrier.Authenticated
        }
    return Im4PacketBudget.maxIm4Bytes(carrier, reply, base = false)
}

@AssistedInject
class ImageComposeViewModel(
    @Assisted private val contactKey: String,
    @Assisted private val replyId: Int?,
    private val fileService: FileService,
    private val sender: PacketMediaSender,
    private val encoder: SketchEncoder = RestartingEncoder,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    radioPrefs: RadioPrefs,
    private val appScope: ApplicationCoroutineScope,
    private val memory: ImageEditorMemory,
    draftStore: ImageDraftStore = NoImageDrafts(),
) : ViewModel() {
    private val mutableState =
        MutableStateFlow(
            ImageComposeUiState(
                maxBytes = imageByteBudget(contactKey, replyId != null),
                restoring = draftStore.keeps,
            )
                .withBrush(memory.uiPrefs),
        )
    internal val state: StateFlow<ImageComposeUiState> = mutableState.asStateFlow()

    private val history = ImageHistory()
    private val encodes = EncodeChain(encoder)
    private var encodeJob: Job? = null
    private var pickJob: Job? = null
    private val drafts = ImageDraftKeeper(draftStore, radioPrefs, contactKey, dispatcher)
    private val outbox =
        // A send outlives the editor, which may be closed in the middle of it.
        ImageOutbox(mutableState, appScope, { sender.sendIm4(it, contactKey, replyId) }, drafts::drop)
    private val restoring: Job = viewModelScope.launch {
        try {
            val canSave = drafts.canKeep()
            mutableState.update { it.copy(canSaveDraft = canSave) }
            val sketch = drafts.load() ?: return@launch
            mutableState.update { it.copy(hasDraft = true) }
            // Anything drawn while it was being read wins.
            if (state.value.sketch.isEmpty && state.value.typing == null) show(sketch)
        } finally {
            mutableState.update { it.copy(restoring = false) }
        }
    }

    init {
        viewModelScope.launch { encoder.previewLooks(mutableState, dispatcher) }
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { memory.uiPrefs.keepBrush(mutableState) }
        viewModelScope.launch { mutableState.filter { it.sendQueued }.collect { outbox.flush() } }
    }

    internal fun onAction(action: ImageAction) {
        if (state.value.typing != null && action == ImageAction.Undo) {
            // Takes back the typing and nothing before it. Redo brings the caption back.
            val before = state.value.sketch
            onAction(ImageAction.FinishTyping)
            if (state.value.sketch == before) return
        }
        if (state.value.typing != null && action !is ImageAction.WhileTyping) onAction(ImageAction.FinishTyping)
        val inGesture =
            action is ImageAction.Held || action is ImageAction.ShowGuides || action == ImageAction.GestureCancel
        if (!inGesture && history.endDrag(state.value.sketch)) {
            mutableState.update { it.copy(canUndo = true, canRedo = false) }
        }
        when (action) {
            // Picking what is marked keeps a remembered band that is not on offer, and records nothing.
            is ImageAction.Choose ->
                if (
                    action.encoding !== state.value.marked &&
                    colorBand(action.encoding.photoColors) != state.value.sketch.band
                ) {
                    perform(action)
                }

            is ImageAction.Held -> hold(action)

            ImageAction.GestureCancel -> history.cancelDrag()?.let(::show)

            ImageAction.Undo -> restore(history.undo(state.value.sketch))

            ImageAction.Redo -> restore(history.redo(state.value.sketch))

            else -> perform(action)
        }
    }

    /** Applies [action], as one undo step when it changes the sketch. */
    private fun perform(action: ImageAction) {
        val before = state.value.sketch
        val after = state.value.applied(action).sketch
        mutableState.update {
            val next = it.applied(action)
            // A caption begun after Send belongs in the image.
            next.copy(sketch = before, sendQueued = next.sendQueued && next.typing == null)
        }
        if (after == before) return
        history.record(before)
        show(after)
    }

    /** Shows a change that a gesture is still making. */
    private fun hold(action: ImageAction.Held) {
        val sketch = state.value.sketch
        val origin = history.startDrag(sketch)
        val next =
            when (action) {
                is ImageAction.Slide -> action.change.applyTo(sketch)

                is ImageAction.Erase ->
                    state.value.itemAt(action.at)?.let { index ->
                        mutableState.update { it.copy(selected = null) }
                        ImageAction.Delete(index).applyTo(sketch)
                    }

                else -> state.value.selected?.let { sketch.held(origin, it, action) }
            }
        next?.let(::show)
    }

    internal fun pickPhoto(uri: CommonUri) {
        pickJob?.cancel()
        mutableState.update { it.copy(photoLoading = true, sendQueued = false) }
        pickJob = viewModelScope.launch {
            val photo = withContext(dispatcher) { fileService.readPhoto(uri) }
            // The draft would lose to a photo that is there first.
            restoring.join()
            mutableState.update { it.copy(photoLoading = false, photoUnreadable = photo == null) }
            photo?.let(::setPhoto)
        }
    }

    internal fun setPhoto(photo: ArgbPhoto) {
        onAction(ImageAction.SetPhoto(photo))
        onAction(ImageAction.SelectTool(ImageTool.Photo))
    }

    /** Finishes an open caption and sends the image as soon as its sketch fits. */
    internal fun send() {
        if (state.value.typing != null) onAction(ImageAction.FinishTyping)
        if (!state.value.canSend || !sender.isAvailable) return
        mutableState.update { it.copy(sendQueued = true) }
        outbox.flush()
    }

    /** Keeps what is here, the open caption included, as the conversation's draft. [close] then lets the editor go. */
    internal fun saveDraft(close: Boolean = false) {
        if (close) mutableState.update { it.copy(sendQueued = false) }
        // Not viewModelScope: the app going to the background can take this entry with it before the draft is written.
        appScope.launch {
            // Until the draft has been read, an empty editor would delete it.
            restoring.join()
            val sketch = state.value.applied(ImageAction.FinishTyping).sketch
            // A read that was cut short has shown nothing, which must not pass for an emptied editor.
            if (restoring.isCancelled && sketch.isEmpty) return@launch
            val kept = drafts.keep(sketch)
            if (!close) return@launch
            val unsent = state.value.run { !sending && !sent }
            if (kept && unsent && !sketch.isEmpty) memory.offerDiscard { appScope.launch { drafts.drop() } }
            mutableState.update { if (kept) it.copy(closed = true) else it.copy(saveFailed = true) }
        }
    }

    internal fun discardDraft() {
        mutableState.update { it.copy(sendQueued = false) }
        viewModelScope.launch {
            drafts.drop()
            mutableState.update { it.copy(closed = true) }
        }
    }

    override fun onCleared() {
        forgetTurnedPhoto()
    }

    private fun restore(sketch: ImageSnapshot?) {
        if (sketch == null) return
        mutableState.update { it.copy(selected = null) }
        show(sketch)
    }

    private fun show(sketch: ImageSnapshot) {
        val old = state.value.sketch
        mutableState.update {
            it.showing(sketch)
                .copy(canUndo = history.canUndo, canRedo = history.canRedo, sendQueued = it.sendQueued && sketch == old)
        }
        if (sketch.sameImage(old)) return
        encodeJob?.cancel()
        if (sketch.isEmpty) return
        encodeJob = viewModelScope.launch {
            delay(DEBOUNCE_MILLIS)
            withContext(dispatcher) {
                encodes.run(sketch, state.value.maxBytes) { session ->
                    // An encode that was overtaken by an edit can still be inside a step when it is canceled.
                    mutableState.update {
                        if (it.sketch.sameImage(sketch)) it.published(session) else it
                    }
                }
            }
        }
    }

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ManualViewModelAssistedFactory {
        fun create(contactKey: String, replyId: Int?): ImageComposeViewModel
    }
}

/**
 * [this] sketch with the gesture [action] applied to item [index]. Handles and pinches are measured from [origin], so
 * that the limits on size do not pile up over a gesture.
 */
private fun ImageSnapshot.held(origin: ImageSnapshot, index: Int, action: ImageAction.Held): ImageSnapshot? {
    val item = origin.items.getOrNull(index) ?: return null
    return when (action) {
        is ImageAction.Drag -> items.getOrNull(index)?.let { replacing(index, it.moved(action.by)) }

        is ImageAction.DragHandle ->
            replacing(index, item.resized(action.handle, action.to, origin.boundsOf(index), frame))

        is ImageAction.Pinch -> replacing(index, item.scaled(action.factor, origin.boundsOf(index), frame))

        is ImageAction.Slide,
        is ImageAction.Erase,
        -> null
    }
}

/** The state that shows [sketch], before anything has been encoded for it. */
private fun ImageComposeUiState.showing(sketch: ImageSnapshot): ImageComposeUiState {
    if (sketch.sameImage(this.sketch)) {
        val fits = encode as? EncodeState.Fits
        val picked = offered.ofBand(sketch.band)
        return copy(sketch = sketch, encode = if (fits != null && picked != null) fits.copy(picked) else encode)
    }
    return copy(
        sketch = sketch,
        encode = if (sketch.isEmpty) EncodeState.Empty else EncodeState.Working(preview = encode.preview),
        offered = if (sketch.photo === this.sketch.photo) offered else emptyList(),
        choices = if (sketch.photo === this.sketch.photo) choices else emptyList(),
        showSource = sketch.photo != null && (showSource || !sketch.sameFraming(this.sketch)),
        eyedropping = eyedropping && sketch.photo != null,
        selected = selected?.takeIf { it in sketch.items.indices },
    )
}

/** The state once the encode of its sketch has got as far as [session]. */
private fun ImageComposeUiState.published(session: Im4EncodeSession): ImageComposeUiState =
    when (val result = session.result) {
        is Im4EncodeResult.Pending -> this

        is Im4EncodeResult.Encoded -> {
            val offered = listOf(result.encoding) + result.alternatives
            copy(
                encode = EncodeState.Fits(offered.ofBand(sketch.band) ?: result.encoding, session.isRefined),
                offered = if (sketch.photo != null) offered else emptyList(),
                choices =
                if (sketch.photo != null) {
                    offered.inRow(if (session.isFinished) emptyList() else choices)
                } else {
                    emptyList()
                },
                showSource = false,
            )
        }

        is Im4EncodeResult.TooBig ->
            copy(
                encode = EncodeState.TooBig(result.closest),
                offered = emptyList(),
                choices = emptyList(),
                showSource = false,
            )
    }
