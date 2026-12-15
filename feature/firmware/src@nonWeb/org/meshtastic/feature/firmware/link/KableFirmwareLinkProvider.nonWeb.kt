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
package org.meshtastic.feature.firmware.link

import com.juul.kable.Peripheral
import com.juul.kable.PeripheralBuilder
import com.juul.kable.ScannerBuilder
import kotlinx.coroutines.CoroutineDispatcher
import org.meshtastic.core.ble.BleLoggingConfig
import org.meshtastic.core.ble.BleScanStartFailureReason
import org.meshtastic.core.ble.KableAppSetup
import org.meshtastic.sdk.LogSink
import org.meshtastic.sdk.firmwareupdate.FirmwareUpdater
import org.meshtastic.sdk.firmwareupdate.createKableFirmwareUpdater
import org.meshtastic.sdk.firmwareupdate.link.kable.KableLinkSetup
import org.meshtastic.sdk.firmwareupdate.link.kable.ScanStartReason
import kotlin.time.Duration.Companion.milliseconds

internal actual fun createAppFirmwareUpdater(
    bleLogging: BleLoggingConfig,
    ioDispatcher: CoroutineDispatcher,
    defaultDispatcher: CoroutineDispatcher,
    log: LogSink,
): FirmwareUpdater =
    createKableFirmwareUpdater(AppKableLinkSetup(KableAppSetup(bleLogging)), ioDispatcher, defaultDispatcher, log)

/**
 * The app's [KableLinkSetup]: `core.ble`'s Kable setup, so the link shares its thread pool and active-connection
 * record.
 */
internal class AppKableLinkSetup(private val app: KableAppSetup) : KableLinkSetup {
    override fun configureScanner(builder: ScannerBuilder) = app.configureScanner(builder)

    override fun configurePeripheral(builder: PeripheralBuilder, address: String, autoConnect: () -> Boolean) =
        app.configurePeripheral(builder, address, autoConnect)

    override fun connectionOpened(peripheral: Peripheral, address: String) = app.connectionOpened(peripheral, address)

    override fun connectionClosed(peripheral: Peripheral) = app.connectionClosed(peripheral)

    override fun scanStartCause(reason: ScanStartReason, cause: Throwable, retryAfterMillis: Long?): Throwable =
        app.scanStartFailure(reason.toBleReason(), cause, retryAfterMillis?.milliseconds)

    override fun bluetoothUnsupported(error: IllegalStateException): Throwable? = app.bluetoothUnsupported(error)
}

internal fun ScanStartReason.toBleReason(): BleScanStartFailureReason = when (this) {
    ScanStartReason.ApplicationRegistrationFailed -> BleScanStartFailureReason.ApplicationRegistrationFailed
    ScanStartReason.MissingScanPermission -> BleScanStartFailureReason.MissingScanPermission
    ScanStartReason.ScanningTooFrequently -> BleScanStartFailureReason.ScanningTooFrequently
    ScanStartReason.BluetoothDisabled -> BleScanStartFailureReason.BluetoothDisabled
    ScanStartReason.LocationServicesDisabled -> BleScanStartFailureReason.LocationServicesDisabled
}
