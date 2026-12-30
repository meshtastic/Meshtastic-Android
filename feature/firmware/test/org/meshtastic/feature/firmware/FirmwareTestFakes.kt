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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.datastore.model.PendingFirmwareRecovery
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.MaintenanceUf2Manifest
import org.meshtastic.core.repository.FirmwareUpdateAuthorization
import org.meshtastic.core.repository.MaintenanceUf2Repository

internal typealias StartUpdateHandler =
    suspend (FirmwareRelease, DeviceHardware, String, (FirmwareUpdateState) -> Unit, CommonUri?) -> FirmwareArtifact?

/** One [FirmwareUpdateManager.startUpdate] call. */
internal data class StartUpdateCall(
    val release: FirmwareRelease,
    val hardware: DeviceHardware,
    val address: String,
    val firmwareUri: CommonUri?,
)

/** Recording [FirmwareUpdateManager]; each entry point returns `null` until its handler is set. */
internal class FakeFirmwareUpdateManager : FirmwareUpdateManager {
    val startUpdateCalls = mutableListOf<StartUpdateCall>()
    var startUpdateHandler: StartUpdateHandler = { _, _, _, _, _ -> null }

    /** The authorization of the manager call currently running or most recently started. */
    var lastAuthorization: FirmwareUpdateAuthorization? = null
        private set

    var recoverDfuDeviceHandler:
        suspend (FirmwareRelease, DeviceHardware, String, (FirmwareUpdateState) -> Unit) -> FirmwareArtifact? =
        { _, _, _, _ ->
            null
        }

    var upgradeBootloaderOverBleHandler:
        suspend (
            FirmwareRelease,
            DeviceHardware,
            String,
            BootloaderDfuZip,
            (FirmwareUpdateState) -> Unit,
        ) -> FirmwareArtifact? =
        { _, _, _, _, _ ->
            null
        }

    override suspend fun startUpdate(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        address: String,
        updateState: (FirmwareUpdateState) -> Unit,
        firmwareUri: CommonUri?,
        authorization: FirmwareUpdateAuthorization?,
    ): FirmwareArtifact? {
        lastAuthorization = authorization
        startUpdateCalls += StartUpdateCall(release, hardware, address, firmwareUri)
        return startUpdateHandler(release, hardware, address, updateState, firmwareUri)
    }

    override suspend fun recoverDfuDevice(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        address: String,
        updateState: (FirmwareUpdateState) -> Unit,
        authorization: FirmwareUpdateAuthorization?,
    ): FirmwareArtifact? {
        lastAuthorization = authorization
        return recoverDfuDeviceHandler(release, hardware, address, updateState)
    }

    override suspend fun upgradeBootloaderOverBle(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        address: String,
        bootloader: BootloaderDfuZip,
        updateState: (FirmwareUpdateState) -> Unit,
        authorization: FirmwareUpdateAuthorization?,
    ): FirmwareArtifact? {
        lastAuthorization = authorization
        return upgradeBootloaderOverBleHandler(release, hardware, address, bootloader, updateState)
    }
}

/** [FirmwareRecoverySource] that records writes; [pending] is only what a test puts there. */
internal class FakeFirmwareRecoverySource : FirmwareRecoverySource {
    override val pending = MutableStateFlow<PendingFirmwareRecovery?>(null)
    val setCalls = mutableListOf<PendingFirmwareRecovery>()
    var clearCount = 0
        private set

    /**
     * When set, [clear] parks on it before recording, so a test can move the world while the verification block is
     * suspended inside the recovery clear.
     */
    var clearGate: (suspend () -> Unit)? = null

    override suspend fun set(recovery: PendingFirmwareRecovery) {
        setCalls += recovery
    }

    override suspend fun clear() {
        clearGate?.invoke()
        clearCount++
    }
}

/** [BootloaderWarningSource] that answers [dismissed] for every address and records dismissals. */
internal class FakeBootloaderWarningSource : BootloaderWarningSource {
    var dismissed = false
    val dismissCalls = mutableListOf<String>()

    override suspend fun isDismissed(address: String): Boolean = dismissed

    override suspend fun dismiss(address: String) {
        dismissCalls += address
    }
}

/** Recording [MaintenanceUf2Repository] serving [snapshot]. */
internal class FakeMaintenanceUf2Repository : MaintenanceUf2Repository {
    var snapshot = MaintenanceUf2Manifest()
    var reconcileCount = 0
        private set

    override suspend fun getSnapshot(): MaintenanceUf2Manifest = snapshot

    override suspend fun reconcile() {
        reconcileCount++
    }
}

/** [FirmwareUsbManager] with inert defaults: no serial ports, no permission, no detach events. */
internal class FakeFirmwareUsbManager : FirmwareUsbManager {
    override var supportsUf2Maintenance = false
    var deviceDetachFlow: Flow<Unit> = emptyFlow()
    var serialPortKeys: Set<String> = emptySet()
    var unblockCdcPort = false
    var serialPermissionGranted = false
    val ensureSerialPermissionCalls = mutableListOf<Long>()

    override fun deviceDetachFlow(): Flow<Unit> = deviceDetachFlow

    override suspend fun serialPortKeys(): Set<String> = serialPortKeys

    override suspend fun unblockCdcPort(excluding: Set<String>, waitMillis: Long, holdMillis: Long): Boolean =
        unblockCdcPort

    override suspend fun ensureSerialPermission(waitMillis: Long): Boolean {
        ensureSerialPermissionCalls += waitMillis
        return serialPermissionGranted
    }
}

/** One [FirmwareFileHandler.extractFirmware] call. */
internal data class ExtractFirmwareCall(
    val uri: CommonUri,
    val hardware: DeviceHardware,
    val fileExtension: String,
    val preferredFilename: String?,
)

/** One [FirmwareFileHandler.createDocumentInTree] call. */
internal data class CreateDocumentCall(val treeUri: CommonUri, val fileName: String, val mimeType: String)

/**
 * Recording [FirmwareFileHandler]; every call answers as an empty handler would (nothing exists, nothing is removable)
 * until a test sets the matching value or handler.
 */
internal class FakeFirmwareFileHandler : NoopFirmwareFileHandler() {
    val deletedFiles = mutableListOf<FirmwareArtifact>()
    val extractFirmwareCalls = mutableListOf<ExtractFirmwareCall>()
    val createDocumentCalls = mutableListOf<CreateDocumentCall>()
    val copyToUriCalls = mutableListOf<Pair<FirmwareArtifact, CommonUri>>()

    var removable = false
    var createdDocument: CommonUri? = null
    var copyResult = 0L
    var getDisplayNameHandler: suspend (CommonUri) -> String? = { null }
    var readSiblingTextHandler: suspend (CommonUri, String) -> String? = { _, _ -> null }
    var importFromUriHandler: suspend (CommonUri) -> FirmwareArtifact? = { null }
    var readBytesHandler: suspend (FirmwareArtifact) -> ByteArray = { ByteArray(0) }
    var extractZipEntriesHandler: suspend (FirmwareArtifact) -> Map<String, ByteArray> = { emptyMap() }
    var extractFirmwareHandler: suspend (ExtractFirmwareCall) -> FirmwareArtifact? = { null }

    override suspend fun deleteFile(file: FirmwareArtifact) {
        deletedFiles += file
    }

    override suspend fun getDisplayName(uri: CommonUri): String? = getDisplayNameHandler(uri)

    override suspend fun readSiblingText(treeUri: CommonUri, fileName: String): String? =
        readSiblingTextHandler(treeUri, fileName)

    override suspend fun importFromUri(uri: CommonUri): FirmwareArtifact? = importFromUriHandler(uri)

    override suspend fun readBytes(artifact: FirmwareArtifact): ByteArray = readBytesHandler(artifact)

    override suspend fun extractZipEntries(artifact: FirmwareArtifact): Map<String, ByteArray> =
        extractZipEntriesHandler(artifact)

    override suspend fun isRemovableDestination(destinationUri: CommonUri): Boolean = removable

    override suspend fun createDocumentInTree(treeUri: CommonUri, fileName: String, mimeType: String): CommonUri? {
        createDocumentCalls += CreateDocumentCall(treeUri, fileName, mimeType)
        return createdDocument
    }

    override suspend fun copyToUri(source: FirmwareArtifact, destinationUri: CommonUri): Long {
        copyToUriCalls += source to destinationUri
        return copyResult
    }

    override suspend fun extractFirmware(
        uri: CommonUri,
        hardware: DeviceHardware,
        fileExtension: String,
        preferredFilename: String?,
    ): FirmwareArtifact? {
        val call = ExtractFirmwareCall(uri, hardware, fileExtension, preferredFilename)
        extractFirmwareCalls += call
        return extractFirmwareHandler(call)
    }
}

/** [FirmwareRetriever] whose downloads answer `null` until a handler is set; calls are counted. */
internal class FakeFirmwareRetriever : FirmwareRetriever(FakeFirmwareFileHandler()) {
    var usbFirmwareCalls = 0
        private set

    var maintenanceUf2Calls = 0
        private set

    var usbFirmwareHandler: suspend () -> FirmwareArtifact? = { null }
    var maintenanceUf2Handler: suspend () -> FirmwareArtifact? = { null }

    override suspend fun retrieveUsbFirmware(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        onProgress: (Float) -> Unit,
    ): FirmwareArtifact? {
        usbFirmwareCalls++
        return usbFirmwareHandler()
    }

    override suspend fun retrieveMaintenanceUf2(
        asset: MaintenanceUf2,
        onProgress: (Float) -> Unit,
    ): FirmwareArtifact? {
        maintenanceUf2Calls++
        return maintenanceUf2Handler()
    }

    override suspend fun retrieveOtaFirmware(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        onProgress: (Float) -> Unit,
    ): FirmwareArtifact? = null

    override suspend fun retrieveEsp32Firmware(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        onProgress: (Float) -> Unit,
    ): FirmwareArtifact? = null

    override suspend fun retrieveBootloaderDfuZip(
        asset: BootloaderDfuZip,
        onProgress: (Float) -> Unit,
    ): FirmwareArtifact? = null
}
