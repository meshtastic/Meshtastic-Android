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
package org.meshtastic.feature.firmware

import org.meshtastic.core.model.FirmwareReleaseType

data class FirmwareUpdateActions(
    val onReleaseTypeSelect: (FirmwareReleaseType) -> Unit,
    /** Starts the update; `true` means the user opted into wiping the device as part of it (default off in the UI). */
    val onStartUpdate: (Boolean) -> Unit,
    val onPickFile: () -> Unit,
    /** Saves the update file through a file picker; null where the platform picks the whole drive instead. */
    val onSaveFile: ((String) -> Unit)?,
    /** Pick the device's UF2 volume for a maintenance pass, which vets the drive before writing to it. */
    val onPickVolume: () -> Unit,
    val onBootloaderUpgrade: () -> Unit,
    /** Upgrades the bootloader over BLE, then reinstalls the selected release. */
    val onBleBootloaderUpgrade: () -> Unit,
    val onConfirmBootloaderUpgrade: () -> Unit,
    /** Leaves the bootloader as it is and moves on to reinstalling the firmware. */
    val onSkipBootloaderUpgrade: () -> Unit,
    val onConfirmLocalFile: () -> Unit,
    val onDismissLocalFile: () -> Unit,
    val onRetry: () -> Unit,
    /** Waits again for the flashed device to come back, without flashing it again. */
    val onRetryVerification: () -> Unit,
    val onCancel: () -> Unit,
    /** Opens Chirpy Hop over the screen while an update runs. */
    val onPlayChirpyHop: () -> Unit,
    val onDone: () -> Unit,
    val onDismissBootloaderWarning: () -> Unit,
    /** Opens the radio's Bluetooth settings, where its pairing mode is changed. */
    val onOpenBluetoothSettings: () -> Unit,
)
