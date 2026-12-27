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

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.database.FakeDatabaseManager
import org.meshtastic.core.testing.network.FakeTakServerIntegration
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.prefs.FakeTakPrefs
import org.meshtastic.core.testing.radio.FakeMeshConnectionManager
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository

abstract class MeshServiceOrchestratorTestFixture {

    internal companion object {
        const val DEFAULT_ADDRESS = "x:AA:BB:CC:DD:EE:FF"
    }

    // connect() only counts, as the stub it replaces did; sessions are driven through setActiveSession.
    internal val radioInterfaceService = FakeRadioInterfaceService().apply { connectAdmitsSession = false }
    internal val serviceRepository = FakeServiceRepository()
    internal val nodeManager = FakeNodeManager()

    internal val serviceNotifications = FakeMeshNotificationManager()
    internal val takServerIntegration = FakeTakServerIntegration()
    internal val takPrefs = FakeTakPrefs()
    internal val databaseManager = FakeDatabaseManager()
    internal val connectionManager = FakeMeshConnectionManager()

    /**
     * The device-switch serialization the tests run explicit-switch steps through; a startup that ignores it cannot
     * claim to be gated by it.
     */
    internal val deviceSwitchMutexHolder = DeviceSwitchMutex()
    internal val deviceSwitchMutex = deviceSwitchMutexHolder.mutex

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val testDispatcher = UnconfinedTestDispatcher()

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val dispatchers =
        CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher)

    /** Stubs the shared flow dependencies used by every test and returns an orchestrator. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun createOrchestrator(
        // A valid default address lets every start() proceed through the new
        // wait-for-valid-address -> DB switch -> connect ordering without per-test boilerplate.
        // Tests that need a different initial address (or no address) override it explicitly.
        deviceAddress: String = DEFAULT_ADDRESS,
        takRunningFlow: MutableStateFlow<Boolean> = MutableStateFlow(false),
        // Granted by default so every pre-existing test keeps reaching connect(); DEFAULT_ADDRESS is BLE
        // anyway, but the cold-start ordering test deliberately uses a TCP address.
        localNetworkAccess: LocalNetworkAccess = LocalNetworkAccess { true },
    ): MeshServiceOrchestrator {
        radioInterfaceService.setDeviceAddress(deviceAddress)
        radioInterfaceService.setActiveSession(RadioSessionContext(0L, deviceAddress))
        takServerIntegration.isRunning = takRunningFlow

        return MeshServiceOrchestrator(
            radioInterfaceService = radioInterfaceService,
            serviceStateWriter = serviceRepository,
            nodeManager = nodeManager,
            serviceNotifications = serviceNotifications,
            takServerIntegration = takServerIntegration,
            takPrefs = takPrefs,
            databaseManager = databaseManager,
            connectionManager = connectionManager,
            dispatchers = dispatchers,
            localNetworkAccess = localNetworkAccess,
            lastBleNodeRecorder = {},
            deviceSwitchLock = deviceSwitchMutexHolder,
        )
    }
}
