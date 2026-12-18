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
    private suspend fun responseWith(vararg headers: Pair<String, String>): HttpResponse {
        val engine = MockEngine {
            respond("abc", headers = headersOf(*headers.map { (k, v) -> k to listOf(v) }.toTypedArray()))
        }
        return HttpClient(engine).use { it.get("https://example.invalid/firmware.zip") }
    }

    @Test
    fun `a body shorter than its declared length is incomplete`() = runTest {
        val response = responseWith(HttpHeaders.ContentLength to "10")
        assertNotNull(response.incompleteDownloadMessage(received = 3))
    }

    @Test
    fun `a body matching its declared length is complete`() = runTest {
        assertNull(responseWith(HttpHeaders.ContentLength to "3").incompleteDownloadMessage(received = 3))
    }

    @Test
    fun `a body with no declared length is not checked`() = runTest {
        assertNull(responseWith().incompleteDownloadMessage(received = 3))
    }

    @Test
    fun `a content decoded body is not checked against the wire length`() = runTest {
        val response = responseWith(HttpHeaders.ContentLength to "10", HttpHeaders.ContentEncoding to "gzip")
        assertNull(response.incompleteDownloadMessage(received = 30))
    }
}
