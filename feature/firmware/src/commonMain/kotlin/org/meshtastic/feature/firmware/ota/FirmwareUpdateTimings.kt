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
package org.meshtastic.feature.firmware.ota

import org.meshtastic.feature.firmware.ota.dfu.LEGACY_SESSION_ATTEMPTS
import org.meshtastic.feature.firmware.ota.dfu.LIMITED_SESSION_ATTEMPTS
import org.meshtastic.feature.firmware.ota.dfu.MAX_LEGACY_STALE_RESETS
import org.meshtastic.feature.firmware.ota.dfu.PRE_START_BUDGET
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Every timeout, delay and attempt budget the BLE firmware update engine uses, grouped by the component that reads it.
 */
class FirmwareUpdateTimings(
    val scan: BleScanTimings = BleScanTimings(),
    val dfu: DfuTransportTimings = DfuTransportTimings(),
    val secureDfu: SecureDfuTimings = SecureDfuTimings(),
    val legacyDfu: LegacyDfuTimings = LegacyDfuTimings(),
    val dfuSession: DfuSessionTimings = DfuSessionTimings(),
    val bleOta: BleOtaTimings = BleOtaTimings(),
    val esp32Ota: Esp32OtaTimings = Esp32OtaTimings(),
)

/** Scan retry shape for finding a device in its update mode. */
class BleScanTimings(val retryCount: Int = 3, val retryDelay: Duration = 2.seconds, val timeout: Duration = 10.seconds)

/** Timings both DFU transports share. */
class DfuTransportTimings(
    val connectTimeout: Duration = 15.seconds,
    val commandTimeout: Duration = 30.seconds,
    /** Settle after the Control Point CCCD write is confirmed, before the first command. */
    val subscriptionSettle: Duration = 500.milliseconds,
    /** Bound on a whole firmware stream, the longest operation either transport runs. */
    val streamTimeout: Duration = 15.minutes,
)

class SecureDfuTimings(
    val buttonlessResponseTimeout: Duration = 3.seconds,
    /**
     * Wall-clock cap on the buttonless trigger phase (Secure or Legacy). The device reboots and disconnects after the
     * opcode, and a `WITH_RESPONSE` write blocks on an ATT ACK that never arrives in that race, so a disconnect that
     * does not show within this window means the byte was not received. Exceeds [buttonlessResponseTimeout] plus settle
     * and write overhead.
     */
    val triggerTimeout: Duration = 5.seconds,
    val retryDelay: Duration = 2.seconds,
    val firstChunkDelay: Duration = 400.milliseconds,
    /** Tries for a failed object transfer before giving up. */
    val objectRetryCount: Int = 3,
)

class LegacyDfuTimings(
    /**
     * Bound on the acknowledgement of the Legacy `RESET` (`0x06`) write. Legacy bootloaders may disconnect before
     * acknowledging, so a missing acknowledgement is reported as unacknowledged and teardown plus re-advertisement take
     * over.
     */
    val resetWriteTimeout: Duration = 1.seconds,
    /**
     * Wait for the START_DFU response. The single-bank Adafruit bootloader erases the whole application bank before
     * answering, and with the link live the SoftDevice time-slices each page erase, stretching it to 30-50 s. The
     * disconnect tripwire still fails fast on a real drop, so this only bounds a silent but connected wait.
     */
    val startResponseTimeout: Duration = 90.seconds,
    val validateTimeout: Duration = 60.seconds,
    val disReadTimeout: Duration = 5.seconds,
)

/** Timings and attempt budgets for a whole nRF52 DFU run across reboots, detection and retries. */
class DfuSessionTimings(
    /** Wait for the BLE GATT to release after unbinding the mesh link. */
    val gattReleaseDelay: Duration = 1_500.milliseconds,
    /** Wait after the buttonless trigger for the device to reboot into its bootloader. */
    val rebootWait: Duration = 3.seconds,
    val connectAttempts: Int = 4,
    val connectRetryDelay: Duration = 2.seconds,
    /** Per-service scan timeout for bootloader protocol detection; Legacy and Secure scan in turn. */
    val detectScanTimeout: Duration = 8.seconds,
    /** Delay between whole-session retries, letting the bootloader settle and resume advertising. */
    val sessionRetryDelay: Duration = 2.seconds,
    /** Wait after a reset-prime RESET for the bootloader to reboot and re-advertise a clean OTA session. */
    val resetPrimeRebootWait: Duration = 4.seconds,
    /** Bound, per protocol, on the RESET a cancel sends to a bootloader no session has connected to yet. */
    val cancelResetTimeout: Duration = 15.seconds,
    /** Bound on the bootloader's own SoftDevice and bootloader swap after ACTIVATE. */
    val bootloaderSwapTimeout: Duration = 6.minutes,
    /** The swap never finishes this fast, and scanning it out only spends the scan-start quota. */
    val bootloaderSwapFirstScanDelay: Duration = 30.seconds,
    val preStartBudget: Duration = PRE_START_BUDGET,
    val legacySessionAttempts: Int = LEGACY_SESSION_ATTEMPTS,
    val limitedSessionAttempts: Int = LIMITED_SESSION_ATTEMPTS,
    val maxLegacyStaleResets: Int = MAX_LEGACY_STALE_RESETS,
) {
    init {
        // Checked here, not in DfuAttemptBudget: that one throws after the device has rebooted into its bootloader.
        require(limitedSessionAttempts in 1..legacySessionAttempts) {
            "limitedSessionAttempts ($limitedSessionAttempts) must be in 1..$legacySessionAttempts"
        }
    }
}

/** Timings for the ESP32 unified OTA protocol over BLE. */
class BleOtaTimings(
    val connectionTimeout: Duration = 15.seconds,
    val subscriptionSettle: Duration = 500.milliseconds,
    val erasingTimeout: Duration = 60.seconds,
    val ackTimeout: Duration = 10.seconds,
    val verificationTimeout: Duration = 10.seconds,
    val rebootDelay: Duration = 5.seconds,
    val cacheRefreshReconnectDelay: Duration = 1.seconds,
)

/** Timings for an ESP32 OTA run around the transport: entry confirmation, link release and retries. */
class Esp32OtaTimings(
    /**
     * Wait for the firmware to confirm OTA entry before tearing down the mesh link. The confirmation notification comes
     * before the firmware's 1 s scheduled reboot, so this covers the round trip, not the reboot.
     */
    val preflightTimeout: Duration = 5.seconds,
    val transportRetryDelay: Duration = 2.seconds,
    val bleConnectAttempts: Int = 5,
    val wifiConnectAttempts: Int = 10,
    /** Time for the WiFi OTA loader to reboot, rejoin the network and start its TCP server after confirmation. */
    val wifiReadinessDelay: Duration = 8.seconds,
    /** Wait for the BLE GATT to release after unbinding the mesh link. */
    val gattReleaseDelay: Duration = 1.seconds,
)
