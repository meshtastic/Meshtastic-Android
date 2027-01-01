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
package org.meshtastic.desktop.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import kotlinx.serialization.json.Json
import org.meshtastic.core.network.installApiDefaults
import org.meshtastic.core.network.service.ApiService
import org.meshtastic.core.network.service.ApiServiceImpl
import org.meshtastic.core.repository.AppIconBadge
import org.meshtastic.desktop.DesktopBuildConfig
import org.meshtastic.desktop.badge.DesktopAppIconBadge
import org.meshtastic.desktop.notification.DesktopOS
import org.meshtastic.desktop.notification.LinuxNotificationSender
import org.meshtastic.desktop.notification.MacOSNotificationSender
import org.meshtastic.desktop.notification.NativeNotificationSender
import org.meshtastic.desktop.notification.NotificationClicks
import org.meshtastic.desktop.notification.WindowsToastNotificationSender

/**
 * Desktop runtime wiring: the radio stack, notifications and networking the JVM host owns.
 *
 * The service state, message queue, notification dispatch and empty asset reader come from `core:service` and
 * `core:data`'s `jvmWasm` source sets; `DesktopNotificationManager` binds `NotificationManager` through its own
 * annotations.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DesktopRuntimeBindings {

    /**
     * Only the Linux sender holds a native handle; the others are stateless. `Main.kt` closes it explicitly during
     * shutdown, because annotations have no `onClose` equivalent.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideNativeNotificationSender(): NativeNotificationSender = when (DesktopOS.current()) {
        DesktopOS.Linux -> LinuxNotificationSender()
        DesktopOS.MacOS -> MacOSNotificationSender()
        DesktopOS.Windows -> WindowsToastNotificationSender(onClick = NotificationClicks::open)
    }

    /** The dock badge for the unread count; see [UnreadBadgeSync][org.meshtastic.core.service.UnreadBadgeSync]. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideAppIconBadge(): AppIconBadge = DesktopAppIconBadge()

    /** The real `ApiService` over its own disk-cached copy of the shared client below; see [withApiCache]. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideApiService(httpClient: HttpClient): ApiService =
        ApiServiceImpl(httpClient.withApiCache(preparedHttpCacheDir()))

    /** Ktor [HttpClient] for JVM/Desktop, the equivalent of the Android app's OkHttp-backed client. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideHttpClient(json: Json): HttpClient = HttpClient(Java) {
        engine {
            protocolVersion = java.net.http.HttpClient.Version.HTTP_2
            config { followRedirects(java.net.http.HttpClient.Redirect.NORMAL) }
        }
        installApiDefaults(
            json,
            userAgent = "Meshtastic-Desktop/${DesktopBuildConfig.VERSION_NAME}",
            logRequests = DesktopBuildConfig.IS_DEBUG,
        )
    }
}
