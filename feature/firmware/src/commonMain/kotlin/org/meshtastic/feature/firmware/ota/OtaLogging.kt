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
package org.meshtastic.feature.firmware.ota

import kotlinx.coroutines.CancellationException
import org.meshtastic.sdk.LogLevel
import org.meshtastic.sdk.LogSink

internal inline fun LogSink.d(tag: String, cause: Throwable? = null, message: () -> String) {
    if (this !== LogSink.Silent) log(LogLevel.DEBUG, tag, message(), cause)
}

internal inline fun LogSink.i(tag: String, cause: Throwable? = null, message: () -> String) {
    if (this !== LogSink.Silent) log(LogLevel.INFO, tag, message(), cause)
}

internal inline fun LogSink.w(tag: String, cause: Throwable? = null, message: () -> String) {
    if (this !== LogSink.Silent) log(LogLevel.WARN, tag, message(), cause)
}

internal inline fun LogSink.e(tag: String, cause: Throwable? = null, message: () -> String) {
    if (this !== LogSink.Silent) log(LogLevel.ERROR, tag, message(), cause)
}

/** The last [maxLen] characters of this value after an ellipsis, so logs keep a fragment without the identity. */
internal fun Any?.redacted(maxLen: Int = 3): String =
    if (this != null) "...${this.toString().takeLast(maxLen)}" else "null"

/** Like [runCatching], but re-throws [CancellationException] and catches only [Exception]. */
@Suppress("TooGenericExceptionCaught")
internal inline fun <T> otaCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
