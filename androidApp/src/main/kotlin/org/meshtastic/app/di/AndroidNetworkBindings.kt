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
package org.meshtastic.app.di

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.memoryCacheMaxSizePercentWhileInBackground
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import coil3.util.DebugLogger
import coil3.util.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okio.Path.Companion.toOkioPath
import org.meshtastic.core.common.BuildConfigProvider
import org.meshtastic.core.network.installApiDefaults
import org.meshtastic.core.network.service.ApiService
import org.meshtastic.core.network.service.ApiServiceImpl
import java.util.concurrent.TimeUnit

private const val DISK_CACHE_PERCENT = 0.02
private const val MEMORY_CACHE_PERCENT = 0.25
private const val MEMORY_CACHE_BACKGROUND_PERCENT = 0.1
private const val HTTP_CACHE_SIZE_BYTES = 10L * 1024L * 1024L // 10 MiB
private const val MAX_IDLE_CONNECTIONS = 8
private const val KEEP_ALIVE_DURATION_MINUTES = 2L
private const val MAX_REQUESTS_PER_HOST = 10

@ContributesTo(AppScope::class)
@BindingContainer
object AndroidNetworkBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideConnectivityManager(application: Application): ConnectivityManager =
        application.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @OptIn(ExperimentalCoilApi::class)
    @Provides
    @SingleIn(AppScope::class)
    fun provideImageLoader(
        httpClient: HttpClient,
        application: Context,
        buildConfigProvider: BuildConfigProvider,
    ): ImageLoader = ImageLoader.Builder(context = application)
        .components {
            add(
                KtorNetworkFetcherFactory(
                    httpClient = httpClient,
                    concurrentRequestStrategy = DeDupeConcurrentRequestStrategy(),
                ),
            )
            add(SvgDecoder.Factory(scaleToDensity = true))
        }
        .memoryCache {
            MemoryCache.Builder().maxSizePercent(context = application, percent = MEMORY_CACHE_PERCENT).build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(application.cacheDir.resolve("image_cache").toOkioPath())
                .maxSizePercent(percent = DISK_CACHE_PERCENT)
                .build()
        }
        .logger(logger = if (buildConfigProvider.isDebug) DebugLogger(minLevel = Logger.Level.Verbose) else null)
        .memoryCacheMaxSizePercentWhileInBackground(MEMORY_CACHE_BACKGROUND_PERCENT)
        .crossfade(enable = true)
        .build()

    /**
     * Uses the OkHttp engine, not `Android`. The `Android` engine is backed by [java.net.HttpURLConnection], which on
     * device routes through the platform's bundled OkHttp 2.x fork (`com.android.okhttp`). Cancelling a request while
     * its gzip/chunked response body is still being read trips a re-entrant `AsyncTimeout.enter()` in that fork and
     * crashes with "Unbalanced enter/exit" (Crashlytics 97ae5ea1, 2.8.0 only). Square's OkHttp has no such bug.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideHttpClient(
        application: Context,
        json: Json,
        buildConfigProvider: BuildConfigProvider,
        networkInstrumentation: OkHttpNetworkInstrumentation,
    ): HttpClient = HttpClient(engineFactory = OkHttp) {
        engine {
            config {
                cache(
                    Cache(directory = application.cacheDir.resolve("http_cache"), maxSize = HTTP_CACHE_SIZE_BYTES),
                )
                fastFallback(true)
                connectionPool(
                    ConnectionPool(
                        maxIdleConnections = MAX_IDLE_CONNECTIONS,
                        keepAliveDuration = KEEP_ALIVE_DURATION_MINUTES,
                        timeUnit = TimeUnit.MINUTES,
                    ),
                )
                dispatcher(Dispatcher().apply { maxRequestsPerHost = MAX_REQUESTS_PER_HOST })
            }
            // Flavor-provided analytics hooks: google supplies Datadog's interceptor + event listener so RUM
            // captures per-request network timing; fdroid supplies OkHttpNetworkInstrumentation.NONE (no-op).
            networkInstrumentation.interceptors.forEach { addInterceptor(it) }
            networkInstrumentation.eventListenerFactory?.let { factory -> config { eventListenerFactory(factory) } }
        }
        installApiDefaults(
            json,
            userAgent =
            "Meshtastic-Android/${buildConfigProvider.versionName} (${buildConfigProvider.applicationId})",
            logRequests = buildConfigProvider.isDebug,
        )
    }
}

@ContributesTo(AppScope::class)
@BindingContainer
interface AndroidNetworkBinds {
    @Binds val ApiServiceImpl.bindApiService: ApiService
}
