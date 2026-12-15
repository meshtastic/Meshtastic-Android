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

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The receiver lifecycle around a permission request; the result decision is covered by [UsbPermissionOutcomeTest]. */
class UsbManagerTest {

    private class FakeSession : UsbPermissionSession {
        var requests = 0
        var closes = 0
        var onResult: ((String?, Boolean) -> Unit)? = null

        override fun request() {
            requests += 1
        }

        override fun close() {
            closes += 1
        }
    }

    @Test
    fun `permission flow waits for its own device then unregisters`() = runTest {
        val session = FakeSession()
        val result =
            async(start = CoroutineStart.UNDISPATCHED) {
                usbPermissionFlow(
                    device = "/dev/bus/usb/001/001",
                    hasPermission = { true },
                    open = { onResult ->
                        session.onResult = onResult
                        session
                    },
                )
                    .first()
            }
        runCurrent()

        assertEquals(1, session.requests)

        session.onResult!!("/dev/bus/usb/001/002", true)
        runCurrent()
        assertFalse(result.isCompleted)
        assertEquals(0, session.closes)

        session.onResult!!("/dev/bus/usb/001/001", true)
        runCurrent()

        assertTrue(result.await())
        runCurrent()
        assertEquals(1, session.closes)
    }
}
