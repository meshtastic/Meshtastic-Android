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
package org.meshtastic.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class InstallApiDefaultsTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun client(userAgent: String?, logRequests: Boolean = false) = HttpClient(MockEngine) {
        engine {
            addHandler { request ->
                requests += request
                respond("{}")
            }
        }
        installApiDefaults(Json, userAgent = userAgent, logRequests = logRequests)
    }

    @Test
    fun aRelativePathGoesToTheApiHost() = runTest {
        client(userAgent = null).use { it.get("resource/deviceHardware") }

        assertEquals("https://api.meshtastic.org/resource/deviceHardware", requests.single().url.toString())
    }

    @Test
    fun theHostsUserAgentIsSent() = runTest {
        client(userAgent = "Meshtastic-Test/1.0").use { it.get("resource/deviceHardware") }

        assertEquals("Meshtastic-Test/1.0", requests.single().headers[HttpHeaders.UserAgent])
    }

    @Test
    fun timeoutsAndRetryAreInstalled() {
        client(userAgent = null).use {
            assertNotNull(it.pluginOrNull(HttpTimeout))
            assertNotNull(it.pluginOrNull(HttpRequestRetry))
        }
    }

    @Test
    fun aTimedOutRequestIsRetried() = runTest {
        var attempts = 0
        val client =
            HttpClient(MockEngine) {
                engine {
                    addHandler {
                        if (attempts++ == 0) delay(5_000)
                        respond("{}")
                    }
                }
                installApiDefaults(Json, userAgent = null, logRequests = false)
                // Repeated install merges config and keeps the plugin's position; this only shortens the timeout.
                install(HttpTimeout) { requestTimeoutMillis = 200 }
                install(HttpRequestRetry) { delayMillis { 0 } }
            }

        // Ktor's request timeout runs on real time, not the test scheduler.
        val status = withContext(Dispatchers.Default) { client.use { it.get("resource/deviceHardware").status } }

        assertEquals(HttpStatusCode.OK, status)
        assertEquals(2, attempts)
    }

    @Test
    fun aRateLimitedRequestIsRetried() = runTest {
        var attempts = 0
        val client =
            HttpClient(MockEngine) {
                engine {
                    addHandler {
                        if (attempts++ == 0) respond("", HttpStatusCode.TooManyRequests) else respond("{}")
                    }
                }
                installApiDefaults(Json, userAgent = null, logRequests = false)
                install(HttpRequestRetry) { delayMillis { 0 } }
            }

        val status = client.use { it.get("resource/deviceHardware").status }

        assertEquals(HttpStatusCode.OK, status)
        assertEquals(2, attempts)
    }

    @Test
    fun aRequestThatKeepsTimingOutIsTriedTwice() = runTest {
        var attempts = 0
        val client =
            HttpClient(MockEngine) {
                engine {
                    addHandler {
                        attempts++
                        delay(5_000)
                        respond("{}")
                    }
                }
                installApiDefaults(Json, userAgent = null, logRequests = false)
                install(HttpTimeout) { requestTimeoutMillis = 200 }
                install(HttpRequestRetry) { delayMillis { 0 } }
            }

        withContext(Dispatchers.Default) {
            client.use { assertFailsWith<HttpRequestTimeoutException> { it.get("resource/deviceHardware") } }
        }

        assertEquals(2, attempts)
    }

    @Test
    fun anIoErrorIsRetriedThreeTimes() = runTest {
        var attempts = 0
        val client =
            HttpClient(MockEngine) {
                engine {
                    addHandler {
                        attempts++
                        throw IOException("reset")
                    }
                }
                installApiDefaults(Json, userAgent = null, logRequests = false)
                install(HttpRequestRetry) { delayMillis { 0 } }
            }

        withContext(Dispatchers.Default) {
            client.use { assertFailsWith<IOException> { it.get("resource/deviceHardware") } }
        }

        assertEquals(1 + HttpClientDefaults.MAX_RETRIES, attempts)
    }

    @Test
    fun requestsAreLoggedOnlyWhenAsked() {
        client(userAgent = null).use { assertNull(it.pluginOrNull(Logging)) }
        client(userAgent = null, logRequests = true).use { assertNotNull(it.pluginOrNull(Logging)) }
    }
}
