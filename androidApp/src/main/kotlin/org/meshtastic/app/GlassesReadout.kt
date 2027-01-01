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
 * a tap in silence repeats the last one. Glasses send taps to the app that holds audio focus, so focus is held for as
 * long as the activity is in front, silence included, and past that only until a message still playing has ended. Call
 * it from the main thread.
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
        /** False when the phone refuses, as it does during a call. Asking again while it is held changes nothing. */
        fun request(): Boolean

        fun abandon()
    }

    private var lastMessage: String? = null
    private var playingId: String? = null
    private var preparing = false
    private var inFront = false
    private var utteranceCount = 0

    private val isActive: Boolean
        get() = playingId != null || preparing

    /** The activity is in front. False when the phone refuses audio focus. */
    fun onFront(): Boolean {
        inFront = true
        return focus.request()
    }

    /**
     * The glasses took the activity out of the front, or it is closing. A message already playing is left to finish;
     * [stop] ends it.
     */
    fun onGone() {
        inFront = false
        if (!isActive) focus.abandon()
    }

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
        if (!preparing) return
        preparing = false
        voice.playFailureCue()
        releaseWhenGone()
    }

    /** False when the tap neither stopped nor started anything, so the caller can load a message. */
    fun onTap(): Boolean {
        when {
            playingId != null -> stop()
            preparing -> voice.playStartCue()
            else -> return lastMessage?.let(::play) ?: false
        }
        return true
    }

    /** The voice finished, failed or dropped [utteranceId]; a late report for a replaced message changes nothing. */
    fun onUtteranceEnded(utteranceId: String?) {
        if (utteranceId == null || utteranceId != playingId) return
        playingId = null
        releaseWhenGone()
    }

    /** Silences the message. Focus stays while the activity is in front, so the next tap still arrives. */
    fun stop() {
        if (!isActive) return
        if (playingId != null) voice.stop()
        playingId = null
        preparing = false
        releaseWhenGone()
    }

    /** Another app took audio focus, so the message ends. Out of the front, focus must not come back later. */
    fun onFocusLost() {
        if (playingId != null) voice.stop()
        playingId = null
        preparing = false
        releaseWhenGone()
    }

    private fun releaseWhenGone() {
        if (!inFront) focus.abandon()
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
            releaseWhenGone()
        }
        return started
    }
}
