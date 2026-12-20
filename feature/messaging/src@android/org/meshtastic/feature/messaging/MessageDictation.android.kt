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

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.dictation_permission_rationale
import org.meshtastic.core.resources.microphone_permission
import org.meshtastic.core.resources.okay
import org.meshtastic.core.ui.component.MeshtasticDialog

@Composable
internal actual fun rememberMessageDictation(onTranscript: (String) -> Unit): MessageDictation? {
    val context = LocalContext.current
    val available =
        remember(context) {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        }
    return if (available && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        rememberOnDeviceDictation(context, onTranscript)
    } else {
        null
    }
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun rememberOnDeviceDictation(context: Context, onTranscript: (String) -> Unit): MessageDictation {
    val latestOnTranscript by rememberUpdatedState(onTranscript)
    var listening by remember { mutableStateOf(false) }
    var showRationale by remember { mutableStateOf(false) }
    // Only the on-device recognizer: the network one would send audio off the device.
    val recognizer = remember(context) { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }

    DisposableEffect(recognizer) {
        recognizer.setRecognitionListener(
            TranscriptListener(onText = { latestOnTranscript(it) }, onEnd = { listening = false }),
        )
        onDispose { recognizer.destroy() }
    }

    fun start() {
        recognizer.startListening(dictationIntent())
        listening = true
    }

    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) start()
        }

    if (showRationale) {
        MeshtasticDialog(
            titleRes = Res.string.microphone_permission,
            messageRes = Res.string.dictation_permission_rationale,
            confirmTextRes = Res.string.okay,
            onConfirm = {
                showRationale = false
                launcher.launch(Manifest.permission.RECORD_AUDIO)
            },
            dismissTextRes = Res.string.cancel,
            onDismiss = { showRationale = false },
        )
    }

    return remember(recognizer) {
        object : MessageDictation {
            override val isListening: Boolean
                get() = listening

            override fun toggle() {
                val granted =
                    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                when {
                    listening -> {
                        recognizer.stopListening()
                        listening = false
                    }

                    granted -> start()

                    else -> showRationale = true
                }
            }
        }
    }
}

private fun dictationIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)

private class TranscriptListener(private val onText: (String) -> Unit, private val onEnd: () -> Unit) :
    RecognitionListener {
    override fun onPartialResults(partialResults: Bundle) = deliver(partialResults)

    override fun onResults(results: Bundle) {
        deliver(results)
        onEnd()
    }

    override fun onError(error: Int) = onEnd()

    private fun deliver(bundle: Bundle) {
        bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onText)
    }

    override fun onReadyForSpeech(params: Bundle?) = Unit

    override fun onBeginningOfSpeech() = Unit

    override fun onRmsChanged(rmsdB: Float) = Unit

    override fun onBufferReceived(buffer: ByteArray?) = Unit

    override fun onEndOfSpeech() = Unit

    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}
