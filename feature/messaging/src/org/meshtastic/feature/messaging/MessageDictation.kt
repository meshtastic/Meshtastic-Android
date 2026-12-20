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

/** On-device speech-to-text for the message composer. */
internal interface MessageDictation {
    /** True while the recognizer is listening. */
    val isListening: Boolean

    /** Starts listening, asking for the microphone first if needed, or stops an active session. */
    fun toggle()
}

/** Returns a dictation session, or null where this device has no on-device recognizer. */
@Composable internal expect fun rememberMessageDictation(onTranscript: (String) -> Unit): MessageDictation?

/** Joins a dictated [transcript] onto the text that was in the field when dictation started. */
internal fun dictatedText(prefix: String, transcript: String): String = when {
    transcript.isEmpty() -> prefix
    prefix.isEmpty() || prefix.last().isWhitespace() -> prefix + transcript
    else -> "$prefix $transcript"
}
