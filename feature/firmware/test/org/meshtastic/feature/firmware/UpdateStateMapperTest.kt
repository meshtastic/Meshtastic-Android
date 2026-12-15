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
import org.meshtastic.core.resources.firmware_update_bootloader_uploading
import org.meshtastic.core.resources.firmware_update_interrupted
import org.meshtastic.core.resources.firmware_update_may_have_no_firmware
import org.meshtastic.core.resources.firmware_update_ota_failed
import org.meshtastic.core.resources.firmware_update_ota_unsupported_reason
import org.meshtastic.core.resources.firmware_update_slow_bootloader_hint
import org.meshtastic.core.resources.firmware_update_start_timed_out
import org.meshtastic.sdk.firmwareupdate.UpdateEvent
import org.meshtastic.sdk.firmwareupdate.UpdateFailure
import org.meshtastic.sdk.firmwareupdate.UploadImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateStateMapperTest {

    @Test
    fun `progress keeps the text and slow hint of the image being streamed`() {
        val states = mutableListOf<FirmwareUpdateState>()
        val mapper = UpdateStateMapper(states::add)

        mapper.onEvent(UpdateEvent.Streaming(UploadImage.Bootloader, lowSpeed = true))
        mapper.onEvent(UpdateEvent.Progress(0.5f, 1000))

        val progress = assertIs<FirmwareUpdateState.Updating>(states.last()).progressState
        assertEquals(UiText.Resource(Res.string.firmware_update_bootloader_uploading), progress.message)
        assertEquals(UiText.Resource(Res.string.firmware_update_slow_bootloader_hint), progress.hint)
        assertEquals(0.5f, progress.progress)
    }

    @Test
    fun `a completed run reports whether it ran at the small packet size`() {
        val states = mutableListOf<FirmwareUpdateState>()
        val mapper = UpdateStateMapper(states::add)

        mapper.onEvent(UpdateEvent.Completed(lowSpeed = true))
        mapper.onEvent(UpdateEvent.Completed(lowSpeed = false))

        assertEquals(listOf(true, false), states.map { assertIs<FirmwareUpdateState.Success>(it).wasLowSpeedTransfer })
    }

    private fun stagesOf(vararg events: UpdateEvent): List<FirmwareUpdateStage> {
        val states = mutableListOf<FirmwareUpdateState>()
        val mapper = UpdateStateMapper(states::add)
        events.forEach(mapper::onEvent)
        return states.filterIsInstance<FirmwareUpdateState.Processing>().map { it.stage }
    }

    @Test
    fun `a phase after the first byte stays in sending until the radio validates`() {
        val stages =
            stagesOf(
                UpdateEvent.EnablingDfu,
                UpdateEvent.Streaming(UploadImage.Application, lowSpeed = false),
                UpdateEvent.PreparingFlash,
                UpdateEvent.Progress(0.5f, 1000),
                UpdateEvent.RetryScheduled(1, 3),
                UpdateEvent.Validating,
            )

        assertEquals(
            listOf(
                FirmwareUpdateStage.Preparing,
                FirmwareUpdateStage.Sending,
                FirmwareUpdateStage.Sending,
                FirmwareUpdateStage.Restarting,
            ),
            stages,
        )
    }

    @Test
    fun `a retry before any byte is sent is still preparing`() {
        val stages = stagesOf(UpdateEvent.EnablingDfu, UpdateEvent.RetryScheduled(1, 3), UpdateEvent.Connecting(2, 3))

        assertEquals(List(3) { FirmwareUpdateStage.Preparing }, stages)
    }

    @Test
    fun `a bootloader upgrade is still sending until the bootloader installs`() {
        // The order SecureDfuHandler's bootloader upgrade emits.
        val stages =
            stagesOf(
                UpdateEvent.Streaming(UploadImage.Bootloader, lowSpeed = true),
                UpdateEvent.Validating,
                UpdateEvent.BootloaderInstalling,
                UpdateEvent.Connecting(1, 3),
                UpdateEvent.StartingDfu,
                UpdateEvent.Streaming(UploadImage.ApplicationAfterBootloader, lowSpeed = true),
                UpdateEvent.Validating,
            )

        assertEquals(
            listOf(
                FirmwareUpdateStage.Sending,
                FirmwareUpdateStage.Restarting,
                FirmwareUpdateStage.Restarting,
                FirmwareUpdateStage.Restarting,
                FirmwareUpdateStage.Restarting,
            ),
            stages,
        )
    }

    @Test
    fun `an unclassified failure shows the plain message with the library text under details`() {
        val error = UpdateEvent.Failed(UpdateFailure.Other("link lost"), nothingWritten = true).toErrorState()

        assertEquals(UiText.Resource(Res.string.firmware_update_interrupted), error.error)
        assertEquals(UiText.Resource(Res.string.firmware_update_ota_failed, "link lost"), error.details)
        assertTrue(error.rawFailure)
        assertTrue(error.nothingWritten)
    }

    @Test
    fun `failures that already explain themselves keep their own text and have no details`() {
        val timedOut = UpdateEvent.Failed(UpdateFailure.StartTimedOut).toErrorState()
        val refused = UpdateEvent.Failed(UpdateFailure.DeviceRefused("no ota partition")).toErrorState()

        assertEquals(UiText.Resource(Res.string.firmware_update_start_timed_out), timedOut.error)
        assertEquals(
            UiText.Resource(Res.string.firmware_update_ota_unsupported_reason, "no ota partition"),
            refused.error,
        )
        for (error in listOf(timedOut, refused)) {
            assertNull(error.details)
            assertFalse(error.rawFailure)
        }
    }

    @Test
    fun `a failure after the transfer began says the device may have no firmware and keeps its own class`() {
        val failed = UpdateEvent.Failed(UpdateFailure.Other("link lost"), writeStarted = true).toErrorState()

        val error = assertIs<UiText.Resource>(failed.error)
        assertEquals(Res.string.firmware_update_may_have_no_firmware, error.res)
        assertEquals(UiText.Resource(Res.string.firmware_update_interrupted), error.args.single())
        assertEquals("firmware_update_ota_failed", failed.reportedFailure().flashErrorClass())
    }

    @Test
    fun `a failure with the firmware put back or before any transfer carries no such note`() {
        val reinstalled =
            UpdateEvent.Failed(UpdateFailure.BootloaderUnverified, writeStarted = true, firmwareReinstalled = true)
        val beforeTransfer = UpdateEvent.Failed(UpdateFailure.Other("no bootloader found"))

        for (failed in listOf(reinstalled, beforeTransfer)) {
            val error = assertIs<UiText.Resource>(failed.toErrorState().error)
            assertTrue(error.res != Res.string.firmware_update_may_have_no_firmware, failed.toString())
        }
    }
}
