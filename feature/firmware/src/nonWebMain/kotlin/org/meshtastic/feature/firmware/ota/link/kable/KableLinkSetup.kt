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
package org.meshtastic.feature.firmware.ota.link.kable

import com.juul.kable.Peripheral
import com.juul.kable.PeripheralBuilder
import com.juul.kable.ScannerBuilder
import kotlin.time.Duration

/**
 * What the host application contributes to a [KableFirmwareLink]: how its Kable scanners and peripherals are built, and
 * what it records about the connection that is open. The host owns one Kable setup, including its thread pool, so the
 * link takes it from here rather than building a second.
 */
interface KableLinkSetup {
    /** Applies the host's scanner options and Kable logging to [builder]. */
    fun configureScanner(builder: ScannerBuilder)

    /**
     * Applies the host's peripheral options, Kable logging and observation-failure handling to [builder]. [autoConnect]
     * is read when Kable connects, so the link can switch a peripheral from a direct connect to `autoConnect`.
     */
    fun configurePeripheral(builder: PeripheralBuilder, address: String, autoConnect: () -> Boolean)

    /** A connection took ownership of [peripheral], which is connecting to [address]. */
    fun connectionOpened(peripheral: Peripheral, address: String)

    /** A connection released [peripheral]. A host that tracks a current peripheral clears it only if it is this one. */
    fun connectionClosed(peripheral: Peripheral)

    /**
     * The failure to carry as the cause of the
     * [FirmwareScanStartException][org.meshtastic.feature.firmware.ota.link.FirmwareScanStartException] for a scan that
     * could not start. A host returns its own typed exception wrapping [cause], so its error reporting recognizes the
     * failure.
     */
    fun scanStartCause(reason: ScanStartReason, cause: Throwable, retryAfter: Duration?): Throwable

    /** [error] as the host's "this device has no Bluetooth LE" failure, or `null` when the host has no such type. */
    fun bluetoothUnsupported(error: IllegalStateException): Throwable?
}

/** Why a scan could not start. */
enum class ScanStartReason {
    ApplicationRegistrationFailed,
    MissingScanPermission,
    ScanningTooFrequently,
    BluetoothDisabled,
    LocationServicesDisabled,
}
