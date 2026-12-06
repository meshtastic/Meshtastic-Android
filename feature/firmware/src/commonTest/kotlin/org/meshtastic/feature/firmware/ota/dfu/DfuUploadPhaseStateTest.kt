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
package org.meshtastic.feature.firmware.ota.dfu

import org.meshtastic.feature.firmware.ota.UpdateEvent
import org.meshtastic.feature.firmware.ota.UploadImage
import kotlin.test.Test
import kotlin.test.assertEquals

class DfuUploadPhaseStateTest {
    @Test
    fun `PREPARING is its own phase rather than Uploading at zero`() {
        assertEquals(
            UpdateEvent.PreparingFlash,
            dfuUploadPhaseEvent(DfuUploadPhase.PREPARING, UploadImage.Bootloader, true),
        )
    }

    @Test
    fun `STARTED leaves the erase wait for streaming at zero`() {
        assertEquals(
            UpdateEvent.Streaming(UploadImage.Bootloader, lowSpeed = true),
            dfuUploadPhaseEvent(DfuUploadPhase.STARTED, UploadImage.Bootloader, true),
        )
    }

    @Test
    fun `STREAMING returns to streaming with the image and slow flag kept`() {
        assertEquals(
            UpdateEvent.Streaming(UploadImage.ApplicationAfterBootloader, lowSpeed = true),
            dfuUploadPhaseEvent(DfuUploadPhase.STREAMING, UploadImage.ApplicationAfterBootloader, true),
        )
    }
}
