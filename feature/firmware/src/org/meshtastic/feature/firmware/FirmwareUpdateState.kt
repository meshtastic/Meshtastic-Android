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

import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.DeviceVersion
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.repository.FirmwareUpdateProgress
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_update_stage_checking_file
import org.meshtastic.core.resources.firmware_update_stage_done
import org.meshtastic.core.resources.firmware_update_stage_failed
import org.meshtastic.core.resources.firmware_update_stage_preparing
import org.meshtastic.core.resources.firmware_update_stage_preparing_message
import org.meshtastic.core.resources.firmware_update_stage_restarting
import org.meshtastic.core.resources.firmware_update_stage_restarting_message
import org.meshtastic.core.resources.firmware_update_stage_sending
import org.meshtastic.core.resources.firmware_update_stage_sending_message
import org.meshtastic.core.resources.firmware_update_stage_stopping
import kotlin.math.roundToInt

/**
 * Represents the progress of a long-running firmware update task.
 *
 * @property message A high-level status message (e.g., "Downloading...").
 * @property progress A value between 0.0 and 1.0 representing completion percentage.
 * @property details Optional high-frequency detail text (e.g., "45% (12.60 kB/s, ETA: 5s)").
 * @property hint Optional persistent advisory shown alongside the progress (e.g. a slow-bootloader tip).
 */
data class ProgressState(
    val message: UiText = UiText.DynamicString(""),
    val progress: Float = 0f,
    val details: UiText? = null,
    val hint: UiText? = null,
)

/**
 * The plain step of an update a person sees, whatever the transport. Transport phases stay in the Details section.
 * [Stopping] and [CheckingFile] are the two waits that are not part of a running update.
 */
enum class FirmwareUpdateStage {
    Preparing,
    Sending,
    Restarting,
    Done,
    Failed,
    Stopping,
    CheckingFile,
}

/** State machine for the firmware update flow, observed by [FirmwareUpdateScreen]. */
sealed interface FirmwareUpdateState {
    /** No update activity — initial state before [FirmwareUpdateViewModel.checkForUpdates] runs. */
    data object Idle : FirmwareUpdateState

    /** Resolving device hardware and fetching available firmware releases. */
    data object Checking : FirmwareUpdateState

    /** Device and release info resolved; the user may initiate an update. */
    data class Ready(
        val release: FirmwareRelease?,
        val deviceHardware: DeviceHardware,
        /** Bare device address with the `InterfaceId` transport prefix stripped (e.g. MAC or IP). */
        val address: String,
        val showBootloaderWarning: Boolean,
        val updateMethod: FirmwareUpdateMethod,
        val currentFirmwareVersion: String? = null,
        /**
         * True when reached while disconnected to re-flash a device stranded in bootloader mode after an interrupted
         * update (see [FirmwareUpdateViewModel.checkForUpdates]). Drives recovery-specific copy and routing.
         */
        val isRecovery: Boolean = false,
        /**
         * Which USB maintenance affordances to show, precomputed by the ViewModel so the screen stays dumb and the
         * decision stays unit-testable — the same shape as [showBootloaderWarning].
         */
        val maintenance: UsbMaintenanceGate = UsbMaintenanceGate(),
        /** The bootloader the connected device reports, on any transport; `null` when it reports none. */
        val bootloader: BootloaderStatus? = null,
        /** The BLE bootloader upgrade offered; `null` when none is. */
        val bleBootloaderUpgrade: BleBootloaderOffer? = null,
        /** An nRF52 over BLE whose pairing mode is No PIN: its DFU service refuses the bond, so nothing is offered. */
        val blePairingNeedsPin: Boolean = false,
        /**
         * A Bluetooth update that never reaches update mode gets [Error.bootloaderAdvice]; see
         * [bleBootloaderAdviceFor].
         */
        val bleBootloaderAdvice: Boolean = false,
    ) : FirmwareUpdateState

    /** Firmware file is being downloaded from the release server. */
    data class Downloading(val progressState: ProgressState) : FirmwareUpdateState

    /**
     * Intermediate processing (e.g. extracting, preparing DFU).
     *
     * @property stage Which plain step this wait belongs to; [ProgressState.message] is its transport detail.
     * @property beforeConfirmation True while a picked local file is checked before the user has confirmed any update,
     *   so nothing outside the screen reports it as a running update.
     */
    data class Processing(
        val progressState: ProgressState,
        val stage: FirmwareUpdateStage,
        val beforeConfirmation: Boolean = false,
    ) : FirmwareUpdateState

    /** Firmware is actively being written to the device. */
    data class Updating(val progressState: ProgressState) : FirmwareUpdateState

    /** Waiting for the device to reboot and reconnect after a successful flash. */
    data object Verifying : FirmwareUpdateState

    /**
     * The device did not reconnect within the expected timeout after flashing, or the flash's selection restore was
     * refused and verification was skipped.
     *
     * @property restoreRefused True when the updated radio is not the selected one, whether the post-flash restore was
     *   refused by an explicit disconnect or a revoked grant, or the live selection moved to another radio or to none
     *   while verification waited — so the updated radio must be selected to reconnect. Says nothing about the firmware
     *   itself: the flash was written. A reconnect that genuinely timed out keeps this false.
     * @property factoryResetNotApplied True when the user opted into a post-update factory reset that was never
     *   dispatched because verification did not complete, so a later retry reports it as not applied instead of
     *   silently dropping it.
     */
    data class VerificationFailed(val restoreRefused: Boolean = false, val factoryResetNotApplied: Boolean = false) :
        FirmwareUpdateState

    /**
     * An error occurred at any stage of the update pipeline.
     *
     * @property nothingWritten True when the device was never written to and boots its application as before, so no
     *   recovery is owed.
     * @property firmwareReinstalled True when the firmware was written back and only a bootloader check failed, so the
     *   device is verified like a completed update before this error is shown.
     * @property rawFailure True when the update failed with only the library's own text, so [error] is the plain
     *   message and that text is in [details].
     * @property details Technical text shown only when the person opens Details.
     * @property notInUpdateMode True when the radio was asked to restart into update mode and never showed up in it.
     * @property bootloaderAdvice True when the screen says the bootloader likely needs updating over USB. Set only by a
     *   Bluetooth update whose [notInUpdateMode] radio has a bootloader that may predate 2.6.0.
     * @property factoryResetNotApplied True when the user opted into a post-update factory reset that was not applied
     *   for this failed update, so the failure screen reports it beside the failure.
     */
    data class Error(
        val error: UiText,
        val nothingWritten: Boolean = false,
        val firmwareReinstalled: Boolean = false,
        val rawFailure: Boolean = false,
        val details: UiText? = null,
        val notInUpdateMode: Boolean = false,
        val bootloaderAdvice: Boolean = false,
        val factoryResetNotApplied: Boolean = false,
    ) : FirmwareUpdateState

    /**
     * The firmware update completed and the device reconnected successfully.
     *
     * @property wasLowSpeedTransfer True if the upload ran at the MTU-capped low speed (stock bootloader), so the
     *   Success screen can offer a one-time OTAFIX upgrade tip for faster future updates.
     * @property verified False when a transfer handler reports the flash done, which is followed by [Verifying]; true
     *   once the device has reconnected and the update is final.
     * @property deviceWasWiped True when the opted-in post-update factory reset was sent and the local node database
     *   cleared.
     * @property factoryResetNotApplied True when the user opted into a post-update factory reset and it was refused or
     *   rejected without being applied.
     * @property factoryResetUnconfirmed True when the user opted into a post-update factory reset but its outcome could
     *   not be confirmed, so the success screen reports neither a wipe nor a refusal.
     */
    data class Success(
        val wasLowSpeedTransfer: Boolean = false,
        val deviceWasWiped: Boolean = false,
        val verified: Boolean = false,
        val factoryResetNotApplied: Boolean = false,
        val factoryResetUnconfirmed: Boolean = false,
    ) : FirmwareUpdateState

    /**
     * Waiting for the user to point the app at the device's UF2 drive (USB flow).
     *
     * @property uf2Artifact The image to write, when it is already downloaded and verified. `null` on a maintenance
     *   pass: erase and bootloader images are chosen from what the mounted volume reports about itself, so the image
     *   cannot be known until the volume has been picked.
     * @property fileName Display name of [uf2Artifact], or `null` for the same reason.
     * @property step Which leg of a multi-pass sequence this is, which sets the screen's title and steps.
     * @property retryMessage Set when a previous attempt at *this* pass failed. Once a destructive image has been
     *   written the flow never abandons the user on an error screen — it re-publishes the same pass with an
     *   explanation.
     */
    data class AwaitingFileSave(
        val uf2Artifact: FirmwareArtifact?,
        val fileName: String?,
        val step: UsbFileSaveStep = UsbFileSaveStep.Firmware,
        val retryMessage: UiText? = null,
    ) : FirmwareUpdateState

    /**
     * The device's update drive has been read for a bootloader upgrade and nothing has been written yet. The user
     * either upgrades or skips straight to reinstalling the firmware, which is also what restarts the device.
     */
    data class ReviewingBootloader(val versions: BootloaderVersions) : FirmwareUpdateState
}

internal fun FirmwareUpdateStage.title(): UiText = UiText.Resource(
    when (this) {
        FirmwareUpdateStage.Preparing -> Res.string.firmware_update_stage_preparing
        FirmwareUpdateStage.Sending -> Res.string.firmware_update_stage_sending
        FirmwareUpdateStage.Restarting -> Res.string.firmware_update_stage_restarting
        FirmwareUpdateStage.Done -> Res.string.firmware_update_stage_done
        FirmwareUpdateStage.Failed -> Res.string.firmware_update_stage_failed
        FirmwareUpdateStage.Stopping -> Res.string.firmware_update_stage_stopping
        FirmwareUpdateStage.CheckingFile -> Res.string.firmware_update_stage_checking_file
    },
)

/** What the person should know or do during this step, or null when the title says it all. */
internal fun FirmwareUpdateStage.message(): UiText? = when (this) {
    FirmwareUpdateStage.Preparing -> UiText.Resource(Res.string.firmware_update_stage_preparing_message)
    FirmwareUpdateStage.Sending -> UiText.Resource(Res.string.firmware_update_stage_sending_message)
    FirmwareUpdateStage.Restarting -> UiText.Resource(Res.string.firmware_update_stage_restarting_message)
    FirmwareUpdateStage.Done -> null
    FirmwareUpdateStage.Failed -> null
    FirmwareUpdateStage.Stopping -> null
    FirmwareUpdateStage.CheckingFile -> null
}

/**
 * The part of this state the foreground-service notification shows, or null when nothing is transferring. Determinate
 * exactly where the screen draws a determinate bar: downloading and writing, not the processing and verifying waits.
 */
internal fun FirmwareUpdateState.toUpdateProgress(): FirmwareUpdateProgress? = when (this) {
    is FirmwareUpdateState.Downloading ->
        FirmwareUpdateProgress(FirmwareUpdateStage.Preparing.title(), progressState.percent())

    is FirmwareUpdateState.Updating ->
        FirmwareUpdateProgress(FirmwareUpdateStage.Sending.title(), progressState.percent())

    is FirmwareUpdateState.Processing ->
        if (beforeConfirmation) null else FirmwareUpdateProgress(stage.title(), null)

    FirmwareUpdateState.Verifying -> FirmwareUpdateProgress(FirmwareUpdateStage.Restarting.title(), percent = null)

    // A handler's unverified Success is the moment before Verifying; reporting nothing would blink the
    // notification.
    is FirmwareUpdateState.Success ->
        if (verified) null else FirmwareUpdateProgress(FirmwareUpdateStage.Restarting.title(), percent = null)

    FirmwareUpdateState.Idle,
    FirmwareUpdateState.Checking,
    is FirmwareUpdateState.Ready,
    is FirmwareUpdateState.VerificationFailed,
    is FirmwareUpdateState.Error,
    is FirmwareUpdateState.AwaitingFileSave,
    is FirmwareUpdateState.ReviewingBootloader,
    -> null
}

private const val PERCENT = 100

private fun ProgressState.percent(): Int = (progress * PERCENT).roundToInt().coerceIn(0, PERCENT)

private val FORMAT_ARG_REGEX = Regex(":?\\s*%1\\\$d%?")

/** Strip positional format arguments (e.g. `%1$d`) from a localized template to get a clean base message. */
internal fun String.stripFormatArgs(): String = replace(FORMAT_ARG_REGEX, "").trim()

/** What the radio card says about the selected release. */
internal sealed interface RadioUpdateStatus {
    data object UpToDate : RadioUpdateStatus

    /** [version] is a newer release or another build of the same one, or the radio's firmware is unknown. */
    data class Available(val version: String) : RadioUpdateStatus

    /** The selected release is [version], older than the radio's firmware; installing it is a downgrade. */
    data class Older(val version: String) : RadioUpdateStatus

    data object LocalFile : RadioUpdateStatus
}

/** Null while no release has loaded. */
internal fun radioUpdateStatus(
    currentVersion: String?,
    release: FirmwareRelease?,
    selectedReleaseType: FirmwareReleaseType,
): RadioUpdateStatus? = when {
    selectedReleaseType == FirmwareReleaseType.LOCAL -> RadioUpdateStatus.LocalFile
    release == null -> null
    else -> releaseStatus(currentVersion?.trim()?.removePrefix("v").orEmpty(), release)
}

private val SEMVER_PREFIX = Regex("""^\d+\.\d+\.\d+""")

private const val BUILD_SEPARATORS = 3

private fun releaseStatus(current: String, release: FirmwareRelease): RadioUpdateStatus {
    // Release ids are "v" + version + "." + build hash; nightlies share a version and differ only in the hash.
    val offered = release.id.trim().removePrefix("v")
    val offeredVersion = DeviceVersion(offered)
    if (!offeredVersion.isValid) return RadioUpdateStatus.Available(release.title)
    val order = DeviceVersion(current).compareTo(offeredVersion)
    val bothBuilt = current.count { it == '.' } >= BUILD_SEPARATORS && offered.count { it == '.' } >= BUILD_SEPARATORS
    val offeredRelease = SEMVER_PREFIX.find(offered)?.value ?: offered
    return when {
        order > 0 -> RadioUpdateStatus.Older(offeredRelease)
        order == 0 && (!bothBuilt || current.equals(offered, ignoreCase = true)) -> RadioUpdateStatus.UpToDate
        order == 0 -> RadioUpdateStatus.Available(offered)
        else -> RadioUpdateStatus.Available(offeredRelease)
    }
}
