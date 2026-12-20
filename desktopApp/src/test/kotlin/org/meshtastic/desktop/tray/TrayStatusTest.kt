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
package org.meshtastic.desktop.tray

import kotlin.test.Test
import kotlin.test.assertEquals

class TrayStatusTest {

    private fun parts(status: TrayStatus) = trayStatusParts(status, { "$it unread" }, { "$it%" })

    @Test
    fun `the status shows name unread and a measured battery`() {
        assertEquals(listOf("Base", "3 unread", "87%"), parts(TrayStatus("Base", unread = 3, batteryLevel = 87)))
    }

    @Test
    fun `charging and a missing reading show no battery and no unread hides the count`() {
        // Firmware reports 101 with no battery or while charging; 0 reads as no reading as in Node.batteryStr.
        assertEquals(listOf("Base"), parts(TrayStatus("Base", unread = 0, batteryLevel = 101)))
        assertEquals(listOf("Base"), parts(TrayStatus("Base", unread = 0, batteryLevel = 0)))
        assertEquals(listOf("Base", "100%"), parts(TrayStatus("Base", unread = 0, batteryLevel = 100)))
    }

    @Test
    fun `no connected radio shows no status`() {
        assertEquals(emptyList(), parts(TrayStatus(null, unread = 4, batteryLevel = 50)))
    }
}
