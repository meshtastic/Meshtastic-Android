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
package org.meshtastic.feature.firmware.di

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.ble.BleLoggingConfig
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.feature.firmware.link.createAppFirmwareUpdater
import org.meshtastic.sdk.LogLevel
import org.meshtastic.sdk.LogSink
import org.meshtastic.sdk.firmwareupdate.FirmwareUpdater

/** Marks the [LogSink] the firmware update engine logs through, so it is never taken for the radio link's sink. */
@Qualifier annotation class FirmwareEngineLog

@ContributesTo(AppScope::class)
@BindingContainer
object FirmwareEngineBindings {
    @Provides
    @SingleIn(AppScope::class)
    @FirmwareEngineLog
    fun provideFirmwareEngineLogSink(): LogSink = LogSink { level, tag, message, cause ->
        val logger = Logger.withTag(tag)
        when (level) {
            LogLevel.VERBOSE -> logger.v(cause) { message }
            LogLevel.DEBUG -> logger.d(cause) { message }
            LogLevel.INFO -> logger.i(cause) { message }
            LogLevel.WARN -> logger.w(cause) { message }
            LogLevel.ERROR -> logger.e(cause) { message }
            LogLevel.NONE -> Unit
        }
    }

    @Provides
    @SingleIn(AppScope::class)
    fun provideFirmwareUpdater(
        bleLogging: BleLoggingConfig,
        dispatchers: CoroutineDispatchers,
        @FirmwareEngineLog log: LogSink,
    ): FirmwareUpdater = createAppFirmwareUpdater(bleLogging, ioDispatcher, dispatchers.default, log)
}
