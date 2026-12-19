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

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.app.di.AndroidAppGraph
import org.meshtastic.core.service.MeshStatusSnapshot
import org.meshtastic.core.service.meshStatusSentence
import org.meshtastic.sdk.ConnectionState
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

/**
 * Speaks a one-sentence mesh status on connected glasses, then finishes.
 *
 * It is a projected activity: the manifest's `requiredDisplayCategory` keeps it off every phone display, and Gemini
 * starts it on the glasses for "open Meshtastic". Its own context is the glasses', so speech plays there.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class GlassesStatusActivity : ComponentActivity() {

    private var tts: TextToSpeech? = null
    private var hostAudio: AudioManager? = null

    private val focusRequest: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(SPEECH_ATTRIBUTES)
            .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as MeshUtilApplication).graph
        if (graph == null) {
            finish()
            return
        }
        lifecycleScope.launch {
            val sentence = withTimeoutOrNull(STATUS_TIMEOUT) { meshStatusSentence(graph.meshStatusSnapshot()) }
            if (sentence == null) finish() else speak(sentence)
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        tts = null
        hostAudio?.abandonAudioFocusRequest(focusRequest)
        hostAudio = null
        super.onDestroy()
    }

    private fun speak(sentence: String) {
        lifecycleScope.launch {
            delay(SPEECH_TIMEOUT)
            finish()
        }
        tts = TextToSpeech(this) { status -> if (status == TextToSpeech.SUCCESS) onEngineReady(sentence) else finish() }
    }

    private fun onEngineReady(sentence: String) {
        val engine = tts ?: return
        // The strings resolved in the default locale, so the voice must read that language or not speak.
        if (engine.setLanguage(Locale.getDefault()) < TextToSpeech.LANG_AVAILABLE) {
            finish()
            return
        }
        engine.setAudioAttributes(SPEECH_ATTRIBUTES)
        engine.setOnUtteranceProgressListener(FinishWhenSpoken())
        // Audio focus is the phone's, so it is asked of the host device rather than this activity's glasses context.
        hostAudio =
            createDeviceContext(Context.DEVICE_ID_DEFAULT).getSystemService(AudioManager::class.java).also {
                it.requestAudioFocus(focusRequest)
            }
        if (engine.speak(sentence, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID) != TextToSpeech.SUCCESS) finish()
    }

    private suspend fun AndroidAppGraph.meshStatusSnapshot(): MeshStatusSnapshot {
        if (serviceRepository.connectionState.value !is ConnectionState.Connected) {
            return MeshStatusSnapshot(connected = false, unreadMessages = 0, nodesHeard = 0)
        }
        val ourNodeNum = nodeRepository.ourNodeInfo.value?.num
        return MeshStatusSnapshot(
            connected = true,
            unreadMessages = packetRepository.getUnreadCountTotal().first().coerceAtLeast(0),
            nodesHeard = nodeRepository.nodeDBbyNum.value.values.count { it.isOnline && it.num != ourNodeNum },
        )
    }

    private inner class FinishWhenSpoken : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) = runOnUiThread { finish() }

        override fun onStop(utteranceId: String?, interrupted: Boolean) = runOnUiThread { finish() }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = runOnUiThread { finish() }
    }

    private companion object {
        const val UTTERANCE_ID = "mesh_status"
        val STATUS_TIMEOUT = 5.seconds
        val SPEECH_TIMEOUT = 20.seconds
        val SPEECH_ATTRIBUTES: AudioAttributes =
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
    }
}
