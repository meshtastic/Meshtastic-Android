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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.meshtastic.core.common.util.safeCatching

/** Sends the image a [state] has queued. */
internal class ImageOutbox(
    private val state: MutableStateFlow<ImageComposeUiState>,
    private val scope: CoroutineScope,
    private val send: suspend (ByteArray) -> Unit,
    private val onSent: suspend () -> Unit,
) {
    /** Sends a queued image once its sketch fits, without waiting for better; gives up on one that does not fit. */
    fun flush() {
        val current = state.value
        when (val encode = current.encode.takeIf { current.sendQueued }) {
            is EncodeState.Fits -> transmit(encode)
            is EncodeState.TooBig -> state.update { it.copy(sendQueued = false) }
            else -> Unit
        }
    }

    private fun transmit(fits: EncodeState.Fits) {
        state.update { it.copy(sendQueued = false, sending = true) }
        scope.launch {
            safeCatching { send(fits.encoding.toByteArray()) }
                .onSuccess {
                    onSent()
                    state.update { it.copy(sent = true) }
                }
                .onFailure { state.update { it.copy(sending = false, sendFailed = true) } }
        }
    }
}
