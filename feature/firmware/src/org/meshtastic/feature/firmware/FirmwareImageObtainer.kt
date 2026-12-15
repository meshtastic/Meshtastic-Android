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

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_update_bootloader_downloading
import org.meshtastic.core.resources.firmware_update_bootloader_unverified
import org.meshtastic.core.resources.firmware_update_extracting
import org.meshtastic.core.resources.firmware_update_not_found_in_release
import org.meshtastic.core.resources.firmware_update_ota_failed
import org.meshtastic.core.resources.firmware_update_retrieval_failed
import org.meshtastic.core.resources.firmware_update_starting_dfu
import org.meshtastic.feature.firmware.di.FirmwareEngineLog
import org.meshtastic.sdk.LogSink
import org.meshtastic.sdk.firmwareupdate.FirmwareImage
import org.meshtastic.sdk.firmwareupdate.FirmwareImageException
import org.meshtastic.sdk.firmwareupdate.NordicBootloader

/** An image ready for an update handler, or null when obtaining it failed and the failure was reported. */
internal class ObtainedImage<T : Any>(val artifact: FirmwareArtifact?, val image: T?)

/**
 * Downloads or imports a firmware image and unpacks it for the BLE update handlers, reporting progress and failures
 * through the same states the handlers used to. [ObtainedImage.artifact] is the caller's to delete once the update
 * ends.
 */
@SingleIn(AppScope::class)
@Inject
class FirmwareImageObtainer(
    private val firmwareRetriever: FirmwareRetriever,
    private val firmwareFileHandler: FirmwareFileHandler,
    @FirmwareEngineLog private val log: LogSink,
) {

    internal suspend fun nordicDfu(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        firmwareUri: CommonUri?,
        updateState: (FirmwareUpdateState) -> Unit,
    ): ObtainedImage<FirmwareImage.NordicApplication> {
        var artifact: FirmwareArtifact? = null
        return try {
            withContext(ioDispatcher) {
                artifact = obtainDfuZip(release, hardware, firmwareUri, updateState)
                val zip = artifact ?: return@withContext ObtainedImage(null, null)
                updateState(
                    FirmwareUpdateState.Processing(
                        ProgressState(UiText.Resource(Res.string.firmware_update_starting_dfu)),
                        FirmwareUpdateStage.Preparing,
                    ),
                )
                ObtainedImage(zip, FirmwareImage.NordicApplication.fromZipEntries(extractPackageEntries(zip), log))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Logger.e(e) { "DFU: update failed" }
            updateState(e.toErrorState())
            ObtainedImage(artifact, null)
        }
    }

    /** Both packages are fetched and checked before the device leaves its application. */
    internal suspend fun nordicBootloaderUpgrade(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        asset: BootloaderDfuZip,
        updateState: (FirmwareUpdateState) -> Unit,
    ): ObtainedImage<FirmwareImage.NordicBootloaderUpgrade> {
        var appZip: FirmwareArtifact? = null
        var bootloaderZip: FirmwareArtifact? = null
        return try {
            withContext(ioDispatcher) {
                appZip = obtainDfuZip(release, hardware, null, updateState)
                val appArtifact = appZip ?: return@withContext ObtainedImage(null, null)
                val appPkg = FirmwareImage.NordicApplication.fromZipEntries(extractPackageEntries(appArtifact), log)

                bootloaderZip =
                    downloadWithProgress(
                        updateState,
                        UiText.Resource(Res.string.firmware_update_bootloader_downloading),
                    ) { onProgress ->
                        firmwareRetriever.retrieveBootloaderDfuZip(asset, onProgress)
                    }
                val bootloaderArtifact =
                    bootloaderZip
                        ?: run {
                            updateState(
                                FirmwareUpdateState.Error(
                                    UiText.Resource(Res.string.firmware_update_bootloader_unverified, asset.fileName),
                                    nothingWritten = true,
                                ),
                            )
                            return@withContext ObtainedImage(appArtifact, null)
                        }
                val bootloaderPkg = NordicBootloader.fromZipEntries(extractPackageEntries(bootloaderArtifact))
                ObtainedImage(
                    appArtifact,
                    FirmwareImage.NordicBootloaderUpgrade(appPkg, bootloaderPkg, asset.toBootloaderTarget()),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Logger.e(e) { "Bootloader DFU: failed" }
            updateState(e.toErrorState())
            ObtainedImage(appZip, null)
        } finally {
            bootloaderZip?.let { withContext(NonCancellable) { firmwareFileHandler.deleteFile(it) } }
        }
    }

    internal suspend fun esp32(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        firmwareUri: CommonUri?,
        updateState: (FirmwareUpdateState) -> Unit,
    ): ObtainedImage<FirmwareImage.Esp32> {
        var artifact: FirmwareArtifact? = null
        return try {
            withContext(ioDispatcher) {
                artifact = obtainEsp32File(release, hardware, firmwareUri, updateState)
                val file = artifact ?: return@withContext ObtainedImage(null, null)
                ObtainedImage(file, FirmwareImage.Esp32(firmwareFileHandler.readBytes(file).toByteString()))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Logger.e(e) { "ESP32 OTA: Unexpected error" }
            updateState(
                FirmwareUpdateState.Error(
                    UiText.Resource(Res.string.firmware_update_retrieval_failed),
                    details = UiText.Resource(Res.string.firmware_update_ota_failed, e.message.orEmpty()),
                ),
            )
            ObtainedImage(artifact, null)
        }
    }

    private suspend fun obtainDfuZip(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        firmwareUri: CommonUri?,
        updateState: (FirmwareUpdateState) -> Unit,
    ): FirmwareArtifact? {
        if (firmwareUri != null) {
            return FirmwareArtifact(uri = firmwareUri, fileName = firmwareUri.pathSegments.lastOrNull())
        }
        val path =
            downloadWithProgress(updateState) { onProgress ->
                firmwareRetriever.retrieveOtaFirmware(release, hardware, onProgress)
            }
        if (path == null) reportNotFound(hardware, updateState)
        return path
    }

    private suspend fun obtainEsp32File(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        firmwareUri: CommonUri?,
        updateState: (FirmwareUpdateState) -> Unit,
    ): FirmwareArtifact? = if (firmwareUri != null) {
        updateState(
            FirmwareUpdateState.Processing(
                ProgressState(message = UiText.Resource(Res.string.firmware_update_extracting)),
                FirmwareUpdateStage.Preparing,
            ),
        )
        firmwareFileHandler.importFromUri(firmwareUri)
    } else {
        val file =
            downloadWithProgress(updateState) { onProgress ->
                firmwareRetriever.retrieveEsp32Firmware(release, hardware, onProgress)
            }
        if (file == null) reportNotFound(hardware, updateState)
        file
    }

    // Nothing reached the device, so the recovery flow has nothing to finish.
    private fun reportNotFound(hardware: DeviceHardware, updateState: (FirmwareUpdateState) -> Unit) = updateState(
        FirmwareUpdateState.Error(
            UiText.Resource(Res.string.firmware_update_not_found_in_release, hardware.displayName),
            nothingWritten = true,
        ),
    )

    /** Unzips [artifact]; a size-limit or corrupt-archive failure surfaces as [FirmwareImageException]. */
    private suspend fun extractPackageEntries(artifact: FirmwareArtifact): Map<String, ByteString> = try {
        firmwareFileHandler.extractZipEntries(artifact).mapValues { it.value.toByteString() }
    } catch (e: CancellationException) {
        throw e
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
        throw FirmwareImageException("Could not read the DFU zip: ${e.message}", e)
    }
}
