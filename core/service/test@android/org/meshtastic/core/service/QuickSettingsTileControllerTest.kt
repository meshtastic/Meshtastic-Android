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
package org.meshtastic.core.service

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakeApplicationCoroutineScope
import org.meshtastic.core.testing.prefs.FakeRadioPrefs
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.sdk.ConnectionState
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuickSettingsTileControllerTest {
    private val address = "xAA:BB:CC:DD:EE:FF"
    private val radioController = FakeRadioController()
    private val radioPrefs = FakeRadioPrefs()
    private val serviceControl = FakeTileServiceControl()
    private val tileRefresher = CountingTileRefresher()

    private class FakeTileServiceControl : TileServiceControl {
        override var isRunning = false
        var accepts = true
        var starts = 0

        override fun start(): Boolean {
            starts++
            return accepts
        }
    }

    private class CountingTileRefresher : TileRefresher {
        var refreshes = 0

        override fun requestRefresh() {
            refreshes++
        }
    }

    private fun TestScope.controller(radioInterfaceService: FakeRadioInterfaceService) = QuickSettingsTileController(
        radioController = radioController,
        radioInterfaceService = radioInterfaceService,
        radioPrefs = radioPrefs,
        nodeRepository = FakeNodeRepository(),
        serviceControl = serviceControl,
        tileRefresher = tileRefresher,
        appScope = FakeApplicationCoroutineScope(StandardTestDispatcher(testScheduler)),
    )

    private fun TestScope.radioInterfaceService(selected: String? = null) =
        FakeRadioInterfaceService(backgroundScope).also { it.setDeviceAddress(selected) }

    @Test
    fun `a failed read of the saved radio opens the Connect tab`() = runTest {
        radioPrefs.loadFailure = IOException("disk read failed")

        assertTrue(controller(radioInterfaceService()).onClick())
    }

    @Test
    fun `tapping a connected tile disconnects and forgets the device`() = runTest {
        serviceControl.isRunning = true
        radioController.setConnectionState(ConnectionState.Connected)
        radioPrefs.setDevName("Meshtastic_1234")

        val opensConnections = controller(radioInterfaceService(address)).onClick()
        advanceUntilIdle()

        assertFalse(opensConnections)
        assertNull(radioPrefs.devName.value)
        assertEquals("n", radioController.lastSetDeviceAddress)
        assertEquals(0, serviceControl.starts)
    }

    @Test
    fun `tapping a tile whose service is running but disconnected reconnects the saved device`() = runTest {
        serviceControl.isRunning = true
        radioController.setConnectionState(ConnectionState.Disconnected)

        val opensConnections = controller(radioInterfaceService(address)).onClick()
        advanceUntilIdle()

        assertFalse(opensConnections)
        assertEquals(address, radioController.lastSetDeviceAddress)
        assertEquals(0, serviceControl.starts)
    }

    @Test
    fun `tapping a tile whose service is stopped starts the service`() = runTest {
        serviceControl.isRunning = false

        val opensConnections = controller(radioInterfaceService(address)).onClick()

        assertFalse(opensConnections)
        assertEquals(1, serviceControl.starts)
    }

    @Test
    fun `a refused service start opens the Connect tab`() = runTest {
        serviceControl.isRunning = false
        serviceControl.accepts = false

        assertTrue(controller(radioInterfaceService(address)).onClick())
    }

    @Test
    fun `each distinct tile state requests one refresh and a second observer adds none`() = runTest {
        val controller = controller(radioInterfaceService(address))

        controller.startObserving()
        controller.startObserving()
        advanceUntilIdle()
        assertEquals(1, tileRefresher.refreshes)

        serviceControl.isRunning = true
        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()
        assertEquals(2, tileRefresher.refreshes)
    }
}
