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
package org.meshtastic.feature.firmware

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException

/** Whether a HEAD request for [url] succeeds. A network failure is false; cancellation propagates. */
internal suspend fun HttpClient.urlExists(url: String): Boolean = try {
    head(url).status.isSuccess()
} catch (e: CancellationException) {
    throw e
} catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
    Logger.w(e) { "Failed to check URL existence: $url" }
    false
}

/** The body of a successful GET of [url], or null on a failure status or network error. */
internal suspend fun HttpClient.fetchTextOrNull(url: String): String? = try {
    val response = get(url)
    if (response.status.isSuccess()) response.bodyAsText() else null
} catch (e: CancellationException) {
    throw e
} catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
    Logger.w(e) { "Failed to fetch text from: $url" }
    null
}

/**
 * A description of a truncated download, or null when [received] reaches the response's declared `Content-Length`, none
 * was declared, or the body was content-decoded. Only a shorter body is truncated: a browser hides `Content-Encoding`
 * from a cross-origin response, so a decoded body can outrun the wire length unnoticed.
 */
internal fun HttpResponse.incompleteDownloadMessage(received: Long): String? {
    val expected = contentLength()
    val encoding = headers[HttpHeaders.ContentEncoding]
    val decoded = encoding != null && !encoding.equals("identity", ignoreCase = true)
    return if (expected == null || decoded || received >= expected) {
        null
    } else {
        "Incomplete download: expected $expected bytes, got $received"
    }
}
