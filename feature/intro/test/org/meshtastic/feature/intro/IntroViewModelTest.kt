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
package org.meshtastic.feature.intro

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Bootstrap tests for IntroViewModel.
 *
 * Tests the intro navigation flow logic.
 */
class IntroViewModelTest {

    private lateinit var viewModel: IntroViewModel

    @BeforeTest
    fun setUp() {
        viewModel = IntroViewModel()
    }

    @Test
    fun testWelcomeNavigatesNextToBluetooth() {
        val next = viewModel.getNextKey(Welcome, allPermissionsGranted = false)
        assertEquals(Bluetooth, next)
    }

    @Test
    fun testWelcomeSkipsBluetoothOnHardwareWithoutIt() {
        val next = viewModel.getNextKey(Welcome, allPermissionsGranted = false, bluetoothSupported = false)
        assertEquals(Location, next)
    }

    @Test
    fun testBluetoothNavigatesToLocation() {
        val next = viewModel.getNextKey(Bluetooth, allPermissionsGranted = false)
        assertEquals(Location, next)
    }

    /**
     * On API < 31 the Bluetooth screen asks for ACCESS_FINE_LOCATION itself, so a Location screen after it would ask
     * for the same system permission twice in a row — and a user who declines both is USER_FIXED before reaching the
     * app, with no dialog available again.
     */
    @Test
    fun testBluetoothSkipsLocationWhenItAlreadyAskedForIt() {
        val next = viewModel.getNextKey(Bluetooth, allPermissionsGranted = false, bluetoothRequiresLocation = true)
        assertEquals(Notifications, next)
    }

    /** Desktop has no position of its own to share, so its flow never offers the location step. */
    @Test
    fun testBluetoothSkipsLocationWhereTheDeviceHasNone() {
        val next = viewModel.getNextKey(Bluetooth, allPermissionsGranted = true, locationSupported = false)
        assertEquals(Notifications, next)
    }

    @Test
    fun testWelcomeWithoutBluetoothOrLocationGoesToNotifications() {
        val next =
            viewModel.getNextKey(
                Welcome,
                allPermissionsGranted = true,
                bluetoothSupported = false,
                locationSupported = false,
            )
        assertEquals(Notifications, next)
    }

    @Test
    fun testLocationNavigatesToNotifications() {
        val next = viewModel.getNextKey(Location, allPermissionsGranted = false)
        assertEquals(Notifications, next)
    }

    @Test
    fun testNotificationsWithPermissionNavigatesToCriticalAlerts() {
        val next = viewModel.getNextKey(Notifications, allPermissionsGranted = true)
        assertEquals(CriticalAlerts, next)
    }

    @Test
    fun testNotificationsWithoutPermissionNavigatesToNull() {
        val next = viewModel.getNextKey(Notifications, allPermissionsGranted = false)
        assertNull(next, "Notifications should navigate to null when permissions not granted")
    }

    @Test
    fun testCriticalAlertsIsTerminal() {
        val next = viewModel.getNextKey(CriticalAlerts, allPermissionsGranted = true)
        assertNull(next, "CriticalAlerts should not navigate further")
    }

    @Test
    fun testTvStillAsksForBluetooth() {
        val next = viewModel.getNextKey(Welcome, allPermissionsGranted = false, tvMode = true)
        assertEquals(Bluetooth, next)
    }

    /** A TV has no GPS to share and no notification or Do Not Disturb settings to send the user to. */
    @Test
    fun testTvOnboardingEndsAfterBluetooth() {
        val next =
            viewModel.getNextKey(
                Bluetooth,
                allPermissionsGranted = true,
                bluetoothRequiresLocation = true,
                tvMode = true,
            )
        assertNull(next)
    }

    @Test
    fun testTvWithoutBluetoothEndsAfterWelcome() {
        val next =
            viewModel.getNextKey(Welcome, allPermissionsGranted = true, bluetoothSupported = false, tvMode = true)
        assertNull(next)
    }
}
