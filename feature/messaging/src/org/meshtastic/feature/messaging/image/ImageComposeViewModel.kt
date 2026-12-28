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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.FileService
import org.meshtastic.kim4.ExperimentalIm4Api
import org.meshtastic.kim4.Im4Carrier
import org.meshtastic.kim4.Im4EncodeOptions
import org.meshtastic.kim4.Im4EncodeOptionsBuilder
import org.meshtastic.kim4.Im4EncodeResult
import org.meshtastic.kim4.Im4EncodeSession
import org.meshtastic.kim4.Im4Encoder
import org.meshtastic.kim4.Im4PacketBudget
import org.meshtastic.kim4.Im4Sketch

private const val DEBOUNCE_MILLIS = 150L
private const val UNDO_DEPTH = 50
private const val PHOTO_SIDE = 2048
private const val MAX_FILE_BYTES = 32L * 1024 * 1024

/** Starts an encode. The app uses [Im4Encoder.start]; a test puts its own sessions here. */
fun interface SketchEncoder {
    fun start(sketch: Im4Sketch, options: Im4EncodeOptions): Im4EncodeSession
}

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
    private val encoder: SketchEncoder = SketchEncoder(Im4Encoder::start),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val mutableState =
        MutableStateFlow(ImageComposeUiState(maxBytes = imageByteBudget(contactKey, replyId != null)))
    internal val state: StateFlow<ImageComposeUiState> = mutableState.asStateFlow()

    private val undoStack = ArrayDeque<ImageSnapshot>()
    private val redoStack = ArrayDeque<ImageSnapshot>()
    private var encodeJob: Job? = null

    internal fun onAction(action: ImageAction) {
        when (action) {
            is ImageAction.SelectTool -> mutableState.update { it.copy(tool = action.tool) }
            is ImageAction.SelectColor -> mutableState.update { it.copy(argb = action.argb) }
            is ImageAction.SelectWidth -> mutableState.update { it.copy(width = action.width) }
            ImageAction.ToggleFill -> mutableState.update { it.copy(fill = !it.fill) }
            is ImageAction.Add -> edit { it.copy(items = it.items + action.item) }
            is ImageAction.Transform -> edit { it.copy(transform = action.transform) }
            ImageAction.RotatePhoto -> edit { it.copy(photo = it.photo?.rotated(), transform = PhotoTransform()) }
            ImageAction.RemovePhoto -> edit { it.copy(photo = null, transform = PhotoTransform()) }
            ImageAction.Undo -> restore(from = undoStack, to = redoStack)
            ImageAction.Redo -> restore(from = redoStack, to = undoStack)
            ImageAction.Clear -> edit { ImageSnapshot() }
            ImageAction.PhotoErrorShown -> mutableState.update { it.copy(photoUnreadable = false) }
        }
    }

    internal fun pickPhoto(uri: CommonUri) {
        viewModelScope.launch {
            val photo = withContext(dispatcher) { readPhoto(uri) }
            if (photo == null) mutableState.update { it.copy(photoUnreadable = true) } else setPhoto(photo)
        }
    }

    internal fun setPhoto(photo: ArgbPhoto) {
        edit { it.copy(photo = photo, transform = PhotoTransform()) }
    }

    /** Sends what is shown, which already fits, without waiting for the encode to finish. */
    internal fun send() {
        val current = state.value
        val fits = current.encode as? EncodeState.Fits ?: return
        if (current.sending || !sender.isAvailable) return
        mutableState.update { it.copy(sending = true) }
        viewModelScope.launch {
            sender.sendIm4(fits.encoding.toByteArray(), contactKey, replyId)
            mutableState.update { it.copy(sent = true) }
        }
    }

    private suspend fun readPhoto(uri: CommonUri): ArgbPhoto? = safeCatching {
        var photo: ArgbPhoto? = null
        fileService.readAtMost(uri, MAX_FILE_BYTES + 1) { source ->
            if (!source.request(MAX_FILE_BYTES + 1)) photo = decodePhoto(source.readByteArray(), PHOTO_SIDE)
        }
        photo
    }
        .getOrNull()

    private fun edit(change: (ImageSnapshot) -> ImageSnapshot) {
        val old = state.value.sketch
        val new = change(old)
        if (new == old) return
        undoStack.addLast(old)
        if (undoStack.size > UNDO_DEPTH) undoStack.removeFirst()
        redoStack.clear()
        show(new)
    }

    private fun restore(from: ArrayDeque<ImageSnapshot>, to: ArrayDeque<ImageSnapshot>) {
        val snapshot = from.removeLastOrNull() ?: return
        to.addLast(state.value.sketch)
        show(snapshot)
    }

    private fun show(sketch: ImageSnapshot) {
        mutableState.update {
            val tool = if (sketch.photo == null && it.tool == ImageTool.MovePhoto) ImageTool.Pen else it.tool
            val encode = if (sketch.isEmpty) EncodeState.Empty else EncodeState.Working(preview = it.encode.preview)
            it.copy(
                sketch = sketch,
                tool = tool,
                encode = encode,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
        encodeJob?.cancel()
        if (sketch.isEmpty) return
        encodeJob = viewModelScope.launch {
            delay(DEBOUNCE_MILLIS)
            withContext(dispatcher) { encode(sketch) }
        }
    }

    private suspend fun encode(sketch: ImageSnapshot) {
        val options = Im4EncodeOptionsBuilder(state.value.maxBytes).build()
        val session = encoder.start(sketch.toSketch(), options)
        while (!session.isFinished) {
            if (session.advance()) publish(sketch, session.result, session.isRefined)
            yield()
        }
        // A session may set isRefined on a step that reports no change.
        publish(sketch, session.result, session.isRefined)
    }

    private fun publish(sketch: ImageSnapshot, result: Im4EncodeResult, refined: Boolean) {
        mutableState.update {
            // An encode that was overtaken by an edit can still be inside a step when it is canceled.
            if (it.sketch !== sketch) return@update it
            val encode =
                when (result) {
                    is Im4EncodeResult.Pending -> it.encode
                    is Im4EncodeResult.Encoded -> EncodeState.Fits(result.encoding, result.alternatives, refined)
                    is Im4EncodeResult.TooBig -> EncodeState.TooBig(result.closest, last = it.encode.preview)
                }
            it.copy(encode = encode)
        }
    }

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ManualViewModelAssistedFactory {
        fun create(contactKey: String, replyId: Int?): ImageComposeViewModel
    }
}
