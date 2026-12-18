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

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Approximate size of one ML Kit translation language model. */
internal const val ESTIMATED_MODEL_SIZE_MB = 30

/**
 * Maps a BCP-47 [tag] to the ML Kit language code, or null when ML Kit cannot translate it. ML Kit expects modern ISO
 * 639-1 codes while Android's [java.util.Locale] can emit the legacy `iw`, `in` and `ji`.
 */
internal fun mlKitLanguage(tag: String): String? = TranslateLanguage.fromLanguageTag(
    when (tag) {
        "iw" -> "he"
        "in" -> "id"
        "ji" -> "yi"
        else -> tag
    },
)

/** ML Kit translation language models: presence check and download, shared by the doc and message translators. */
internal class MlKitModels(private val modelManager: RemoteModelManager = RemoteModelManager.getInstance()) {

    suspend fun isDownloaded(lang: String): Boolean = suspendCancellableCoroutine { cont ->
        modelManager
            .isModelDownloaded(TranslateRemoteModel.Builder(lang).build())
            .addOnSuccessListener { cont.resume(it) }
            .addOnFailureListener { cont.resume(false) }
    }

    /** Downloads the model for [lang]; null on success, otherwise the failure reason. */
    suspend fun download(lang: String): String? = suspendCancellableCoroutine { cont ->
        modelManager
            .download(TranslateRemoteModel.Builder(lang).build(), DownloadConditions.Builder().build())
            .addOnSuccessListener { cont.resume(null) }
            .addOnFailureListener { e -> cont.resume(e.message ?: "Download failed") }
    }
}
