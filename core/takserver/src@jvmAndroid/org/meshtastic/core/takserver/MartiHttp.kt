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
package org.meshtastic.core.takserver

import io.ktor.http.HttpStatusCode
import io.ktor.http.cio.parseRequest
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.meshtastic.core.takserver.marti.MartiApi
import org.meshtastic.core.takserver.marti.MartiResponse
import java.io.InputStream

private const val MAX_HEADER_BYTES = 16384
private const val END_OF_HEADERS = 0x0D0A0D0A
private const val MAX_FIELDS = 80
private val requestLine = Regex("[!-~]+ [!-~]+ HTTP/1\\.1")
private val field = Regex("[!#$%&'*+.^_`|~A-Za-z0-9-]+:[\\t -~]*")
private val authority = Regex("""(?:127\.0\.0\.1|localhost)(?::[0-9]{1,5})?""", RegexOption.IGNORE_CASE)

// One bodyless request per TLS connection. Bound the raw bytes and enforce CRLF before CIO parses them.
internal fun InputStream.readMartiRequest(): ByteArray? {
    val bytes = ByteArray(MAX_HEADER_BYTES)
    val input = buffered()
    var end = 0
    for (index in bytes.indices) {
        val byte = input.read()
        if (byte < 0) break
        bytes[index] = byte.toByte()
        end = (end shl Byte.SIZE_BITS) or byte
        if (end == END_OF_HEADERS) return bytes.copyOf(index + 1)
    }
    return null
}

private fun validLines(bytes: ByteArray): Boolean {
    val lines = bytes.decodeToString().removeSuffix("\r\n\r\n").split("\r\n")
    return lines.size <= MAX_FIELDS + 1 && requestLine.matches(lines.first()) && lines.drop(1).all(field::matches)
}

@Suppress("TooGenericExceptionCaught")
private fun parseMartiRequest(bytes: ByteArray) = try {
    runBlocking { parseRequest(ByteReadChannel(bytes)) }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    // CIO can reject malformed authorities and overlong lines before returning a request.
    null
}

internal fun dispatchMarti(bytes: ByteArray?, permitted: () -> Boolean): MartiResponse? {
    val bad = MartiResponse(HttpStatusCode.BadRequest)
    val request = if (bytes != null && validLines(bytes)) parseMartiRequest(bytes) else null
    if (request == null) return bad
    return request.use {
        val headers = it.headers
        val host = headers.getAll("Host").singleOrNull()?.toString().orEmpty()
        val lengths = headers.getAll("Content-Length").map { value -> value.toString() }.toList()
        if (
            !authority.matches(host) ||
            headers["Transfer-Encoding"] != null ||
            (lengths.isNotEmpty() && lengths != listOf("0"))
        ) {
            bad
        } else {
            if (permitted()) MartiApi.handle(it.method.value, it.uri.toString()) else null
        }
    }
}

internal fun MartiResponse.wireBytes(): ByteArray = buildString {
    append("HTTP/1.1 ${status.value} ${status.description}\r\nConnection: close\r\n")
    contentType?.let { append("Content-Type: $it\r\n") }
    contentLength?.let { append("Content-Length: $it\r\n") }
    allow?.let { append("Allow: $it\r\n") }
    append("\r\n")
    body?.let { append(it) }
}
    .encodeToByteArray()
