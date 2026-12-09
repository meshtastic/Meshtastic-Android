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

import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_update_bootloader_already_current
import org.meshtastic.core.resources.firmware_update_bootloader_installing
import org.meshtastic.core.resources.firmware_update_bootloader_mismatch
import org.meshtastic.core.resources.firmware_update_bootloader_model_unknown
import org.meshtastic.core.resources.firmware_update_bootloader_not_back
import org.meshtastic.core.resources.firmware_update_bootloader_not_upgraded
import org.meshtastic.core.resources.firmware_update_bootloader_uploading
import org.meshtastic.core.resources.firmware_update_bootloader_version_unread
import org.meshtastic.core.resources.firmware_update_connecting_attempt
import org.meshtastic.core.resources.firmware_update_enabling_dfu
import org.meshtastic.core.resources.firmware_update_erasing
import org.meshtastic.core.resources.firmware_update_hash_rejected
import org.meshtastic.core.resources.firmware_update_interrupted
import org.meshtastic.core.resources.firmware_update_may_have_no_firmware
import org.meshtastic.core.resources.firmware_update_ota_failed
import org.meshtastic.core.resources.firmware_update_ota_unsupported_reason
import org.meshtastic.core.resources.firmware_update_preparing_flash
import org.meshtastic.core.resources.firmware_update_retrying_upload
import org.meshtastic.core.resources.firmware_update_searching_device
import org.meshtastic.core.resources.firmware_update_slow_bootloader_hint
import org.meshtastic.core.resources.firmware_update_start_timed_out
import org.meshtastic.core.resources.firmware_update_starting_dfu
import org.meshtastic.core.resources.firmware_update_starting_ota
import org.meshtastic.core.resources.firmware_update_uploading
import org.meshtastic.core.resources.firmware_update_uploading_after_bootloader
import org.meshtastic.core.resources.firmware_update_validating
import org.meshtastic.core.resources.firmware_update_waiting_reboot
import org.meshtastic.sdk.firmwareupdate.FirmwareImageException
import org.meshtastic.sdk.firmwareupdate.UpdateEvent
import org.meshtastic.sdk.firmwareupdate.UpdateFailure
import org.meshtastic.sdk.firmwareupdate.UploadImage

/**
 * Turns one update run's [UpdateEvent]s into the screen's [FirmwareUpdateState]s. It holds the run's upload text, slow
 * hint and throughput, so use one per run.
 */
internal class UpdateStateMapper(private val updateState: (FirmwareUpdateState) -> Unit) {
    private var uploadMessage: UiText = UiText.Resource(Res.string.firmware_update_uploading)
    private var slowHint: UiText? = null
    private var throughput = ThroughputTracker()

    // A phase never moves this back: a reconnect or retry after the first byte is still sending, not preparing.
    // Only Streaming returns to Sending, when a bootloader upgrade sends the application after the bootloader restarts.
    private var stage = FirmwareUpdateStage.Preparing
    private var image: UploadImage? = null

    fun onEvent(event: UpdateEvent) = updateState(toState(event))

    private fun toState(event: UpdateEvent): FirmwareUpdateState = when (event) {
        is UpdateEvent.Phase -> {
            // A validated bootloader image is not the radio starting its new firmware; installing it is the
            // restart.
            val restarts =
                event == UpdateEvent.BootloaderInstalling ||
                    (event == UpdateEvent.Validating && image != UploadImage.Bootloader)
            if (restarts) stage = FirmwareUpdateStage.Restarting
            FirmwareUpdateState.Processing(ProgressState(event.text()), stage)
        }

        is UpdateEvent.Streaming -> {
            stage = FirmwareUpdateStage.Sending
            image = event.image
            uploadMessage = event.image.message()
            slowHint =
                if (event.lowSpeed) UiText.Resource(Res.string.firmware_update_slow_bootloader_hint) else null
            throughput = ThroughputTracker()
            FirmwareUpdateState.Updating(ProgressState(uploadMessage, 0f, hint = slowHint))
        }

        is UpdateEvent.Progress -> {
            throughput.record((event.fraction * event.totalBytes).toLong())
            val details = formatTransferProgress(event.fraction, event.totalBytes, throughput.bytesPerSecond())
            FirmwareUpdateState.Updating(ProgressState(uploadMessage, event.fraction, details, hint = slowHint))
        }

        is UpdateEvent.Completed -> FirmwareUpdateState.Success(wasLowSpeedTransfer = event.lowSpeed)

        is UpdateEvent.Failed -> event.toErrorState()
    }
}

private fun UpdateEvent.Phase.text(): UiText = when (this) {
    UpdateEvent.EnablingDfu -> UiText.Resource(Res.string.firmware_update_enabling_dfu)
    UpdateEvent.WaitingForReboot -> UiText.Resource(Res.string.firmware_update_waiting_reboot)
    UpdateEvent.SearchingDevice -> UiText.Resource(Res.string.firmware_update_searching_device)
    is UpdateEvent.Connecting -> UiText.Resource(Res.string.firmware_update_connecting_attempt, attempt, attempts)
    UpdateEvent.StartingOta -> UiText.Resource(Res.string.firmware_update_starting_ota)
    UpdateEvent.StartingDfu -> UiText.Resource(Res.string.firmware_update_starting_dfu)
    UpdateEvent.Erasing -> UiText.Resource(Res.string.firmware_update_erasing)
    UpdateEvent.PreparingFlash -> UiText.Resource(Res.string.firmware_update_preparing_flash)
    UpdateEvent.Validating -> UiText.Resource(Res.string.firmware_update_validating)
    UpdateEvent.BootloaderInstalling -> UiText.Resource(Res.string.firmware_update_bootloader_installing)
    is UpdateEvent.RetryScheduled -> UiText.Resource(Res.string.firmware_update_retrying_upload, attempt, attempts)
}

private fun UploadImage.message(): UiText = when (this) {
    UploadImage.Application -> UiText.Resource(Res.string.firmware_update_uploading)
    UploadImage.Bootloader -> UiText.Resource(Res.string.firmware_update_bootloader_uploading)
    UploadImage.ApplicationAfterBootloader -> UiText.Resource(Res.string.firmware_update_uploading_after_bootloader)
}

internal fun UpdateEvent.Failed.toErrorState(): FirmwareUpdateState.Error {
    // A library's own text means nothing to most people: it goes to Details under a plain message.
    val details =
        (failure as? UpdateFailure.Other)?.let {
            UiText.Resource(Res.string.firmware_update_ota_failed, it.message)
        }
    val text = guidedText()
    // The swap timeout's own text already says where the device waits.
    val mayHaveNoFirmware = writeStarted && !firmwareReinstalled && failure != UpdateFailure.BootloaderNotBack
    return FirmwareUpdateState.Error(
        if (mayHaveNoFirmware) UiText.Resource(Res.string.firmware_update_may_have_no_firmware, text) else text,
        nothingWritten = nothingWritten,
        firmwareReinstalled = firmwareReinstalled,
        rawFailure = failure is UpdateFailure.Other,
        details = details,
        notInUpdateMode = notInUpdateMode,
    )
}

private fun UpdateEvent.Failed.guidedText(): UiText = when (val f = failure) {
    UpdateFailure.StartTimedOut -> UiText.Resource(Res.string.firmware_update_start_timed_out)

    is UpdateFailure.BootloaderMismatch ->
        f.reportedModel?.let {
            UiText.Resource(Res.string.firmware_update_bootloader_mismatch, it, f.expectedModel)
        } ?: UiText.Resource(Res.string.firmware_update_bootloader_model_unknown, f.expectedModel)

    UpdateFailure.BootloaderNotBack -> UiText.Resource(Res.string.firmware_update_bootloader_not_back)

    is UpdateFailure.BootloaderNotUpgraded ->
        UiText.Resource(Res.string.firmware_update_bootloader_not_upgraded, f.installed, f.expected)

    UpdateFailure.BootloaderUnverified -> UiText.Resource(Res.string.firmware_update_bootloader_version_unread)

    is UpdateFailure.BootloaderAlreadyCurrent ->
        UiText.Resource(Res.string.firmware_update_bootloader_already_current, f.installed)

    UpdateFailure.HashRejected -> UiText.Resource(Res.string.firmware_update_hash_rejected)

    is UpdateFailure.DeviceRefused -> UiText.Resource(Res.string.firmware_update_ota_unsupported_reason, f.reason)

    is UpdateFailure.Other -> UiText.Resource(Res.string.firmware_update_interrupted)
}

/** The error state a failure before the update started shows; a package the update cannot use wrote nothing. */
internal fun Exception.toErrorState(): FirmwareUpdateState.Error =
    UpdateEvent.Failed(UpdateFailure.Other(message.orEmpty()), nothingWritten = this is FirmwareImageException)
        .toErrorState()
