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

import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.lifecycle.lifecycleScope
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.util.safeCatching
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

/**
 * Speech and cues, played on the glasses that [activity] belongs to. [onEnded] gets the id of each message that ends,
 * or that the engine never finished, on the main thread.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class GlassesVoice(private val activity: ComponentActivity, private val onEnded: (utteranceId: String?) -> Unit) :
    GlassesReadout.Voice {

    private var engine: TextToSpeech? = null
    private val started = CompletableDeferred<Int>()
    private var watchdog: Job? = null
    private val startCue = lazy { cue(LOW_HZ, HIGH_HZ) }
    private val failureCue = lazy { cue(HIGH_HZ, LOW_HZ) }

    /** Listens before the first word, so every message that starts also reports its end. */
    fun start() {
        engine =
            TextToSpeech(activity) { started.complete(it) }
                .apply {
                    setAudioAttributes(GlassesAudioFocus.SPEECH_ATTRIBUTES)
                    setOnUtteranceProgressListener(EndOfSpeech())
                }
    }

    /** Waits for the engine. False when it has no voice for the language of [text]. */
    suspend fun isUsable(text: String): Boolean {
        val language = languageOf(text)
        val usable = engine?.takeIf {
            started.await() == TextToSpeech.SUCCESS && it.setLanguage(language) >= TextToSpeech.LANG_AVAILABLE
        }
        usable?.useOfflineVoice()
        return usable != null
    }

    /** The app's language, or English for a string that has no translation yet. */
    private suspend fun languageOf(text: String): Locale {
        val appLanguage = Locale.getDefault()
        val classifier = activity.getSystemService(TextClassificationManager::class.java).textClassifier
        val detected =
            withContext(Dispatchers.Default) { classifier.detectLanguage(TextLanguage.Request.Builder(text).build()) }
        val isEnglish = detected.localeHypothesisCount > 0 && detected.getLocale(0).language == Locale.ENGLISH.language
        return if (isEnglish && appLanguage.language != Locale.ENGLISH.language) Locale.ENGLISH else appLanguage
    }

    override fun speak(text: String, utteranceId: String): Boolean {
        watchdog?.cancel()
        watchdog =
            activity.lifecycleScope.launch {
                delay(SPEECH_TIMEOUT)
                engine?.stop()
                onEnded(utteranceId)
            }
        return engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId) == TextToSpeech.SUCCESS
    }

    override fun stop() {
        watchdog?.cancel()
        engine?.stop()
    }

    override fun playStartCue() {
        startCue.play()
    }

    override fun playFailureCue() {
        failureCue.play()
    }

    fun shutdown() {
        engine?.shutdown()
        engine = null
        listOf(startCue, failureCue).filter { it.isInitialized() }.forEach { it.value?.release() }
    }

    /** Null when the phone has no audio track to spare; the message still plays without its cue. */
    private fun cue(firstHz: Double, secondHz: Double): GlassesCue? = safeCatching {
        GlassesCue(activity, GlassesAudioFocus.SPEECH_ATTRIBUTES, firstHz, secondHz)
    }
        .onFailure { Logger.w(it) { "Glasses cue is unavailable" } }
        .getOrNull()

    private fun Lazy<GlassesCue?>.play() {
        safeCatching { value?.play() }.onFailure { Logger.w(it) { "Glasses cue did not play" } }
    }

    private inner class EndOfSpeech : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) = ended(utteranceId)

        override fun onStop(utteranceId: String?, interrupted: Boolean) = ended(utteranceId)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = ended(utteranceId)

        private fun ended(utteranceId: String?) = activity.runOnUiThread { onEnded(utteranceId) }
    }

    private companion object {
        const val LOW_HZ = 660.0
        const val HIGH_HZ = 880.0
        val SPEECH_TIMEOUT = 20.seconds

        /** The status must be heard with no internet, "not connected" above all. */
        fun TextToSpeech.useOfflineVoice() {
            val current = voice?.takeIf { it.isNetworkConnectionRequired } ?: return
            val offline =
                voices.orEmpty().firstOrNull {
                    it.locale == current.locale &&
                        !it.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                }
            if (offline != null) voice = offline
        }
    }
}
