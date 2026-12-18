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
package org.meshtastic.app.translation

import co.touchlab.kermit.Logger
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import org.meshtastic.feature.messaging.translation.DownloadResult
import org.meshtastic.feature.messaging.translation.MessageTranslationService
import org.meshtastic.feature.messaging.translation.TranslationResult
import kotlin.coroutines.resume

/**
 * ML Kit-powered chat message translation for the Google flavor.
 *
 * Detects the source language on-device, then translates to the target locale. Unlike [MlKitDocTranslator], missing
 * language models (~30MB each) are never downloaded implicitly — [translate] reports them via
 * [TranslationResult.ModelDownloadRequired] so the UI can ask the user first, then calls [downloadLanguageModels].
 */
class MlKitMessageTranslator : MessageTranslationService {

    private val models = MlKitModels()

    override suspend fun translate(text: String, targetLocale: String): TranslationResult {
        if (text.isBlank()) return TranslationResult.Unavailable
        val targetLang = mlKitLanguage(targetLocale) ?: return TranslationResult.Unavailable

        val detectedTag = identifySourceLanguage(text)
        if (detectedTag == UNDETERMINED_LANGUAGE_TAG) return TranslationResult.Unavailable
        val sourceLang = mlKitLanguage(detectedTag) ?: return TranslationResult.Unavailable
        if (sourceLang == targetLang) return TranslationResult.NotRequired

        val missing = listOf(sourceLang, targetLang).filterNot { models.isDownloaded(it) }
        if (missing.isNotEmpty()) {
            return TranslationResult.ModelDownloadRequired(missing, ESTIMATED_MODEL_SIZE_MB * missing.size)
        }

        return try {
            val options =
                TranslatorOptions.Builder().setSourceLanguage(sourceLang).setTargetLanguage(targetLang).build()
            val translator = Translation.getClient(options)
            val translated =
                try {
                    suspendCancellableCoroutine { cont ->
                        translator
                            .translate(text)
                            .addOnSuccessListener { cont.resume(it) }
                            .addOnFailureListener { e ->
                                Logger.w(tag = TAG) { "Translation failed: ${e.message}" }
                                cont.resume(null)
                            }
                    }
                } finally {
                    translator.close()
                }
            translated?.let { TranslationResult.Success(it) } ?: TranslationResult.Unavailable
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(tag = TAG) { "Translation to $targetLocale failed: ${e.message}" }
            TranslationResult.Unavailable
        }
    }

    /** Available means ML Kit can translate into [locale], even if the model still needs downloading. */
    override suspend fun isLanguageAvailable(locale: String): Boolean = mlKitLanguage(locale) != null

    override suspend fun downloadLanguageModels(languageTags: List<String>): DownloadResult {
        languageTags.forEach { tag ->
            val lang = mlKitLanguage(tag) ?: return DownloadResult.Failed("Unsupported language: $tag")
            models.download(lang)?.let { reason ->
                Logger.w(tag = TAG) { "Model download for $tag failed: $reason" }
                return DownloadResult.Failed(reason)
            }
        }
        return DownloadResult.Success
    }

    private suspend fun identifySourceLanguage(text: String): String {
        val client = LanguageIdentification.getClient()
        return try {
            suspendCancellableCoroutine { cont ->
                client
                    .identifyLanguage(text)
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { e ->
                        Logger.w(tag = TAG) { "Language identification failed: ${e.message}" }
                        cont.resume(UNDETERMINED_LANGUAGE_TAG)
                    }
            }
        } finally {
            client.close()
        }
    }

    companion object {
        private const val TAG = "MlKitMessageTranslator"
        private val UNDETERMINED_LANGUAGE_TAG = LanguageIdentifier.UNDETERMINED_LANGUAGE_TAG
    }
}
