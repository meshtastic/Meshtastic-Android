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
package org.meshtastic.core.ble

import android.bluetooth.BluetoothAdapter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.testing.lifecycle.TestLifecycleOwner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Android adapter path behind the Bluetooth hold: construction, broadcasts and serialized refreshes. */
@OptIn(ExperimentalCoroutinesApi::class)
class AndroidBluetoothRepositoryTest {

    private lateinit var testDispatcher: TestDispatcher
    private lateinit var lifecycleOwner: TestLifecycleOwner
    private val dispatchers
        get() = CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher)

    private class FakeAdapterAccess : BluetoothAdapterAccess {
        override var isSupported: Boolean = true
        var enabledState: Boolean = true
        var permissions: Boolean = true
        var bonded: List<BondedDeviceInfo> = emptyList()
        var bondedFailure: Throwable? = null
        var bondedGate: CompletableDeferred<Unit>? = null

        var onEnabledRead: (() -> Unit)? = null
        var onBondedRead: (() -> Unit)? = null
        var bondCalls: Int = 0
            private set

        override val isEnabled: Boolean
            get() {
                onEnabledRead?.invoke()
                return enabledState
            }

        override fun hasBluetoothPermissions(): Boolean = permissions

        override suspend fun bondedDevices(): List<BondedDeviceInfo> {
            onBondedRead?.invoke()
            bondedGate?.await()
            bondedFailure?.let { throw it }
            return bonded
        }

        override fun isBonded(address: String): Boolean = bonded.any { it.address.equals(address, ignoreCase = true) }

        override suspend fun bond(address: String, pin: String?) {
            bondCalls++
        }
    }

    private class FakeAdapterStateBroadcasts : AdapterStateBroadcasts {
        class Registration(val action: String, val flag: Int, val onChange: () -> Unit) {
            var closed = false
        }

        val registrations = mutableListOf<Registration>()

        val active: List<Registration>
            get() = registrations.filter { !it.closed }

        override fun register(action: String, flag: Int, onChange: () -> Unit): AutoCloseable {
            val registration = Registration(action, flag, onChange)
            registrations += registration
            return AutoCloseable { registration.closed = true }
        }

        fun deliver() {
            active.forEach { it.onChange() }
        }
    }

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

    private fun repository(
        adapter: FakeAdapterAccess = FakeAdapterAccess(),
        broadcasts: FakeAdapterStateBroadcasts = FakeAdapterStateBroadcasts(),
    ): AndroidBluetoothRepository = AndroidBluetoothRepository(
        adapter = adapter,
        broadcasts = broadcasts,
        bondBroadcasts = FakeBondBroadcasts(),
        dispatchers = dispatchers,
        processLifecycle = lifecycleOwner.lifecycle,
    )

    @Test
    fun `construction reads the adapter's enabled state before any refresh`() {
        assertTrue(repository(FakeAdapterAccess().apply { enabledState = true }).state.value.enabled)
        assertFalse(repository(FakeAdapterAccess().apply { enabledState = false }).state.value.enabled)
    }

    @Test
    fun `the adapter watch registers for not-exported adapter changes and unregisters when cancelled`() =
        runTest(testDispatcher) {
            val broadcasts = FakeAdapterStateBroadcasts()
            repository(broadcasts = broadcasts)
            advanceUntilIdle()

            val registration = broadcasts.active.single()
            assertEquals(BluetoothAdapter.ACTION_STATE_CHANGED, registration.action)
            assertEquals(ContextCompat.RECEIVER_NOT_EXPORTED, registration.flag)

            lifecycleOwner.destroyAndAwait()

            assertTrue(broadcasts.active.isEmpty(), "the receiver is unregistered when the lifecycle ends")
        }

    @Test
    fun `adapter broadcasts publish the new enabled state and reading`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val broadcasts = FakeAdapterStateBroadcasts()
        val repository = repository(adapter, broadcasts)
        val readings = mutableListOf<Boolean>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            repository.adapterAvailability.collect { readings += it }
        }
        advanceUntilIdle()
        assertTrue(repository.state.value.enabled)

        adapter.enabledState = false
        broadcasts.deliver()
        advanceUntilIdle()
        assertFalse(repository.state.value.enabled)

        adapter.enabledState = true
        broadcasts.deliver()
        advanceUntilIdle()
        assertTrue(repository.state.value.enabled)
        assertEquals(listOf(true, false, true), readings)
    }

    @Test
    fun `the watch's registration read catches a change made after construction`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val repository = repository(adapter)
        val readings = mutableListOf<Boolean>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            repository.adapterAvailability.collect { readings += it }
        }

        // The adapter turns off after the constructor read but before the watch registers.
        adapter.enabledState = false
        advanceUntilIdle()

        assertFalse(repository.state.value.enabled, "a change before registration is published")
        assertEquals(listOf(false), readings, "the registration read reports the adapter as it is now")
    }

    @Test
    fun `overlapping refreshes are serialized`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess()
        val repository = repository(adapter)
        advanceUntilIdle()
        val events = mutableListOf<String>()
        adapter.onEnabledRead = { events += "enabled" }
        adapter.onBondedRead = { events += "bonded" }
        val gate = CompletableDeferred<Unit>()
        adapter.bondedGate = gate

        val first = launch { repository.updateBluetoothState() }
        runCurrent()
        assertEquals(listOf("enabled", "bonded"), events)

        val second = launch { repository.updateBluetoothState() }
        runCurrent()

        assertEquals(listOf("enabled", "bonded"), events, "a second refresh waits for the first to finish")
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(
            listOf("enabled", "bonded", "enabled", "bonded"),
            events,
            "each refresh reads the adapter, then the bonded devices",
        )
        first.join()
        second.join()
    }
}
