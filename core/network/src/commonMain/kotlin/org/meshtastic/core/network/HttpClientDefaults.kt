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

import io.ktor.client.HttpClientConfig
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpRequestRetryConfig
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/**
 * The values every host's Ktor `HttpClient` shares. [installApiDefaults] applies them; a host supplies only its engine.
 */
object HttpClientDefaults {
    /** Timeout in milliseconds for connect and socket operations. */
    const val TIMEOUT_MS = 30_000L

    /**
     * Timeout in milliseconds for a whole request, applied to each attempt. Deliberately generous: the API has been
     * measured taking 20-60s to serve `github/firmware/list` and `resource/deviceHardware`, and callers use
     * stale-while-revalidate caching so nothing user-facing waits on this deadline.
     */
    const val REQUEST_TIMEOUT_MS = 90_000L

    /** Maximum number of automatic retries on server errors (5xx), rate limiting (429) and transient IO failures. */
    const val MAX_RETRIES = 3

    /**
     * A timeout is retried only while the request has failed fewer than this many times before, for any reason, so at
     * most one more attempt than this waits out its own [REQUEST_TIMEOUT_MS].
     */
    const val MAX_TIMEOUT_RETRIES = 1

    /**
     * Base URL for the Meshtastic public API, installed via the `DefaultRequest` plugin.
     *
     * The production Worker: R2-backed, CDN-cached with `stale-if-error`, and cross-origin readable. Never
     * `apiv2.meshtastic.org` — that hostname is the Worker's staging route and redeploys only on a push to the dormant
     * `v2` branch, so it serves a frozen copy of the JSON documents compiled into the bundle.
     */
    const val API_BASE_URL = "https://api.meshtastic.org/"

    /**
     * Base URL for the nightly firmware channel. Absolute, and not routed through [API_BASE_URL] — the nightly build is
     * published outside the API, flat at this host's root: `index.json` alongside every per-target artifact.
     *
     * The version pointer and the artifacts must both be read from this host. Nightly and [RELEASE_BASE_URL] are
     * separate buckets tracking different firmware commits, so a version taken from one resolves artifact filenames
     * that do not exist on the other.
     */
    const val NIGHTLY_BASE_URL = "https://nightly.meshtastic.org"

    /**
     * Base URL for the stable and alpha firmware channels, one directory per version at the root:
     * `<version>/firmware-<target>-<version>.<ext>`.
     *
     * Artifacts are immutable once published — the version is part of every filename — so this host's long edge TTL is
     * safe to cache against. Versions older than the published window are absent here, exactly as they are upstream;
     * those fall back to the release zip named by the API's `zip_url`, which is a GitHub release asset and unaffected.
     */
    const val RELEASE_BASE_URL = "https://release.meshtastic.org"

    /**
     * The device models meshtastic/3d-assets builds and publishes to the flasher, `<name>.glb` beside the
     * `img/devices/<name>.svg` illustrations the apps show.
     */
    const val DEVICE_MODEL_BASE_URL = "https://flasher.meshtastic.org/models/devices"
}

/**
 * What every host's API client installs, whatever its engine: JSON content negotiation, the API base URL, the shared
 * timeouts and retry policy, and request logging through Kermit when [logRequests].
 *
 * @param userAgent sent with every request; null where the platform sets its own, as a browser does.
 */
fun HttpClientConfig<*>.installApiDefaults(json: Json, userAgent: String?, logRequests: Boolean) {
    install(ContentNegotiation) { json(json) }
    install(DefaultRequest) {
        url(HttpClientDefaults.API_BASE_URL)
        if (userAgent != null) header(HttpHeaders.UserAgent, userAgent)
    }
    // Retry must be installed before HttpTimeout, or timeouts are never retried.
    install(HttpRequestRetry) { configureDefaultRetry() }
    install(HttpTimeout) {
        requestTimeoutMillis = HttpClientDefaults.REQUEST_TIMEOUT_MS
        connectTimeoutMillis = HttpClientDefaults.TIMEOUT_MS
        socketTimeoutMillis = HttpClientDefaults.TIMEOUT_MS
    }
    if (logRequests) {
        install(Logging) {
            logger = KermitHttpLogger
            level = LogLevel.INFO
        }
    }
}

/**
 * Shared [io.ktor.client.plugins.HttpRequestRetry] policy for every engine.
 *
 * Retries 5xx server errors, 429 rate limiting and transient connection/IO failures (dropped sockets, DNS blips) up to
 * [HttpClientDefaults.MAX_RETRIES] times with exponential backoff, honoring `Retry-After`. A timeout is retried only
 * within the first [HttpClientDefaults.MAX_TIMEOUT_RETRIES] attempts, because Ktor counts every kind of retry together.
 */
fun HttpRequestRetryConfig.configureDefaultRetry() {
    retryIf(maxRetries = HttpClientDefaults.MAX_RETRIES) { _, response ->
        response.status.value in SERVER_ERRORS || response.status == HttpStatusCode.TooManyRequests
    }
    retryOnExceptionIf(maxRetries = HttpClientDefaults.MAX_RETRIES) { _, cause ->
        when {
            cause.isTimeout() -> retryCount <= HttpClientDefaults.MAX_TIMEOUT_RETRIES
            cause is CancellationException -> false
            else -> true
        }
    }
    exponentialDelay()
}

private val SERVER_ERRORS = 500..599

private fun Throwable.isTimeout(): Boolean = generateSequence(this) { it.cause }
    .any { it is HttpRequestTimeoutException || it is ConnectTimeoutException || it is SocketTimeoutException }
