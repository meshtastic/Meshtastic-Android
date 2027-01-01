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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.network.repository.SerialDevicePresence
import org.meshtastic.core.testing.ble.FakeBluetoothRepository
import org.meshtastic.core.testing.lifecycle.TestLifecycleOwner
import org.meshtastic.core.testing.network.FakeNetworkRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the link supervisor is told about the Bluetooth adapter: a first read, or a return from off. */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkEnvironmentObserverTest {

    private lateinit var testDispatcher: TestDispatcher
    private lateinit var lifecycleOwner: TestLifecycleOwner
    private val bluetooth = FakeBluetoothRepository()
    private val returnsFromOff = mutableListOf<Boolean>()
    private var losses = 0

    @BeforeTest
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        lifecycleOwner = TestLifecycleOwner()
    }

    @AfterTest
    fun tearDown() {
        lifecycleOwner.destroy()
        Dispatchers.resetMain()
    }

    private fun observe(onBluetoothLost: () -> Unit = {}) {
        val observer =
            LinkEnvironmentObserver(
                bluetoothRepository = bluetooth,
                networkRepository = FakeNetworkRepository(),
                serialDevicePresence =
                object : SerialDevicePresence {
                    override val deviceKeys: StateFlow<Set<String>> = MutableStateFlow(emptySet())
                },
                radioOperationLock = RadioOperationLock(),
                processLifecycle = lifecycleOwner.lifecycle,
            )
        observer.start(
            flowOf("xAA:BB:CC:DD:EE:FF"),
            onRecovered = {},
            onBluetoothRestored = { returned, _, _ -> returnsFromOff += returned },
            onBluetoothLost = onBluetoothLost,
        ) {}
    }

    @Test
    fun `the first read of an enabled adapter is not a return from off`() = runTest(testDispatcher) {
        bluetooth.setBluetoothEnabled(true)

        observe()
        advanceUntilIdle()
        assertEquals(false, returnsFromOff.single())
        returnsFromOff.clear()

        bluetooth.setBluetoothEnabled(false)
        advanceUntilIdle()
        bluetooth.setBluetoothEnabled(true)
        advanceUntilIdle()

        assertEquals(true, returnsFromOff.single(), "an off-to-on edge is reported as a return")
    }

    @Test
    fun `an off and on pair collected together still reports a return`() = runTest(testDispatcher) {
        bluetooth.setBluetoothEnabled(true)
        observe()
        advanceUntilIdle()
        assertEquals(false, returnsFromOff.single())
        returnsFromOff.clear()

        // Both edges land before the collector runs, as when the published state has already returned to enabled.
        bluetooth.setBluetoothEnabled(false)
        bluetooth.setBluetoothEnabled(true)
        advanceUntilIdle()

        assertEquals(true, returnsFromOff.single(), "exactly one genuine return reaches the callback")
    }

    @Test
    fun `a repeated enabled report is not a return from off`() = runTest(testDispatcher) {
        observe()
        advanceUntilIdle()
        assertEquals(false, returnsFromOff.single())
        returnsFromOff.clear()

        // The repository reports every adapter broadcast; a second enabled reading with no off in between is the
        // adapter still being on, not a return from off.
        bluetooth.setBluetoothEnabled(true)
        advanceUntilIdle()

        assertTrue(returnsFromOff.isEmpty(), "a duplicate enabled report is not a return from off")
    }

    @Test
    fun `an adapter off at start reports its first on as a return`() = runTest(testDispatcher) {
        bluetooth.setBluetoothEnabled(false)

        observe()
        advanceUntilIdle()
        assertTrue(returnsFromOff.isEmpty(), "the off reading at start is not a return")

        bluetooth.setBluetoothEnabled(true)
        advanceUntilIdle()

        assertEquals(true, returnsFromOff.single(), "the first on after starting off is a return from off")
    }

    @Test
    fun `an off reading after an earlier reading reports a loss`() = runTest(testDispatcher) {
        bluetooth.setBluetoothEnabled(true)

        observe { losses += 1 }
        advanceUntilIdle()
        assertEquals(0, losses, "the enabled reading at start is not a loss")

        bluetooth.setBluetoothEnabled(false)
        advanceUntilIdle()

        assertEquals(1, losses, "the off edge after an earlier reading is reported as a loss")
    }

    @Test
    fun `an adapter off at start is not a loss and the next off edge is`() = runTest(testDispatcher) {
        bluetooth.setBluetoothEnabled(false)

        observe { losses += 1 }
        advanceUntilIdle()
        assertEquals(0, losses, "the off reading at start is not a loss")

        bluetooth.setBluetoothEnabled(true)
        advanceUntilIdle()
        assertEquals(0, losses, "the adapter coming on is not a loss")

        bluetooth.setBluetoothEnabled(false)
        advanceUntilIdle()

        assertEquals(1, losses, "the off edge after the adapter returned is reported as a loss")
    }
}
