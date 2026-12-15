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
import org.meshtastic.core.resources.firmware_update_transfer_percent
import org.meshtastic.core.resources.firmware_update_transfer_progress
import kotlin.test.Test
import kotlin.test.assertEquals

class TransferProgressFormatTest {

    // ----- formatTransferProgress -----

    @Test
    fun `formatTransferProgress omits speed when throughput is zero`() {
        assertEquals(
            UiText.Resource(Res.string.firmware_update_transfer_percent, 50),
            formatTransferProgress(progress = 0.5f, totalBytes = 1000, bytesPerSecond = 0),
        )
    }

    @Test
    fun `formatTransferProgress omits speed when throughput is non-positive`() {
        assertEquals(
            UiText.Resource(Res.string.firmware_update_transfer_percent, 0),
            formatTransferProgress(progress = 0f, totalBytes = 1000, bytesPerSecond = -5),
        )
    }

    @Test
    fun `formatTransferProgress passes the rate in decimal kilobytes and the ETA in seconds`() {
        // 1,000,000 bytes left at 12,600 B/s: 12.60 kB/s (12.3 KiB/s in binary), 79 s to go.
        assertEquals(
            UiText.Resource(Res.string.firmware_update_transfer_progress, 50, "12.60 kB", 79),
            formatTransferProgress(progress = 0.5f, totalBytes = 2_000_000, bytesPerSecond = 12_600),
        )
    }
}
