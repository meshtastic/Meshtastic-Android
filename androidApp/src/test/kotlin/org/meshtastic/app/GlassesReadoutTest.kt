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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The tap and audio focus rules of https://developer.android.com/docs/quality-guidelines/android-xr/augmented. */
class GlassesReadoutTest {

    private val voice = FakeVoice()
    private val focus = FakeFocus()
    private val readout = GlassesReadout(voice, focus)

    @Test
    fun `a tap while a message plays stops it and gives up audio focus`() {
        readout.say("3 new messages")

        readout.onTap()

        assertFalse(voice.playing)
        assertFalse(focus.held)
        assertEquals(listOf("3 new messages"), voice.spoken)
    }

    @Test
    fun `a tap after the message ended repeats it under audio focus`() {
        readout.say("3 new messages")
        voice.finish(readout)

        readout.onTap()

        assertEquals(listOf("3 new messages", "3 new messages"), voice.spoken)
        assertTrue(focus.held)
    }

    @Test
    fun `a tap after a stopped message repeats it`() {
        readout.say("3 new messages")
        readout.onTap()

        readout.onTap()

        assertEquals(listOf("3 new messages", "3 new messages"), voice.spoken)
    }

    @Test
    fun `audio focus is given up when the message ends`() {
        readout.say("3 new messages")
        assertTrue(focus.held)

        voice.finish(readout)

        assertFalse(focus.held)
    }

    @Test
    fun `nothing is said when the phone refuses audio focus`() {
        focus.granted = false

        assertFalse(readout.say("3 new messages"))

        assertEquals(emptyList(), voice.spoken)
    }

    @Test
    fun `the late end of a stopped message leaves the repeat playing under audio focus`() {
        readout.say("3 new messages")
        val stopped = voice.utteranceId
        readout.onTap()
        readout.onTap()

        readout.onUtteranceEnded(stopped)

        assertTrue(focus.held)
        readout.onTap()
        assertFalse(voice.playing)
    }

    @Test
    fun `a tap while the message loads is heard`() {
        readout.begin()
        val cues = voice.startCues

        readout.onTap()

        assertEquals(cues + 1, voice.startCues)
    }

    @Test
    fun `a message that never loads ends with a sound`() {
        readout.begin()

        readout.fail()

        assertEquals(1, voice.failureCues)
    }

    @Test
    fun `leaving while the message loads gives up audio focus`() {
        readout.begin()

        readout.stop()

        assertFalse(focus.held)
    }

    @Test
    fun `a new launch has said nothing until its own message starts`() {
        readout.say("3 new messages")
        voice.finish(readout)

        readout.begin()

        assertFalse(readout.hasSpoken)
    }

    @Test
    fun `a voice that cannot speak does not keep audio focus`() {
        voice.works = false

        assertFalse(readout.say("3 new messages"))

        assertFalse(focus.held)
    }

    private class FakeVoice : GlassesReadout.Voice {
        val spoken = mutableListOf<String>()
        var works = true
        var playing = false
        var utteranceId: String? = null
        var startCues = 0
        var failureCues = 0

        override fun speak(text: String, utteranceId: String): Boolean {
            if (!works) return false
            spoken += text
            playing = true
            this.utteranceId = utteranceId
            return true
        }

        override fun stop() {
            playing = false
        }

        override fun playStartCue() {
            startCues++
        }

        override fun playFailureCue() {
            failureCues++
        }

        fun finish(readout: GlassesReadout) {
            playing = false
            readout.onUtteranceEnded(utteranceId)
        }
    }

    private class FakeFocus : GlassesReadout.Focus {
        var granted = true
        var held = false

        override fun request(): Boolean {
            held = granted
            return granted
        }

        override fun abandon() {
            held = false
        }
    }
}
