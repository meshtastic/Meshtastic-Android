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
package org.meshtastic.core.network.repository

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class UsbPermissionOutcomeTest {
    private val requested = "/dev/bus/usb/001/001"
    private val other = "/dev/bus/usb/001/002"

    @Test
    fun `a result for another device is ignored`() {
        assertNull(usbPermissionOutcome(requested, other, grantedExtra = { true }, hasPermission = { true }))
    }

    @Test
    fun `a broadcast grant confirmed by the platform is granted`() {
        assertEquals(
            true,
            usbPermissionOutcome(requested, requested, grantedExtra = { true }, hasPermission = { true }),
        )
    }

    @Test
    fun `a broadcast grant without the platform permission is denied`() {
        assertEquals(
            false,
            usbPermissionOutcome(requested, requested, grantedExtra = { true }, hasPermission = { false }),
        )
    }

    @Test
    fun `a broadcast denial is denied without asking the platform`() {
        var platformChecked = false
        val outcome =
            usbPermissionOutcome(
                requested,
                requested,
                grantedExtra = { false },
                hasPermission = {
                    platformChecked = true
                    true
                },
            )
        assertEquals(false, outcome)
        assertFalse(platformChecked)
    }

    @Test
    fun `a result without a device is denied without asking the platform`() {
        var platformChecked = false
        val outcome =
            usbPermissionOutcome(
                requested,
                null,
                grantedExtra = { true },
                hasPermission = {
                    platformChecked = true
                    true
                },
            )
        assertEquals(false, outcome)
        assertFalse(platformChecked)
    }
}
