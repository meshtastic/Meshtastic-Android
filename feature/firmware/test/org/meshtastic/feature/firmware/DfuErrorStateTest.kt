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

import org.meshtastic.sdk.firmwareupdate.FirmwareImageException
import org.meshtastic.sdk.firmwareupdate.UpdateEvent
import org.meshtastic.sdk.firmwareupdate.UpdateFailure
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A run that wrote nothing owes no recovery record; a failure once the board is in its bootloader keeps it. */
class DfuErrorStateTest {

    @Test
    fun `a package the update cannot use wrote nothing`() {
        assertTrue(FirmwareImageException("manifest.json not found in DFU zip").toErrorState().nothingWritten)
    }

    @Test
    fun `an unexpected failure before the update started keeps the recovery record`() {
        assertFalse(IllegalStateException("disk full").toErrorState().nothingWritten)
    }

    @Test
    fun `the SDK's nothing-written flag reaches the screen state both ways`() {
        assertTrue(UpdateEvent.Failed(UpdateFailure.StartTimedOut, nothingWritten = true).toErrorState().nothingWritten)
        assertFalse(UpdateEvent.Failed(UpdateFailure.StartTimedOut).toErrorState().nothingWritten)
    }
}
