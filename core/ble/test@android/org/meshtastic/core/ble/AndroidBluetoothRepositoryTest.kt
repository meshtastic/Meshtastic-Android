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
import kotlinx.coroutines.CancellationException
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
        var enabledFailure: Throwable? = null
        var permissions: Boolean = true
        var bonded: List<BondedDeviceInfo> = emptyList()
        var bondedFailure: Throwable? = null
        var bondedGate: CompletableDeferred<Unit>? = null

        /** Set when a bonded read observed its own cancellation, as when the scope ends while the read waits. */
        var sawReadCancellation: Boolean = false
            private set

        var onEnabledRead: (() -> Unit)? = null
        var onBondedRead: (() -> Unit)? = null
        var bondedReads: Int = 0
            private set

        var bondCalls: Int = 0
            private set

        var bondGate: CompletableDeferred<Unit>? = null

        override val isEnabled: Boolean
            get() {
                onEnabledRead?.invoke()
                enabledFailure?.let { throw it }
                return enabledState
            }

        override fun hasBluetoothPermissions(): Boolean = permissions

        override suspend fun bondedDevices(): List<BondedDeviceInfo> {
            bondedReads++
            onBondedRead?.invoke()
            try {
                bondedGate?.await()
            } catch (e: CancellationException) {
                sawReadCancellation = true
                throw e
            }
            bondedFailure?.let { throw it }
            return bonded
        }

        override fun isBonded(address: String): Boolean = bonded.any { it.address.equals(address, ignoreCase = true) }

        override suspend fun bond(address: String, pin: String?) {
            bondCalls++
            bondGate?.await()
        }
    }

    private class FakeAdapterStateBroadcasts : AdapterStateBroadcasts {
        class Registration(val action: String, val flag: Int, val onChange: (Int?) -> Unit) {
            var closed = false
        }

        val registrations = mutableListOf<Registration>()

        val active: List<Registration>
            get() = registrations.filter { !it.closed }

        override fun register(action: String, flag: Int, onChange: (Int?) -> Unit): AutoCloseable {
            val registration = Registration(action, flag, onChange)
            registrations += registration
            return AutoCloseable { registration.closed = true }
        }

        fun deliver(state: Int?) {
            active.forEach { it.onChange(state) }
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
        val readings = mutableListOf<AdapterAvailability>()
        backgroundScope.launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
            repository.adapterAvailability.collect { readings += it }
        }
        runCurrent()
        assertTrue(repository.state.value.enabled)

        adapter.enabledState = false
        broadcasts.deliver(BluetoothAdapter.STATE_OFF)
        runCurrent()
        assertFalse(repository.state.value.enabled)

        adapter.enabledState = true
        broadcasts.deliver(BluetoothAdapter.STATE_ON)
        runCurrent()
        assertTrue(repository.state.value.enabled)
        assertEquals(
            listOf(
                AdapterAvailability(enabled = true, sequence = 1L),
                AdapterAvailability(enabled = false, sequence = 2L),
                AdapterAvailability(enabled = true, sequence = 3L),
            ),
            readings,
            "each settled broadcast publishes its own reading in order",
        )
    }

    @Test
    fun `adapter readings carry increasing sequences that match the repository sequence`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val broadcasts = FakeAdapterStateBroadcasts()
        val repository = repository(adapter, broadcasts)
        val readings = mutableListOf<AdapterAvailability>()
        backgroundScope.launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
            repository.adapterAvailability.collect { readings += it }
        }
        runCurrent()

        adapter.enabledState = false
        broadcasts.deliver(BluetoothAdapter.STATE_OFF)
        runCurrent()
        adapter.enabledState = true
        broadcasts.deliver(BluetoothAdapter.STATE_ON)
        runCurrent()

        assertEquals(
            listOf(
                AdapterAvailability(enabled = true, sequence = 1L),
                AdapterAvailability(enabled = false, sequence = 2L),
                AdapterAvailability(enabled = true, sequence = 3L),
            ),
            readings,
        )
        assertEquals(3L, repository.adapterAvailabilitySequence)
    }

    @Test
    fun `queued off and on broadcasts keep their states after the adapter is on again`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val broadcasts = FakeAdapterStateBroadcasts()
        val repository = repository(adapter, broadcasts)
        val readings = mutableListOf<AdapterAvailability>()
        backgroundScope.launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
            repository.adapterAvailability.collect { readings += it }
        }
        runCurrent()

        // Both callbacks run while the adapter is already back on, as when broadcasts wait behind a slow receiver
        // loop.
        adapter.enabledState = true
        broadcasts.deliver(BluetoothAdapter.STATE_OFF)
        broadcasts.deliver(BluetoothAdapter.STATE_ON)
        runCurrent()

        assertEquals(
            listOf(
                AdapterAvailability(enabled = true, sequence = 1L),
                AdapterAvailability(enabled = false, sequence = 2L),
                AdapterAvailability(enabled = true, sequence = 3L),
            ),
            readings,
            "a broadcast carries the state it reported, not the live read",
        )
    }

    @Test
    fun `transitional and invalid broadcasts do not publish an availability reading`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val broadcasts = FakeAdapterStateBroadcasts()
        val repository = repository(adapter, broadcasts)
        val readings = mutableListOf<AdapterAvailability>()
        backgroundScope.launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
            repository.adapterAvailability.collect { readings += it }
        }
        runCurrent()

        broadcasts.deliver(BluetoothAdapter.STATE_TURNING_OFF)
        broadcasts.deliver(BluetoothAdapter.STATE_TURNING_ON)
        broadcasts.deliver(BluetoothAdapter.ERROR)
        broadcasts.deliver(null)
        runCurrent()

        assertEquals(
            listOf(AdapterAvailability(enabled = true, sequence = 1L)),
            readings,
            "only settled on and off readings change availability",
        )
        assertTrue(repository.state.value.enabled)
    }

    @Test
    fun `adapter readings publish while a bonded refresh is slow and refreshes coalesce`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val broadcasts = FakeAdapterStateBroadcasts()
        val repository = repository(adapter, broadcasts)
        val readings = mutableListOf<AdapterAvailability>()
        backgroundScope.launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
            repository.adapterAvailability.collect { readings += it }
        }
        runCurrent()
        val bondedReadsBefore = adapter.bondedReads
        val gate = CompletableDeferred<Unit>()
        adapter.bondedGate = gate

        broadcasts.deliver(BluetoothAdapter.STATE_OFF)
        broadcasts.deliver(BluetoothAdapter.STATE_ON)
        broadcasts.deliver(BluetoothAdapter.STATE_OFF)
        broadcasts.deliver(BluetoothAdapter.STATE_ON)
        runCurrent()

        assertEquals(
            listOf(
                AdapterAvailability(enabled = true, sequence = 1L),
                AdapterAvailability(enabled = false, sequence = 2L),
                AdapterAvailability(enabled = true, sequence = 3L),
                AdapterAvailability(enabled = false, sequence = 4L),
                AdapterAvailability(enabled = true, sequence = 5L),
            ),
            readings,
            "availability follows each broadcast while the first bonded refresh is still blocked",
        )
        assertEquals(bondedReadsBefore + 1, adapter.bondedReads, "the first reading started its refresh")

        gate.complete(Unit)
        runCurrent()

        assertEquals(
            bondedReadsBefore + 2,
            adapter.bondedReads,
            "readings during a refresh coalesce into one follow-up",
        )
        assertTrue(repository.state.value.enabled)
    }

    @Test
    fun `a stalled consumer resumes with the ordered readings including the final return`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val broadcasts = FakeAdapterStateBroadcasts()
        val repository = repository(adapter, broadcasts)
        val readings = mutableListOf<AdapterAvailability>()
        val sawFirst = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        backgroundScope.launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
            repository.adapterAvailability.collect { reading ->
                readings += reading
                sawFirst.complete(Unit)
                release.await()
            }
        }
        runCurrent()
        assertTrue(sawFirst.isCompleted)
        assertTrue(readings.single().enabled, "the stalled collector has the registration reading")

        // More alternating readings than replay + the SharedFlow buffer; the last one is the adapter's return.
        repeat(9) {
            adapter.enabledState = false
            broadcasts.deliver(BluetoothAdapter.STATE_OFF)
            adapter.enabledState = true
            broadcasts.deliver(BluetoothAdapter.STATE_ON)
        }
        runCurrent()

        assertEquals(1, readings.size, "a stalled consumer is not given a synthetic recovery while paused")
        assertEquals(
            19L,
            repository.adapterAvailabilitySequence,
            "the registration read plus every cycle reading were produced while paused",
        )

        release.complete(Unit)
        runCurrent()

        assertEquals(
            (1L..19L).toList(),
            readings.map { it.sequence },
            "every ordered reading reaches the consumer after it resumes",
        )
        assertEquals(
            List(19) { it % 2 == 0 },
            readings.map { it.enabled },
            "the registration read and the final adapter return are never dropped",
        )
    }

    @Test
    fun `a stalled consumer beyond both capacities keeps the final off and on tail`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val broadcasts = FakeAdapterStateBroadcasts()
        val repository = repository(adapter, broadcasts)
        val readings = mutableListOf<AdapterAvailability>()
        val sawFirst = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        backgroundScope.launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
            repository.adapterAvailability.collect { reading ->
                readings += reading
                sawFirst.complete(Unit)
                release.await()
            }
        }
        runCurrent()
        assertTrue(sawFirst.isCompleted)
        assertEquals(1, readings.single().sequence)

        // More alternating readings than the availability SharedFlow and the handoff queue can hold together.
        val newReadings = 100
        repeat(newReadings / 2) {
            adapter.enabledState = false
            broadcasts.deliver(BluetoothAdapter.STATE_OFF)
            adapter.enabledState = true
            broadcasts.deliver(BluetoothAdapter.STATE_ON)
        }
        runCurrent()
        assertEquals(
            101L,
            repository.adapterAvailabilitySequence,
            "every cycle reading was produced while the consumer was paused",
        )
        assertEquals(1, readings.size, "the paused consumer receives no synthetic recovery")

        release.complete(Unit)
        runCurrent()

        // Survivors: the registration reading the collector already holds, plus sequence 2, which the first trySend
        // handed straight to the emitter waiting on an empty handoff. Of the 99 cycle readings that entered the
        // DROP_OLDEST handoff it kept the newest ADAPTER_HANDOFF_CAPACITY (64), sequences 38 through 101; the
        // availability SharedFlow buffered 17 of those survivors (sequence 2 plus 38 through 53), sequence 54 was
        // suspended mid-emission, and the rest complete in order once the consumer resumes.
        assertEquals(
            listOf(1L, 2L) + (38L..101L).toList(),
            readings.map { it.sequence },
            "dropped intermediate cycles are not replayed and the survivors are the newest handoff tail",
        )
        assertEquals(
            listOf(true, false) + List(64) { it % 2 == 1 },
            readings.map { it.enabled },
            "the final off remains beside the final on and the final return is retained",
        )
    }

    @Test
    fun `a failed refresh leaves the permanent refresh consumer alive for the next success`() =
        runTest(testDispatcher) {
            val adapter = FakeAdapterAccess().apply { enabledState = true }
            val broadcasts = FakeAdapterStateBroadcasts()
            val repository = repository(adapter, broadcasts)
            advanceUntilIdle()
            assertTrue(repository.state.value.enabled)

            adapter.enabledFailure = IllegalStateException("adapter read failed")
            adapter.enabledState = false
            broadcasts.deliver(BluetoothAdapter.STATE_OFF)
            advanceUntilIdle()
            assertTrue(repository.state.value.enabled, "the failed refresh leaves the last published state")

            adapter.enabledFailure = null
            broadcasts.deliver(BluetoothAdapter.STATE_OFF)
            advanceUntilIdle()
            assertFalse(repository.state.value.enabled, "the next broadcast still runs a refresh")
        }

    @Test
    fun `a cancelled refresh read leaves the consumer serving the next settled event`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val broadcasts = FakeAdapterStateBroadcasts()
        val repository = repository(adapter, broadcasts)
        advanceUntilIdle()
        assertTrue(repository.state.value.enabled)

        // A read cancelled on its own - a cancelled bonded read or an inner timeout - is not the consumer's end.
        adapter.enabledFailure = CancellationException("cancelled read")
        adapter.enabledState = false
        broadcasts.deliver(BluetoothAdapter.STATE_OFF)
        advanceUntilIdle()
        assertTrue(repository.state.value.enabled, "the cancelled refresh publishes nothing")

        adapter.enabledFailure = null
        broadcasts.deliver(BluetoothAdapter.STATE_OFF)
        advanceUntilIdle()
        assertFalse(
            repository.state.value.enabled,
            "the next settled event still runs a refresh and the state follows the adapter",
        )
    }

    @Test
    fun `the scope's own cancellation reaches a parked refresh and ends it promptly`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val broadcasts = FakeAdapterStateBroadcasts()
        adapter.bondedGate = CompletableDeferred()
        val repository = repository(adapter, broadcasts)
        advanceUntilIdle()
        assertEquals(1, adapter.bondedReads, "the first refresh waits inside the bonded read")
        assertTrue(repository.state.value.enabled)

        // destroyAndAwait joins the lifecycle scope: a swallowed cancellation or a spin here hangs the test.
        lifecycleOwner.destroyAndAwait()

        assertTrue(
            adapter.sawReadCancellation,
            "the scope's cancellation reaches the suspended read instead of being swallowed",
        )
    }

    @Test
    fun `a cancelled bond still refreshes the published state`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val broadcasts = FakeAdapterStateBroadcasts()
        val repository = repository(adapter, broadcasts)
        advanceUntilIdle()

        val gate = CompletableDeferred<Unit>()
        adapter.bondGate = gate
        val bonding = launch { repository.bond(MeshtasticBleDevice("xAA:BB:CC:DD:EE:FF", "target"), pin = null) }
        runCurrent()
        assertEquals(1, adapter.bondCalls, "the bond parks in the seam")

        // The platform completed the pairing before the caller gave up, so the finally's refresh must still see it.
        adapter.bonded = listOf(BondedDeviceInfo("xAA:BB:CC:DD:EE:FF", "target"))
        bonding.cancel()
        advanceUntilIdle()

        assertTrue(bonding.isCancelled, "the bond call still ends cancelled")
        assertEquals(
            listOf("xAA:BB:CC:DD:EE:FF"),
            repository.state.value.bondedDevices.map { it.address },
            "the cancelled bond's finally refreshes the bonded cache",
        )
    }

    @Test
    fun `the watch's registration read catches a change made after construction`() = runTest(testDispatcher) {
        val adapter = FakeAdapterAccess().apply { enabledState = true }
        val repository = repository(adapter)
        val readings = mutableListOf<AdapterAvailability>()
        backgroundScope.launch(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
            repository.adapterAvailability.collect { readings += it }
        }

        // The adapter turns off after the constructor read but before the watch registers.
        adapter.enabledState = false
        runCurrent()

        assertFalse(repository.state.value.enabled, "a change before registration is published")
        assertEquals(
            listOf(AdapterAvailability(enabled = false, sequence = 1L)),
            readings,
            "the registration read reports the adapter as it is now",
        )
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
