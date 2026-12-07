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

import org.meshtastic.feature.firmware.ota.dfu.DfuException

/** What a BLE or WiFi update reports as it runs. The app turns these into screen state and text. */
internal sealed interface UpdateEvent {
    /** A step with its own status line and no progress. */
    sealed interface Phase : UpdateEvent

    data object EnablingDfu : Phase

    data object WaitingForReboot : Phase

    /** WiFi OTA is looking for the device on the LAN. */
    data object SearchingDevice : Phase

    data class Connecting(val attempt: Int, val attempts: Int) : Phase

    data object StartingOta : Phase

    data object StartingDfu : Phase

    data object Erasing : Phase

    /** The bootloader is erasing flash before it accepts data. */
    data object PreparingFlash : Phase

    /** Streaming of [image] begins at zero. [lowSpeed] is a bootloader that only negotiated small packets. */
    data class Streaming(val image: UploadImage, val lowSpeed: Boolean) : UpdateEvent

    data class Progress(val fraction: Float, val totalBytes: Int) : UpdateEvent

    data object Validating : Phase

    /** The new bootloader is swapping itself in. */
    data object BootloaderInstalling : Phase

    data class RetryScheduled(val attempt: Int, val attempts: Int) : Phase

    data class Completed(val lowSpeed: Boolean) : UpdateEvent

    /**
     * @property writeStarted True once a firmware transfer began in this run, so the device may have no application.
     * @property firmwareReinstalled True when the firmware was written back and only the bootloader check failed, so
     *   the device should boot its firmware and is verified before the failure is shown.
     * @property notInUpdateMode True when the radio was asked to restart into update mode and no bootloader was ever
     *   seen or connected, so it most likely restarted straight back into its firmware.
     */
    data class Failed(
        val failure: UpdateFailure,
        val nothingWritten: Boolean = false,
        val writeStarted: Boolean = false,
        val firmwareReinstalled: Boolean = false,
        val notInUpdateMode: Boolean = false,
    ) : UpdateEvent
}

internal enum class UploadImage {
    Application,
    Bootloader,

    /** The application again, which staging the new bootloader erased. */
    ApplicationAfterBootloader,
}

internal sealed interface UpdateFailure {
    data object StartTimedOut : UpdateFailure

    data class BootloaderMismatch(val reportedModel: String?, val expectedModel: String) : UpdateFailure

    /** The bootloader did not re-advertise after swapping itself in. */
    data object BootloaderNotBack : UpdateFailure

    data class BootloaderNotUpgraded(val installed: String, val expected: String) : UpdateFailure

    /** The bootloader after the swap did not report a version, so the upgrade cannot be confirmed. */
    data object BootloaderUnverified : UpdateFailure

    /** The bootloader already runs this build at [installed], so nothing was written. */
    data class BootloaderAlreadyCurrent(val installed: String) : UpdateFailure

    data object HashRejected : UpdateFailure

    /** The device refused OTA entry and said why. */
    data class DeviceRefused(val reason: String) : UpdateFailure

    data class Other(val message: String) : UpdateFailure
}

internal fun Exception.toFailedEvent(writeStarted: Boolean = false): UpdateEvent.Failed = UpdateEvent.Failed(
    failure =
    when (this) {
        is DfuException.StartTimedOut -> UpdateFailure.StartTimedOut
        is DfuException.BootloaderMismatch -> UpdateFailure.BootloaderMismatch(reported.model, expectedModel)
        is DfuException.BootloaderAlreadyCurrent -> UpdateFailure.BootloaderAlreadyCurrent(installed)
        is DfuException.BootloaderSwapTimeout -> UpdateFailure.BootloaderNotBack
        else -> UpdateFailure.Other(message.orEmpty())
    },
    // A refusal on a retry can follow a transfer that already erased the application.
    nothingWritten = !writeStarted && (this as? FirmwareUpdateException)?.nothingWritten == true,
    writeStarted = writeStarted,
)
