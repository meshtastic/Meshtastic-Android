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

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import co.touchlab.kermit.Logger
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.app.di.AndroidAppGraph
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.service.MeshStatusSnapshot
import org.meshtastic.core.service.meshStatusSentence
import org.meshtastic.sdk.ConnectionState
import kotlin.time.Duration.Companion.seconds

/**
 * Speaks a one-sentence mesh status on connected glasses, then waits for a tap to repeat it.
 *
 * It is a projected activity: the manifest's `requiredDisplayCategory` keeps it off every phone display. Gemini starts
 * it on the glasses for "open Meshtastic", and the phone's settings screen starts it too. Its own context is the
 * glasses', so speech plays there. Back leaves it, and so does the system stopping it once it has spoken.
 */
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
class GlassesStatusActivity : ComponentActivity() {

    private val taps = TouchpadTapDetector()
    private val focus = GlassesAudioFocus(this) { onAudioFocusLost() }
    private val voice =
        GlassesVoice(this) { utteranceId ->
            readout.onUtteranceEnded(utteranceId)
            // Glasses taken off before the first word leave a stopped activity that nothing else would close.
            val waiting = announcement?.isActive == true
            if (!waiting && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) finish()
        }
    private val readout: GlassesReadout = GlassesReadout(voice, focus)
    private val inputReceiver = GlassesInputReceiver(this)
    private var announcement: Job? = null
    private var pausedAfterSpeech = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) { finish() }
        voice.start()
        lifecycleScope.launch { inputReceiver.register() }
        announceStatus()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The system sends the input receiver's intent to route taps here; only a launch asks for a new readout.
        if (!GlassesInputReceiver.isInputOnly(intent)) announceStatus()
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.isFromSource(InputDevice.SOURCE_TOUCH_NAVIGATION) && taps.onMotion(ev.actionMasked, ev.x, ev.y)) {
            readout.onTap()
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    /** Some glasses software sends the back swipe as a left key instead of Back, and it must leave either way. */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && event.isFromSource(InputDevice.SOURCE_TOUCH_NAVIGATION)) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onPause() {
        super.onPause()
        pausedAfterSpeech = readout.hasSpoken
    }

    override fun onStop() {
        super.onStop()
        // Glasses that are asleep pause a launch until its sound wakes them, and that stop can arrive during speech.
        if (pausedAfterSpeech && !isChangingConfigurations) finish()
    }

    override fun finish() {
        announcement?.cancel()
        readout.stop()
        super.finish()
    }

    override fun onDestroy() {
        readout.stop()
        voice.shutdown()
        inputReceiver.clear()
        super.onDestroy()
    }

    /** Another app has the wearer's ears, so a message still loading must not take them back. */
    private fun onAudioFocusLost() {
        announcement?.cancel()
        readout.stop()
        if (!readout.hasSpoken) finish()
    }

    private fun announceStatus() {
        announcement?.cancel()
        readout.stop()
        announcement = lifecycleScope.launch {
            // Focus asked for before the activity is resumed may not bring it the taps. Asked for later, the glasses
            // sleep before a slow start has made a sound.
            val spoken =
                safeCatching {
                    withTimeoutOrNull(START_TIMEOUT) { lifecycle.withResumed { readout.begin() } && speakStatus() }
                }
                    .onFailure { Logger.w(it) { "Mesh status was not spoken on the glasses" } }
                    .getOrNull() ?: false
            if (!spoken) {
                readout.fail()
                delay(GlassesCue.LENGTH)
                finish()
            }
        }
    }

    private suspend fun speakStatus(): Boolean {
        val graph = (application as MeshUtilApplication).graph ?: return false
        val sentence = meshStatusSentence(graph.meshStatusSnapshot())
        return voice.isUsable(sentence) && !isFinishing && readout.say(sentence)
    }

    private companion object {
        val START_TIMEOUT = 10.seconds
    }
}

private suspend fun AndroidAppGraph.meshStatusSnapshot(): MeshStatusSnapshot {
    // The query suspends, and the radio can change meanwhile, so everything else is read after it.
    val unreadMessages = packetRepository.getUnreadCountTotal().first().coerceAtLeast(0)
    if (serviceRepository.connectionState.value !is ConnectionState.Connected) {
        return MeshStatusSnapshot(connected = false, unreadMessages = 0, nodesHeard = 0)
    }
    val ourNodeNum = nodeRepository.ourNodeInfo.value?.num
    return MeshStatusSnapshot(
        connected = true,
        unreadMessages = unreadMessages,
        nodesHeard = nodeRepository.nodeDBbyNum.value.values.count { it.isOnline && it.num != ourNodeNum },
    )
}
