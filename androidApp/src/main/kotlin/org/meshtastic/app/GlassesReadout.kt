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
package org.meshtastic.app

/**
 * Plays one spoken message at a time on glasses, by the glasses tap rules: a tap stops the message that is playing, and
 * a tap in silence repeats the last one. Audio focus is held only from [begin] to the end of the message, and every tap
 * in that time is heard. Call it from the main thread.
 */
class GlassesReadout(private val voice: Voice, private val focus: Focus) {

    interface Voice {
        /** Starts [text], replacing whatever is playing. False when it cannot be spoken. */
        fun speak(text: String, utteranceId: String): Boolean

        fun stop()

        /** A short sound that says a message is on its way. */
        fun playStartCue()

        /** A short sound that says there will be no message. */
        fun playFailureCue()
    }

    interface Focus {
        /** False when the phone refuses, as it does during a call. */
        fun request(): Boolean

        fun abandon()
    }

    private var lastMessage: String? = null
    private var playingId: String? = null
    private var preparing = false
    private var utteranceCount = 0

    /** Whether anything has been said since [begin]. */
    val hasSpoken: Boolean
        get() = lastMessage != null

    /** Announces a new message that is still loading. False when the phone refuses audio focus. */
    fun begin(): Boolean {
        stop()
        lastMessage = null
        preparing = focus.request()
        if (preparing) voice.playStartCue()
        return preparing
    }

    /** Says [message] and keeps it for a tap to repeat. False when it could not start. */
    fun say(message: String): Boolean {
        val started = play(message)
        if (started) lastMessage = message
        return started
    }

    /** Ends a message that never loaded. Stays silent if focus was lost meanwhile. */
    fun fail() {
        if (preparing) voice.playFailureCue()
    }

    fun onTap() {
        when {
            playingId != null -> stop()
            preparing -> voice.playStartCue()
            else -> lastMessage?.let(::play)
        }
    }

    /** The voice finished, failed or dropped [utteranceId]; a late report for a replaced message changes nothing. */
    fun onUtteranceEnded(utteranceId: String?) {
        if (utteranceId == null || utteranceId != playingId) return
        playingId = null
        focus.abandon()
    }

    fun stop() {
        if (playingId == null && !preparing) return
        if (playingId != null) voice.stop()
        playingId = null
        preparing = false
        focus.abandon()
    }

    private fun play(message: String): Boolean {
        if (!focus.request()) {
            stop()
            return false
        }
        val id = "glasses_${++utteranceCount}"
        val started = voice.speak(message, id)
        if (started) {
            preparing = false
            playingId = id
        } else if (!preparing) {
            focus.abandon()
        }
        return started
    }
}
