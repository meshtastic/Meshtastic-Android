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

import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.DeviceVersion
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.MaintenanceUf2Manifest
import org.meshtastic.core.model.SoftDeviceVariant
import org.meshtastic.core.model.asDeviceVersion
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_maintenance_data_unavailable
import org.meshtastic.core.resources.firmware_maintenance_no_release
import org.meshtastic.core.resources.firmware_maintenance_not_a_bootloader_volume
import org.meshtastic.core.resources.firmware_maintenance_softdevice_conflict
import org.meshtastic.core.resources.firmware_maintenance_unknown_board
import org.meshtastic.core.resources.firmware_maintenance_unknown_softdevice
import org.meshtastic.core.resources.firmware_maintenance_unsupported_device
import org.meshtastic.core.resources.firmware_maintenance_wrong_destination

/**
 * Which leg of a multi-pass USB/UF2 sequence a file-save prompt belongs to.
 *
 * Also the recomposition key for the instruction dialog in `AwaitingFileSaveState`. Every sequence shipped today is
 * (FactoryErase | BootloaderUpgrade) → Firmware, so the key always changes between passes; a future sequence with two
 * consecutive identical steps would need a pass index added here.
 */
enum class UsbFileSaveStep {
    /**
     * The release firmware image — the only pass in a plain update, and the last pass of every maintenance sequence.
     */
    Firmware,

    /** The factory-erase image, which wipes the internal filesystem and re-enters UF2 DFU. */
    FactoryErase,

    /** An OTAFIX bootloader self-update image. */
    BootloaderUpgrade,

    ;

    /**
     * True when writing this image may leave the device without a usable application, making the *next* pass mandatory
     * rather than optional. Drives back-navigation gating and the "no abort edge" retry behaviour.
     *
     * Deliberately conservative: a bootloader-driven factory erase leaves the application installed, but the user opted
     * into erase-then-reinstall, and the sequence cannot know which erase path it will take until the drive is read.
     */
    val isDestructive: Boolean
        get() = this != Firmware
}

/** A maintenance operation the user can start from the Ready state. */
enum class UsbMaintenanceRequest {
    FactoryErase,
    BootloaderUpgrade,
}

/** Why a maintenance action cannot run. Surfaced as explanatory copy rather than silently hiding the action. */
@Suppress("UndocumentedPublicProperty")
enum class UsbMaintenanceRefusal {
    /**
     * The device's SoftDevice variant could not be resolved, so no erase image can be chosen safely. Covers an absent
     * or malformed metadata asset, an unmapped hardware model, and a device reporting a target we have no mapping for.
     */
    UnknownSoftDevice,

    /** The architecture has no UF2 erase path at all (ESP32, portduino). */
    UnsupportedArchitecture,

    /**
     * The architecture has a UF2 erase path, but the manifest carries no image for it — never fetched or seeded, or a
     * row naming an unsafe file. Distinct from [UnsupportedArchitecture] so the copy reflects "not available right now"
     * rather than "not possible on this device".
     */
    MaintenanceDataUnavailable,

    /** No release firmware is selected, so there would be nothing to re-flash after erasing. */
    NoFirmwareRelease,

    /** The picked destination is not on removable storage, so it cannot be a mounted bootloader volume. */
    DestinationNotRemovable,

    /**
     * The picked volume exposes no readable `INFO_UF2.TXT`, so it is not an Adafruit-family UF2 bootloader drive. Also
     * the outcome when a device rebooted into CDC-only bootloader mode, where no mass-storage volume exists at all.
     */
    NotABootloaderVolume,

    /**
     * The volume's reported SoftDevice contradicts the bundled map. One of the two is wrong and we cannot tell which,
     * so refuse — and treat the map row as suspect.
     */
    SoftDeviceConflict,

    /** No OTAFIX image is published for the Board-ID this volume reports. */
    UnknownBoardId,
}

/**
 * The single mapping from [UsbMaintenanceRefusal] to user-facing copy.
 *
 * Shared by the ViewModel (wraps it in [org.meshtastic.feature.firmware.FirmwareUpdateState.Error] for a refusal raised
 * mid-flow) and the pre-flight card (resolves it via [UiText.asString] next to the disabled button) so the two call
 * sites can never drift out of sync with each other.
 */
internal fun usbMaintenanceRefusalMessage(reason: UsbMaintenanceRefusal): UiText = when (reason) {
    UsbMaintenanceRefusal.UnknownSoftDevice -> UiText.Resource(Res.string.firmware_maintenance_unknown_softdevice)

    UsbMaintenanceRefusal.UnsupportedArchitecture ->
        UiText.Resource(Res.string.firmware_maintenance_unsupported_device)

    UsbMaintenanceRefusal.MaintenanceDataUnavailable ->
        UiText.Resource(Res.string.firmware_maintenance_data_unavailable)

    UsbMaintenanceRefusal.NoFirmwareRelease -> UiText.Resource(Res.string.firmware_maintenance_no_release)

    UsbMaintenanceRefusal.DestinationNotRemovable ->
        UiText.Resource(Res.string.firmware_maintenance_wrong_destination)

    UsbMaintenanceRefusal.NotABootloaderVolume ->
        UiText.Resource(Res.string.firmware_maintenance_not_a_bootloader_volume)

    UsbMaintenanceRefusal.SoftDeviceConflict -> UiText.Resource(Res.string.firmware_maintenance_softdevice_conflict)

    UsbMaintenanceRefusal.UnknownBoardId -> UiText.Resource(Res.string.firmware_maintenance_unknown_board)
}

/**
 * Which maintenance affordances the Ready state should show, precomputed by the ViewModel.
 *
 * Follows the `showBootloaderWarning` precedent: the screen stays dumb and the decision stays unit-testable.
 *
 * @property show Whether the maintenance section appears at all.
 * @property eraseRefusal Non-null when erase is shown but cannot run; the reason is displayed and the action disabled.
 * @property showBootloaderUpgrade Whether a bootloader-upgrade action is offered. Absent (not refused) when no image is
 *   mapped for the board — an unmapped board is a coverage gap, not a safety decision the user can act on.
 * @property latestBootloader The OTAFIX release the upgrade installs, shown next to the action only while the device
 *   reports no bootloader version; otherwise the device card shows installed against latest.
 */
data class UsbMaintenanceGate(
    val show: Boolean = false,
    val eraseRefusal: UsbMaintenanceRefusal? = null,
    val showBootloaderUpgrade: Boolean = false,
    val latestBootloader: String? = null,
)

/**
 * The bootloader a mounted drive reports next to the one the upgrade would install.
 *
 * @property installed From the drive's `INFO_UF2.TXT`, or `null` when it reports none.
 * @property available [MaintenanceUf2Manifest.otafixReleaseTag].
 */
data class BootloaderVersions(val installed: String?, val available: String) {
    /** Exact match only: bench and vendor builds carry tags with no order to trust, so anything else just differs. */
    val isCurrent: Boolean
        get() = installed != null && installed == available
}

/**
 * Decides which maintenance actions are available for [hardware] on [updateMethod].
 *
 * Pure and total: every refusal is represented, and nothing here can fall back to a default erase image.
 *
 * @param hasRelease Whether a firmware release is selected. Erasing without one would strand the device with no
 *   application, so the whole section is hidden.
 * @param platformSupportsMaintenance Whether this platform can run the sequence at all
 *   ([FirmwareUsbManager.supportsUf2Maintenance]). Hidden rather than refused: a platform with no UF2 maintenance flow
 *   is shaped like the wrong transport, not like data the user could go and fix.
 * @param bootloader What the running device reports, or `null` when it reports nothing. Only a bootloader known to be
 *   at or past the latest release withdraws the upgrade.
 */
internal fun usbMaintenanceGate(
    manifest: MaintenanceUf2Manifest,
    hardware: DeviceHardware,
    updateMethod: FirmwareUpdateMethod,
    hasRelease: Boolean,
    platformSupportsMaintenance: Boolean,
    bootloader: BootloaderStatus? = null,
): UsbMaintenanceGate {
    val uf2Architecture = hardware.isNrf52Arc || hardware.isRp2040Arc
    if (!platformSupportsMaintenance || updateMethod !is FirmwareUpdateMethod.Usb || !uf2Architecture || !hasRelease) {
        return UsbMaintenanceGate(show = false)
    }

    // nRF52 keeps the SoftDevice-flavoured refusal: an unresolved variant is by far the likelier cause there, and its
    // copy already points at the web flasher. RP2040 has no SoftDevice, so an unresolved image there can only mean the
    // manifest lacks usable data. Both architectures are UF2-capable — reaching this at all means data, not capability.
    val eraseRefusal =
        when {
            eraseUf2For(manifest, hardware) != null -> null
            hardware.isNrf52Arc -> UsbMaintenanceRefusal.UnknownSoftDevice
            else -> UsbMaintenanceRefusal.MaintenanceDataUnavailable
        }

    // nRF-only: RP2040 boards run no Adafruit bootloader, so OTAFIX does not apply. This is a visibility hint only
    // — which image gets written is decided later from the Board-ID the drive reports.
    val showBootloaderUpgrade =
        hardware.isNrf52Arc && otafixSupportsTarget(manifest, hardware.effectiveTarget) && bootloader?.isCurrent != true
    return UsbMaintenanceGate(
        show = true,
        eraseRefusal = eraseRefusal,
        showBootloaderUpgrade = showBootloaderUpgrade,
        latestBootloader =
        manifest.otafixReleaseTag.takeIf { showBootloaderUpgrade && bootloader == null && it.isNotBlank() },
    )
}

/** A BLE bootloader upgrade: the package it installs and the release it puts back, which the upgrade erases. */
data class BleBootloaderOffer(val asset: BootloaderDfuZip, val reinstall: FirmwareRelease)

/**
 * The BLE bootloader upgrade offered, or `null`: only an nRF52 node on BLE with a release to put back, whose
 * `DeviceMetadata.bootloader_version` is older than the latest or not reported. Firmware that predates the field
 * reports none; the bootloader's own version is then read in DFU mode, and nothing is written if it is current.
 */
internal fun bleBootloaderUpgradeFor(
    manifest: MaintenanceUf2Manifest,
    hardware: DeviceHardware,
    updateMethod: FirmwareUpdateMethod,
    reinstall: FirmwareRelease?,
    bootloader: BootloaderStatus?,
): BleBootloaderOffer? {
    val mayBeOutdated = bootloader == null || (bootloader.latest != null && !bootloader.isCurrent)
    if (updateMethod !is FirmwareUpdateMethod.Ble || !hardware.isNrf52Arc || reinstall == null || !mayBeOutdated) {
        return null
    }
    return bootloaderDfuZipFor(manifest, hardware.effectiveTarget, hardware.softDeviceVariant)?.let {
        BleBootloaderOffer(it, reinstall)
    }
}

/** [error] with the bootloader advice when this radio qualifies and the run never reached update mode. */
internal fun FirmwareUpdateState.Ready.withBootloaderAdvice(
    error: FirmwareUpdateState.Error,
): FirmwareUpdateState.Error = error.copy(bootloaderAdvice = error.notInUpdateMode && bleBootloaderAdvice)

/**
 * Whether a Bluetooth update that never reaches update mode should point at the bootloader: an nRF52 on BLE with a
 * Meshtastic bootloader build for its board, whose bootloader may predate 2.6.0. The advice is to update it over USB,
 * since a Bluetooth bootloader upgrade needs the same update mode.
 */
internal fun bleBootloaderAdviceFor(
    manifest: MaintenanceUf2Manifest,
    hardware: DeviceHardware,
    updateMethod: FirmwareUpdateMethod,
    bootloader: BootloaderStatus?,
): Boolean = updateMethod is FirmwareUpdateMethod.Ble &&
    hardware.isNrf52Arc &&
    otafixSupportsTarget(manifest, hardware.effectiveTarget) &&
    bootloader.mayPredateFirstNumbered()

/**
 * The release a BLE bootloader upgrade puts back: the one the node runs when it is listed, else the newest stable that
 * is not older, else the alpha when it is not older. A nightly only when it is the running build. `null` when none
 * fits, so the node is never moved to older firmware.
 */
internal fun bleBootloaderReinstall(
    running: String?,
    stable: FirmwareRelease?,
    alpha: FirmwareRelease?,
    nightly: FirmwareRelease?,
): FirmwareRelease? {
    val runningVersion = running?.let(::DeviceVersion)?.takeIf { it.isValid }
    return listOfNotNull(stable, alpha, nightly).firstOrNull { running != null && it.reportedVersion() == running }
        ?: if (runningVersion == null) {
            stable
        } else {
            listOfNotNull(stable, alpha).firstOrNull { it.asDeviceVersion() >= runningVersion }
        }
}

/**
 * What a mounted UF2 bootloader volume says about itself, read from its `INFO_UF2.TXT`.
 *
 * @property boardId The `Board-ID:` line — unique per board, and stable across bootloader vintages.
 * @property softDevice The installed SoftDevice, when the bootloader reports one. `null` on RP2040 (no SoftDevice
 *   exists) and on bootloaders predating the `uf2_init` that appends the line.
 * @property factoryEraseFamily The UF2 family ID the bootloader will consume as a factory-erase command (its
 *   `Factory-Erase:` line), when it advertises one. `null` on every bootloader shipped before OTAFIX PR #41 — those
 *   silently ignore the file, so `null` means "use the SoftDevice-specific sketch", never "refuse".
 * @property bootloaderVersion The installed bootloader's version, from the `UF2 Bootloader` line. The running firmware
 *   cannot report it, so this drive is the only place the app learns it.
 * @property lastFault The fault the bootloader recorded since its last drive session, from its `Last-Fault:` line.
 */
internal data class MaintenanceVolume(
    val boardId: String,
    val softDevice: SoftDeviceVariant?,
    val factoryEraseFamily: Long? = null,
    val bootloaderVersion: String? = null,
    val lastFault: BootloaderFault? = null,
)

/** Outcome of vetting a user-picked volume before anything is written to it. */
internal sealed interface VolumeInspection {
    data class Accepted(val volume: MaintenanceVolume) : VolumeInspection

    data class Rejected(val reason: UsbMaintenanceRefusal) : VolumeInspection
}

/**
 * Vets [treeUri] as a UF2 bootloader volume before it is written to.
 *
 * Two independent checks, cheapest first: the volume must be removable, and it must expose a readable `INFO_UF2.TXT`
 * with a `Board-ID:` line. The second is the load-bearing one — it is positive proof of an Adafruit-family bootloader
 * drive, where a removability heuristic only makes "somewhere on internal storage" less likely. This is what stops the
 * common mis-tap (saving into Downloads) from being indistinguishable from a successful flash.
 */
@Suppress("ReturnCount") // two independent vetting gates, each of which must reject immediately
internal suspend fun inspectMaintenanceVolume(treeUri: CommonUri, fileHandler: FirmwareFileHandler): VolumeInspection {
    if (!fileHandler.isRemovableDestination(treeUri)) {
        return VolumeInspection.Rejected(UsbMaintenanceRefusal.DestinationNotRemovable)
    }
    val info =
        fileHandler.readSiblingText(treeUri, INFO_UF2_FILE_NAME)
            ?: return VolumeInspection.Rejected(UsbMaintenanceRefusal.NotABootloaderVolume)
    val boardId = parseUf2BoardId(info) ?: return VolumeInspection.Rejected(UsbMaintenanceRefusal.NotABootloaderVolume)

    return VolumeInspection.Accepted(
        MaintenanceVolume(
            boardId = boardId,
            softDevice = parseUf2SoftDevice(info),
            factoryEraseFamily = parseUf2FactoryEraseFamily(info),
            bootloaderVersion = parseUf2BootloaderVersion(info),
            lastFault = parseUf2LastFault(info),
        ),
    )
}

/** What the drive says before a bootloader upgrade is written, or why the upgrade cannot run on it. */
internal sealed interface BootloaderReview {
    data class Ready(val versions: BootloaderVersions) : BootloaderReview

    data class Refused(val reason: UsbMaintenanceRefusal) : BootloaderReview
}

/**
 * Compares the bootloader [volume] reports against [manifest]'s release, once the drive has been read and before
 * anything is downloaded or written.
 *
 * Refuses an unrecognized Board-ID here, with the same outcome [chooseMaintenanceImage] would reach at write time, so
 * the user is never shown an upgrade that cannot run.
 */
internal fun reviewBootloader(manifest: MaintenanceUf2Manifest, volume: MaintenanceVolume): BootloaderReview =
    if (otafixUf2ForBoardId(manifest, volume.boardId) == null) {
        BootloaderReview.Refused(UsbMaintenanceRefusal.UnknownBoardId)
    } else {
        BootloaderReview.Ready(BootloaderVersions(volume.bootloaderVersion, manifest.otafixReleaseTag))
    }

/** Which image to write, or why not. */
internal sealed interface MaintenanceImageChoice {
    data class Resolved(val asset: MaintenanceUf2) : MaintenanceImageChoice

    data class Refused(val reason: UsbMaintenanceRefusal) : MaintenanceImageChoice
}

/**
 * Chooses the image for [request], preferring what the mounted [volume] reports over what the bundled map predicted.
 *
 * Total over both requests and every refusal, with no default image on any path. Called only after
 * [inspectMaintenanceVolume] accepts, and always before anything is written — so a refusal here costs the user a
 * message, never a half-flashed device.
 *
 * On nRF52 the bootloader-driven erase image wins whenever the volume advertises the family the manifest expects
 * ([bootloaderEraseUf2For]): one board-agnostic file, no SoftDevice to reconcile, and the application survives. Any
 * other volume takes the SoftDevice-specific sketch path exactly as before, refusals included.
 */
internal fun chooseMaintenanceImage(
    manifest: MaintenanceUf2Manifest,
    request: UsbMaintenanceRequest,
    hardware: DeviceHardware,
    volume: MaintenanceVolume,
): MaintenanceImageChoice = when (request) {
    UsbMaintenanceRequest.FactoryErase ->
        if (hardware.isNrf52Arc) {
            bootloaderEraseUf2For(manifest, volume.factoryEraseFamily)?.let { MaintenanceImageChoice.Resolved(it) }
                ?: when (
                    val resolution = resolveNrfEraseImage(manifest, hardware.softDeviceVariant, volume.softDevice)
                ) {
                    is EraseImageResolution.Resolved -> MaintenanceImageChoice.Resolved(resolution.asset)

                    is EraseImageResolution.Conflict ->
                        MaintenanceImageChoice.Refused(UsbMaintenanceRefusal.SoftDeviceConflict)

                    EraseImageResolution.Unresolved ->
                        MaintenanceImageChoice.Refused(UsbMaintenanceRefusal.UnknownSoftDevice)
                }
        } else {
            // RP2040: pico_erase is board-agnostic and there is no SoftDevice to reconcile, so an unresolved image
            // means the manifest lacks usable data rather than the architecture lacking a UF2 erase path.
            eraseUf2For(manifest, hardware)?.let { MaintenanceImageChoice.Resolved(it) }
                ?: MaintenanceImageChoice.Refused(UsbMaintenanceRefusal.MaintenanceDataUnavailable)
        }

    UsbMaintenanceRequest.BootloaderUpgrade ->
        otafixUf2ForBoardId(manifest, volume.boardId, hardware.effectiveTarget)?.let {
            MaintenanceImageChoice.Resolved(it)
        } ?: MaintenanceImageChoice.Refused(UsbMaintenanceRefusal.UnknownBoardId)
}
