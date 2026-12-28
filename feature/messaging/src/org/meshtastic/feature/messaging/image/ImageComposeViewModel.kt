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
import org.meshtastic.kim4.Im4Encoding
import org.meshtastic.kim4.Im4PacketBudget
import org.meshtastic.kim4.Im4Sketch

private const val DEBOUNCE_MILLIS = 150L
private const val PHOTO_SIDE = 2048
private const val MAX_FILE_BYTES = 32L * 1024 * 1024

/** How far from an element a tap still selects it, in sketch units. */
private const val SELECT_SLOP = 12f
private const val OPAQUE = 0xFF000000.toInt()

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

    private val history = ImageHistory()
    private var encodeJob: Job? = null

    /** Counts the encodes started, so that an overtaken one publishes nothing. */
    private var generation = 0

    internal fun onAction(action: ImageAction) {
        if (action !is ImageAction.Drag && history.endDrag(state.value.sketch)) {
            mutableState.update { it.copy(canUndo = true, canRedo = false) }
        }
        when (action) {
            is ImageAction.Delete -> {
                edit(action::applyTo)
                mutableState.update { it.copy(selected = null) }
            }

            is ImageAction.Edit -> edit(action::applyTo)

            is ImageAction.Choose -> choose(action.encoding)

            is ImageAction.Drag -> drag(action.by)

            ImageAction.Undo -> restore(history.undo(state.value.sketch))

            ImageAction.Redo -> restore(history.redo(state.value.sketch))

            else -> mutableState.update { it.applied(action) }
        }
    }

    internal fun pickPhoto(uri: CommonUri) {
        viewModelScope.launch {
            val photo = withContext(dispatcher) { readPhoto(uri) }
            if (photo == null) mutableState.update { it.copy(photoUnreadable = true) } else setPhoto(photo)
        }
    }

    internal fun setPhoto(photo: ArgbPhoto) {
        onAction(ImageAction.SetPhoto(photo))
        onAction(ImageAction.SelectTab(ImageTab.Photo))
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

    /** Shows an offered encoding at once, and keeps its look and colors for the edits to come. */
    private fun choose(encoding: Im4Encoding) {
        val current = state.value
        val fits = current.encode as? EncodeState.Fits ?: return
        if (encoding !in fits.choices) return
        val sketch = current.sketch.copy(look = encoding.look, chosenColors = encoding.photoColors)
        if (sketch != current.sketch) history.record(current.sketch)
        mutableState.update {
            it.copy(
                sketch = sketch,
                encode = fits.copy(encoding = encoding),
                canUndo = history.canUndo,
                canRedo = history.canRedo,
            )
        }
    }

    private fun drag(by: Offset) {
        val current = state.value
        val index = current.selected ?: return
        history.startDrag(current.sketch)
        val items = current.sketch.items.mapIndexed { at, item -> if (at == index) item.moved(by) else item }
        show(current.sketch.copy(items = items))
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
        history.record(old)
        show(new)
    }

    private fun restore(sketch: ImageSnapshot?) {
        if (sketch == null) return
        mutableState.update { it.copy(selected = null) }
        show(sketch)
    }

    private fun show(sketch: ImageSnapshot) {
        mutableState.update {
            val encode = if (sketch.isEmpty) EncodeState.Empty else EncodeState.Working(preview = it.encode.preview)
            it.copy(
                sketch = sketch,
                encode = encode,
                eyedropping = it.eyedropping && sketch.photo != null,
                selected = it.selected?.takeIf { index -> index in sketch.items.indices },
                canUndo = history.canUndo,
                canRedo = history.canRedo,
            )
        }
        encodeJob?.cancel()
        val started = ++generation
        if (sketch.isEmpty) return
        encodeJob = viewModelScope.launch {
            delay(DEBOUNCE_MILLIS)
            withContext(dispatcher) {
                encoder.run(sketch, state.value.maxBytes) { result, refined ->
                    // An encode that was overtaken by an edit can still be inside a step when it is canceled.
                    mutableState.update { if (started == generation) it.published(result, refined) else it }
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

/** Encodes [sketch] to the end, reporting every better result. */
private suspend fun SketchEncoder.run(
    sketch: ImageSnapshot,
    maxBytes: Int,
    publish: (Im4EncodeResult, Boolean) -> Unit,
) {
    val options =
        Im4EncodeOptionsBuilder(maxBytes)
            .apply {
                look(sketch.look)
                photoColors(sketch.chosenColors)
            }
            .build()
    val session = start(sketch.toSketch(), options)
    while (!session.isFinished) {
        if (session.advance()) publish(session.result, session.isRefined)
        yield()
    }
    // A session may set isRefined on a step that reports no change.
    publish(session.result, session.isRefined)
}

/** The state once the encode of its sketch has made [result]. */
private fun ImageComposeUiState.published(result: Im4EncodeResult, refined: Boolean): ImageComposeUiState = copy(
    encode =
    when (result) {
        is Im4EncodeResult.Pending -> encode
        is Im4EncodeResult.Encoded -> fitting(result, refined)
        is Im4EncodeResult.TooBig -> EncodeState.TooBig(result.closest, last = encode.preview)
    },
)

/** The state after an action that changes only how the editor is used. */
private fun ImageComposeUiState.applied(action: ImageAction): ImageComposeUiState = when (action) {
    is ImageAction.SelectTab -> copy(tab = action.tab, eyedropping = false, selected = null)
    is ImageAction.SelectTool -> copy(tool = action.tool, eyedropping = false, selected = null)
    is ImageAction.SelectColor -> copy(argb = action.argb, eyedropping = false)
    is ImageAction.SelectWidth -> copy(width = action.width)
    ImageAction.ToggleFill -> copy(fill = !fill)
    ImageAction.ToggleEyedropper -> copy(eyedropping = !eyedropping)
    ImageAction.PhotoErrorShown -> copy(photoUnreadable = false)
    is ImageAction.SelectAt -> selectedAt(action.at)
    is ImageAction.StepSelection -> steppedSelection(action.step)
    is ImageAction.Eyedrop -> eyedropped(action.at)
    else -> this
}

/**
 * The encodings offered by [result], with the one to send: the winner, unless an alternative was picked. A picked one
 * stays when a session that is still searching no longer offers it, since it fits the same image.
 */
private fun ImageComposeUiState.fitting(result: Im4EncodeResult.Encoded, refined: Boolean): EncodeState.Fits {
    val offered = listOf(result.encoding) + result.alternatives
    if (sketch.chosenColors == 0) return EncodeState.Fits(result.encoding, offered, refined)

    fun Im4Encoding.isPicked() = photoColors == sketch.chosenColors && look == sketch.look
    val current =
        offered.firstOrNull { it.isPicked() }
            ?: (encode as? EncodeState.Fits)?.encoding?.takeIf { it.isPicked() }
            ?: result.encoding
    val choices = if (current in offered) offered else listOf(current) + offered
    return EncodeState.Fits(current, choices, refined)
}
