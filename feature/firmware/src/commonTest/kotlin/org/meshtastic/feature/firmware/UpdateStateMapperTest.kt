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
import org.meshtastic.core.resources.firmware_update_may_have_no_firmware
import org.meshtastic.core.resources.firmware_update_ota_failed
import org.meshtastic.core.resources.firmware_update_slow_bootloader_hint
import org.meshtastic.feature.firmware.ota.UpdateEvent
import org.meshtastic.feature.firmware.ota.UpdateFailure
import org.meshtastic.feature.firmware.ota.UploadImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
    fun `an unclassified failure reads as the raw OTA failure and keeps nothingWritten`() {
        val error = UpdateEvent.Failed(UpdateFailure.Other("link lost"), nothingWritten = true).toErrorState()

        assertEquals(UiText.Resource(Res.string.firmware_update_ota_failed, "link lost"), error.error)
        assertTrue(error.nothingWritten)
    }

    @Test
    fun `a failure after the transfer began says the device may have no firmware and keeps its own class`() {
        val failed = UpdateEvent.Failed(UpdateFailure.Other("link lost"), writeStarted = true).toErrorState()

        val error = assertIs<UiText.Resource>(failed.error)
        assertEquals(Res.string.firmware_update_may_have_no_firmware, error.res)
        assertEquals("firmware_update_ota_failed", failed.error.flashErrorClass())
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
