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
package org.meshtastic.feature.cinema.catalog

import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import org.meshtastic.core.network.HttpClientDefaults
import org.meshtastic.core.network.configureDefaultRetry

/**
 * The room client's retry policy and timeouts: connect and socket timeouts only, since a 20 MB room on a slow link
 * outlasts any whole-request deadline. The manifest request sets its own.
 */
fun HttpClientConfig<*>.cinemaCatalogDefaults() {
    // HttpRequestRetry must be installed before HttpTimeout so timed-out requests are retried.
    install(HttpRequestRetry) { configureDefaultRetry() }
    install(HttpTimeout) {
        connectTimeoutMillis = HttpClientDefaults.TIMEOUT_MS
        socketTimeoutMillis = HttpClientDefaults.TIMEOUT_MS
    }
}
