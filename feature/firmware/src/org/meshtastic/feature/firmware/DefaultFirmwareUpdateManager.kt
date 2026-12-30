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

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.common.state.RadioOperation
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.repository.FirmwareUpdateAuthorization
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.core.repository.isBle
import org.meshtastic.core.repository.isSerial
import org.meshtastic.core.repository.isTcp
import org.meshtastic.sdk.firmwareupdate.FirmwareImage
import org.meshtastic.sdk.firmwareupdate.FirmwareUpdater
import org.meshtastic.sdk.firmwareupdate.UpdateEvent

/** Which update path a connection and device architecture take. */
internal enum class FirmwareUpdateRoute {
    Usb,
    NordicDfu,
    Esp32Ota,
}

/**
 * Default [FirmwareUpdateManager] that routes to the correct handler based on the current connection type and device
 * architecture.
 *
 * The BLE routes take a prepared [FirmwareImage] from [FirmwareImageObtainer], run it through the SDK's updater
 * ([FirmwareUpdater]) and map its [UpdateEvent]s through an [UpdateStateMapper]; the returned artifact is the
 * downloaded file the caller deletes.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultFirmwareUpdateManager(
    private val radioPrefs: RadioPrefs,
    private val updater: FirmwareUpdater,
    private val meshLink: RadioMeshLink,
    private val usbUpdateHandler: UsbUpdateHandler,
    private val imageObtainer: FirmwareImageObtainer,
    private val radioOperationLock: RadioOperationLock,
    private val firmwareUpdateStatusRepository: FirmwareUpdateStatusRepository,
) : FirmwareUpdateManager {

    override suspend fun startUpdate(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        address: String,
        updateState: (FirmwareUpdateState) -> Unit,
        firmwareUri: CommonUri?,
        authorization: FirmwareUpdateAuthorization?,
    ): FirmwareArtifact? = radioOperationLock.withOperation(RadioOperation.FirmwareUpdate) {
        val target = getTarget(address)
        when (route(hardware)) {
            FirmwareUpdateRoute.Usb ->
                usbUpdateHandler.startUpdate(
                    release = release,
                    hardware = hardware,
                    target = target,
                    updateState = updateState,
                    firmwareUri = firmwareUri,
                )

            FirmwareUpdateRoute.NordicDfu ->
                nordicDfu(release, hardware, target, updateState, firmwareUri, authorization)

            FirmwareUpdateRoute.Esp32Ota -> {
                val obtained = imageObtainer.esp32(release, hardware, firmwareUri, updateState)
                obtained.image?.let {
                    firmwareUpdateStatusRepository.beginOtaUpdate()
                    try {
                        runUpdate(it, target, authorization, updateState)
                    } finally {
                        // A radio that rejects the OTA request never reaches release(), which would end the
                        // preflight.
                        firmwareUpdateStatusRepository.endOtaUpdate()
                    }
                }
                obtained.artifact
            }
        }
    }

    override suspend fun recoverDfuDevice(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        address: String,
        updateState: (FirmwareUpdateState) -> Unit,
        authorization: FirmwareUpdateAuthorization?,
    ): FirmwareArtifact? = radioOperationLock.withOperation(RadioOperation.FirmwareUpdate) {
        // Recovery is inherently a BLE DFU operation — route straight to the DFU handler rather than the
        // connection-type dispatch in route(), which would fail with no live connection. The handler derives
        // MAC+1 from address and its buttonless trigger already no-ops when the device is already in DFU mode.
        nordicDfu(release, hardware, address, updateState, firmwareUri = null, authorization = authorization)
    }

    override suspend fun upgradeBootloaderOverBle(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        address: String,
        bootloader: BootloaderDfuZip,
        updateState: (FirmwareUpdateState) -> Unit,
        authorization: FirmwareUpdateAuthorization?,
    ): FirmwareArtifact? = radioOperationLock.withOperation(RadioOperation.FirmwareUpdate) {
        check(radioPrefs.isBle() && hardware.isNrf52Arc) { "BLE bootloader upgrade needs an nRF52 node on BLE" }
        val obtained = imageObtainer.nordicBootloaderUpgrade(release, hardware, bootloader, updateState)
        obtained.image?.let {
            runUpdate(it, address, authorization, updateState)
        }
        obtained.artifact
    }

    private suspend fun nordicDfu(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        target: String,
        updateState: (FirmwareUpdateState) -> Unit,
        firmwareUri: CommonUri?,
        authorization: FirmwareUpdateAuthorization?,
    ): FirmwareArtifact? {
        val obtained = imageObtainer.nordicDfu(release, hardware, firmwareUri, updateState)
        obtained.image?.let {
            runUpdate(it, target, authorization, updateState)
        }
        return obtained.artifact
    }

    private suspend fun runUpdate(
        image: FirmwareImage,
        address: String,
        authorization: FirmwareUpdateAuthorization?,
        updateState: (FirmwareUpdateState) -> Unit,
    ) {
        val flashAuthorization =
            requireNotNull(authorization) { "A wireless firmware update requires a flash authorization" }
        val mapper = UpdateStateMapper(updateState)
        updater.update(image, address, meshLink.forAuthorization(flashAuthorization)).collect(mapper::onEvent)
    }

    internal fun route(hardware: DeviceHardware): FirmwareUpdateRoute = when {
        radioPrefs.isSerial() -> {
            if (hardware.isEsp32Arc) {
                error("Serial/USB firmware update not supported for ESP32 devices")
            }
            FirmwareUpdateRoute.Usb
        }

        radioPrefs.isBle() -> {
            if (hardware.isEsp32Arc) {
                FirmwareUpdateRoute.Esp32Ota
            } else {
                FirmwareUpdateRoute.NordicDfu
            }
        }

        radioPrefs.isTcp() -> {
            if (hardware.isEsp32Arc) {
                FirmwareUpdateRoute.Esp32Ota
            } else {
                error("Wi-Fi OTA only supported for ESP32 devices")
            }
        }

        else -> error("Unknown connection type for firmware update")
    }

    internal fun getTarget(address: String): String = when {
        radioPrefs.isSerial() -> ""
        radioPrefs.isBle() -> address
        radioPrefs.isTcp() -> address
        else -> ""
    }
}
