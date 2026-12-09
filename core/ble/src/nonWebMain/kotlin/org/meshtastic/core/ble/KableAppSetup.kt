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
package org.meshtastic.core.ble

import com.juul.kable.Peripheral
import com.juul.kable.PeripheralBuilder
import com.juul.kable.ScannerBuilder
import org.meshtastic.core.model.util.anonymize
import kotlin.time.Duration

/**
 * The app's Kable setup for a second Kable client, the firmware updater, so it shares this module's one thread pool,
 * logging and active-connection record instead of building its own.
 */
class KableAppSetup(private val loggingConfig: BleLoggingConfig) {
    fun configureScanner(builder: ScannerBuilder) {
        builder.platformScanConfig()
        builder.logging { applyConfig(loggingConfig) }
    }

    fun configurePeripheral(builder: PeripheralBuilder, address: String, autoConnect: () -> Boolean) {
        builder.meshtasticConfig(loggingConfig, address.anonymize()) {}
        builder.platformConfig(MeshtasticBleDevice(address), autoConnect)
    }

    /** Records [peripheral] as the active connection, which bond-event logging and `MeshtasticBleDevice` read. */
    fun connectionOpened(peripheral: Peripheral, address: String) {
        ActiveBleConnection.active = ActiveConnection(peripheral, address)
    }

    /**
     * Clears the active connection only when it is [peripheral], so a stale close cannot clobber a newer connection.
     */
    fun connectionClosed(peripheral: Peripheral) {
        if (ActiveBleConnection.active?.peripheral === peripheral) ActiveBleConnection.active = null
    }

    /**
     * A [BleScanStartException] for the [BleScanStartFailureReason] named [reasonName], which reporting treats as
     * expected.
     */
    fun scanStartFailure(reasonName: String, cause: Throwable, retryAfter: Duration?): Throwable =
        BleScanStartException(BleScanStartFailureReason.valueOf(reasonName), cause, retryAfter)

    /** [error] as a [BluetoothUnsupportedException] when it is Kable's "no Bluetooth adapter" failure, else `null`. */
    fun bluetoothUnsupported(error: IllegalStateException): Throwable? = error.asBluetoothUnsupportedExceptionOrNull()
}
