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

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.meshtastic.kim4.Im4Document
import org.meshtastic.kim4.Im4EncodeResult
import org.meshtastic.kim4.Im4Look

/** The photo in each look, for the image [of]. */
@Immutable
internal data class LookPreviews(
    val of: ImageSnapshot? = null,
    val documents: Map<Im4Look, Im4Document> = emptyMap(),
    /** Looks that do not fit, so that they are not tried again. */
    val tooBig: Set<Im4Look> = emptySet(),
) {
    /** The previews of [sketch]; none when these were made of another image. */
    fun of(sketch: ImageSnapshot): Map<Im4Look, Im4Document> = if (of == sketch.lookSource) documents else emptyMap()
}

/** What the previews are made of: the image whatever its look and pick. */
internal val ImageSnapshot.lookSource: ImageSnapshot
    get() = copy(look = Im4Look.Automatic, band = null)

/** The image to preview now, or null while no preview is wanted: Look is shut, or the main image is not done. */
private val ImageComposeUiState.previewSource: ImageSnapshot?
    get() {
        val open = tab == ImageTab.Photo && photoGroup == PhotoGroup.Look && typing == null
        val done = (encode as? EncodeState.Fits)?.refined == true
        return sketch.lookSource.takeIf { open && done && sketch.photo != null }
    }

/** Makes the look previews of [state] whenever they are wanted, one at a time, until it is canceled. */
internal suspend fun SketchEncoder.previewLooks(
    state: MutableStateFlow<ImageComposeUiState>,
    dispatcher: CoroutineDispatcher,
) {
    state
        .map { it.previewSource }
        .distinctUntilChanged()
        .collectLatest { source ->
            if (source == null) return@collectLatest
            state.update { if (it.looks.of == source) it else it.copy(looks = LookPreviews(source)) }
            for (look in Im4Look.entries - state.value.looks.documents.keys - state.value.looks.tooBig) {
                val result =
                    withContext(dispatcher) {
                        run(source.copy(look = look), state.value.maxBytes, { it is Im4EncodeResult.Pending }) {}
                    }
                state.update {
                    if (it.looks.of != source) it else it.copy(looks = it.looks.with(look, result))
                }
            }
        }
}

private fun LookPreviews.with(look: Im4Look, result: Im4EncodeResult): LookPreviews = when (result) {
    is Im4EncodeResult.Encoded -> copy(documents = documents + (look to result.encoding.document))
    is Im4EncodeResult.TooBig -> copy(tooBig = tooBig + look)
    is Im4EncodeResult.Pending -> this
}
