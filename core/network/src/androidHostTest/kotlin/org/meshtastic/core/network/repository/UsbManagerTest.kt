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

import android.app.Application
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The receiver registration contract; the result decision is covered by [UsbPermissionOutcomeTest]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UsbManagerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        shadowOf(context.applicationContext as Application).clearRegisteredReceivers()
    }

    @Test
    fun `permission receiver is private and waits for its own device then unregisters`() = runTest {
        val device = usbDevice("/dev/bus/usb/001/001")
        var requestCalls = 0
        val result =
            async(start = CoroutineStart.UNDISPATCHED) {
                usbPermissionResultFlow(
                    context,
                    device,
                    hasPermission = { true },
                    requestPermission = {
                        requestCalls += 1
                    },
                )
                    .first()
            }
        runCurrent()

        assertEquals(1, requestCalls)
        val registration = usbPermissionRegistrations().single()
        assertEquals(ContextCompat.RECEIVER_NOT_EXPORTED, registration.flags)

        registration.broadcastReceiver.onReceive(context, resultIntent(usbDevice("/dev/bus/usb/001/002")))
        runCurrent()
        assertFalse(result.isCompleted)

        registration.broadcastReceiver.onReceive(context, resultIntent(device))
        runCurrent()

        assertTrue(result.await())
        runCurrent()
        assertTrue(usbPermissionRegistrations().isEmpty())
    }

    private fun resultIntent(device: UsbDevice): Intent = Intent(ACTION_USB_PERMISSION)
        .setPackage(context.packageName)
        .putExtra(UsbManager.EXTRA_DEVICE, device)
        .putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, true)

    private fun usbPermissionRegistrations() =
        shadowOf(context.applicationContext as Application).registeredReceivers.filter {
            it.intentFilter.hasAction(ACTION_USB_PERMISSION)
        }

    private fun usbDevice(name: String): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { ReflectionHelpers.setField(it, "mName", name) }
}
