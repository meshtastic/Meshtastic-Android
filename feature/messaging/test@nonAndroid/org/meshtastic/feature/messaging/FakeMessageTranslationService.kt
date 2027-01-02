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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.meshtastic.feature.messaging.translation.DownloadResult
import org.meshtastic.feature.messaging.translation.MessageTranslationService
import org.meshtastic.feature.messaging.translation.TranslationResult

internal class FakeMessageTranslationService : MessageTranslationService {
    var translateResult: TranslationResult = TranslationResult.Unavailable
    var languageAvailable = false
    var downloadResult: DownloadResult = DownloadResult.Success
    var translateCalls = 0
    var availabilityChecks = 0
    val downloadedTags = mutableListOf<List<String>>()

    /**
     * When set, translate awaits this deferred inside [NonCancellable] and returns its value even though the caller's
     * operation was cancelled — the delayed, non-cooperative completion the ViewModel's guarded completions must act on
     * nothing.
     */
    var forcedTranslationResult: CompletableDeferred<TranslationResult>? = null

    /** The download-side twin of [forcedTranslationResult]. */
    var forcedDownloadResult: CompletableDeferred<DownloadResult>? = null

    override suspend fun translate(text: String, targetLocale: String): TranslationResult {
        translateCalls++
        forcedTranslationResult?.let { forced ->
            return withContext(NonCancellable) { forced.await() }
        }
        return translateResult
    }

    override suspend fun isLanguageAvailable(locale: String): Boolean {
        availabilityChecks++
        return languageAvailable
    }

    override suspend fun downloadLanguageModels(languageTags: List<String>): DownloadResult {
        downloadedTags += languageTags
        forcedDownloadResult?.let { forced ->
            return withContext(NonCancellable) { forced.await() }
        }
        return downloadResult
    }
}
