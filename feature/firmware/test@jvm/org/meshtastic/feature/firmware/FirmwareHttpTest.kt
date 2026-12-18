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

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FirmwareHttpTest {
    /**
     * A response whose body really is [declared] bytes, since the client refuses one that disagrees with its header.
     */
    private suspend fun responseWith(declared: Int?, encoding: String? = null): HttpResponse {
        val engine = MockEngine {
            val headers = buildList {
                if (declared != null) add(HttpHeaders.ContentLength to listOf(declared.toString()))
                if (encoding != null) add(HttpHeaders.ContentEncoding to listOf(encoding))
            }
            respond(ByteArray(declared ?: 3), headers = headersOf(*headers.toTypedArray()))
        }
        return HttpClient(engine).use { it.get("https://example.invalid/firmware.zip") }
    }

    @Test
    fun `a body shorter than its declared length is incomplete`() = runTest {
        val response = responseWith(declared = 10)
        assertNotNull(response.incompleteDownloadMessage(received = 3))
    }

    @Test
    fun `a body matching its declared length is complete`() = runTest {
        assertNull(responseWith(declared = 3).incompleteDownloadMessage(received = 3))
    }

    @Test
    fun `a body longer than its declared length is complete`() = runTest {
        // A browser decodes gzip without exposing Content-Encoding, so the body can exceed the wire length.
        assertNull(responseWith(declared = 3).incompleteDownloadMessage(received = 30))
    }

    @Test
    fun `a body with no declared length is not checked`() = runTest {
        assertNull(responseWith(declared = null).incompleteDownloadMessage(received = 3))
    }

    @Test
    fun `a content decoded body is not checked against the wire length`() = runTest {
        val response = responseWith(declared = 10, encoding = "gzip")
        assertNull(response.incompleteDownloadMessage(received = 30))
    }
}
