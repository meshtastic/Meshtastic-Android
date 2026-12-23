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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.meshtastic.core.common.state.RadioOperation
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.MeshActivity
import org.meshtastic.core.network.repository.SerialDevicePresence
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.TransportDisconnectReason
import org.meshtastic.core.repository.runInSession
import org.meshtastic.core.testing.ble.FakeBluetoothRepository
import org.meshtastic.core.testing.lifecycle.TestLifecycleOwner
import org.meshtastic.core.testing.network.FakeNetworkRepository
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeRadioPrefs
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.Data
import org.meshtastic.proto.LockdownAuth
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.ConfigPhase
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.MeshtasticException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What [SharedRadioInterfaceService] still owns once the SDK client reconnects: the link, sessions and nudges. */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedRadioInterfaceServiceTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val dispatchers = CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher)

    private lateinit var lifecycleOwner: TestLifecycleOwner
    private val bluetoothRepository = FakeBluetoothRepository()
    private val network = FakeNetworkRepository()
    private val serialDeviceKeys = MutableStateFlow<Set<String>>(emptySet())
    private val radioPrefs = FakeRadioPrefs()
    private val radioOperationLock = RadioOperationLock()
    private val serviceRepository = FakeServiceRepository()
    private val links = FakeLinks()
    private val services = mutableListOf<SharedRadioInterfaceService>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        lifecycleOwner = TestLifecycleOwner()
        bluetoothRepository.setBluetoothEnabled(true)
    }

    @AfterTest
    fun tearDown() {
        runTest(testDispatcher) { services.forEach { it.disconnect() } }
        lifecycleOwner.destroy()
        Dispatchers.resetMain()
    }

    private fun service(address: String? = BLE, prefs: RadioPrefs = radioPrefs): SharedRadioInterfaceService {
        val analytics = FakePlatformAnalytics()
        if (prefs === radioPrefs) radioPrefs.setDevAddr(address)
        return SharedRadioInterfaceService(
            dispatchers = dispatchers,
            bluetoothRepository = bluetoothRepository,
            environment =
            LinkEnvironmentObserver(
                bluetoothRepository = bluetoothRepository,
                networkRepository = network,
                serialDevicePresence =
                object : SerialDevicePresence {
                    override val deviceKeys: StateFlow<Set<String>> = serialDeviceKeys
                },
                radioOperationLock = radioOperationLock,
                processLifecycle = lifecycleOwner.lifecycle,
            ),
            processLifecycle = lifecycleOwner.lifecycle,
            radioPrefs = prefs,
            links = links,
            analytics = analytics,
            radioOperationLock = radioOperationLock,
            serviceStateWriter = serviceRepository,
        )
            .also(services::add)
    }

    /** Connects [address] and admits its first session, as the pipeline does when the SDK session starts. */
    private fun connectedService(address: String = BLE): Pair<SharedRadioInterfaceService, FakeLink> {
        val service = service(address)
        service.connect()
        val link = links.opened.last()
        assertNotNull(link.host.openSession())
        return service to link
    }

    @Test
    fun `radio session diagnostic redacts its address`() {
        val diagnostic = ActiveRadioSession(generation = 7L, address = BLE).toString()

        assertFalse(BLE in diagnostic)
        assertTrue("generation=7" in diagnostic)
        assertTrue("address=..." in diagnostic)
    }

    @Test
    fun `connect opens one link for the selected radio and starts its client`() = runTest(testDispatcher) {
        val service = service()

        service.connect()
        val link = links.opened.single()
        val retries = link.retries
        service.connect()

        assertEquals(1, links.opened.size)
        assertEquals(BLE, link.address)
        assertEquals(1, link.connects, "a second connect hurries the running client instead of opening another")
        assertEquals(retries + 1, link.retries)
    }

    @Test
    fun `an address the platform refuses opens nothing`() = runTest(testDispatcher) {
        // Deliberate no-op: a saved BLE address on hardware without Bluetooth is refused before a transport exists,
        // so nothing opens and the state stays Disconnected, not a transport Failed.
        links.refused += BLE
        val service = service()

        service.connect()
        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        assertTrue(links.opened.isEmpty())
        assertNull(service.activeSession.value)
        assertIs<ConnectionState.Disconnected>(serviceRepository.connectionState.value)
        assertEquals(BLE, radioPrefs.devAddr.value, "the saved address is kept, not cleared")
    }

    @Test
    fun `the client's states are published but Connected is left to the snapshot install`() = runTest(testDispatcher) {
        val (service, link) = connectedService()
        val session = assertNotNull(service.activeSession.value)
        val configuring = ConnectionState.Configuring(ConfigPhase.Stage2, 1f)

        link.connection.value = ConnectionState.Configuring(ConfigPhase.Stage2, 0.5f)
        assertEquals(ConnectionState.Configuring(ConfigPhase.Stage2, 0.5f), serviceRepository.connectionState.value)

        link.connection.value = ConnectionState.Connected
        assertEquals(
            configuring,
            serviceRepository.connectionState.value,
            "the app is connected only once the session's snapshot is installed",
        )

        link.host.onSnapshotInstalled(session)
        assertEquals(ConnectionState.Connected, serviceRepository.connectionState.value)

        val drop = ConnectionState.Reconnecting(MeshtasticException.Transport("lost"), attempt = 1)
        link.connection.value = drop
        assertEquals(drop, serviceRepository.connectionState.value)
    }

    @Test
    fun `a drop that lands after the install published Connected wins once its session closes`() =
        runTest(testDispatcher) {
            val (service, link) = connectedService()
            val session = assertNotNull(service.activeSession.value)
            val drop = ConnectionState.Reconnecting(MeshtasticException.Transport("lost"), attempt = 1)

            link.connection.value = ConnectionState.Connected
            link.host.onSnapshotInstalled(session)
            link.connection.value = drop
            assertEquals(drop, serviceRepository.connectionState.value)

            link.host.closeSession(session)

            assertEquals(drop, serviceRepository.connectionState.value)
            assertNull(service.activeSession.value)
        }

    @Test
    fun `an install that completes after the link dropped never shows Connected`() = runTest(testDispatcher) {
        // Regression: a late install must not republish Connected over the drop that already ended the session.
        val (service, link) = connectedService()
        val session = assertNotNull(service.activeSession.value)
        val drop = ConnectionState.Reconnecting(MeshtasticException.Transport("lost"), attempt = 1)

        link.connection.value = ConnectionState.Connected
        link.connection.value = drop
        link.host.onSnapshotInstalled(session)

        assertEquals(drop, serviceRepository.connectionState.value)
    }

    @Test
    fun `a session closed before its first install never shows Connected`() = runTest(testDispatcher) {
        // Regression: with no session and no installed generation, null == null published Connected with no
        // snapshot.
        val (service, link) = connectedService()
        val session = assertNotNull(service.activeSession.value)

        link.connection.value = ConnectionState.Connected
        link.host.closeSession(session)

        assertEquals(ConnectionState.Configuring(ConfigPhase.Stage2, 1f), serviceRepository.connectionState.value)
    }

    @Test
    fun `Connected after a reconnect needs that session's own install`() = runTest(testDispatcher) {
        // Regression: reusing the previous session's installed generation would show Connected before the reload.
        val (service, link) = connectedService()
        val first = assertNotNull(service.activeSession.value)
        link.connection.value = ConnectionState.Connected
        link.host.onSnapshotInstalled(first)
        assertEquals(ConnectionState.Connected, serviceRepository.connectionState.value)

        link.host.closeSession(first)
        link.connection.value = ConnectionState.Reconnecting(MeshtasticException.Transport("lost"), attempt = 1)
        link.connection.value = ConnectionState.Connected
        val second = assertNotNull(link.host.openSession())

        assertEquals(ConnectionState.Configuring(ConfigPhase.Stage2, 1f), serviceRepository.connectionState.value)
        link.host.onSnapshotInstalled(second)
        assertEquals(ConnectionState.Connected, serviceRepository.connectionState.value)
    }

    private suspend fun TestScope.handshakenService(): Pair<SharedRadioInterfaceService, RadioSessionContext> {
        links.handshakeScope = backgroundScope
        val (service, link) = connectedService()
        link.client.connect()
        runCurrent()
        link.client.connection.first { it is ConnectionState.Connected }
        return service to assertNotNull(service.activeSession.value)
    }

    // The outbound-packet tap pulses Send for the queued packets; the service pulses only what the tap never sees.
    @Test
    fun `lockdown pulses send exactly once`() = runTest(testDispatcher) {
        val (service, session) = handshakenService()
        val seen = mutableListOf<MeshActivity>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { service.meshActivity.collect { seen += it } }

        assertTrue(service.tryLockdown(session, LockdownAuth.Builder().build()))
        runCurrent()
        yield() // the unconfined collector resumes only once this test body suspends

        assertEquals(listOf<MeshActivity>(MeshActivity.Send), seen)
    }

    @Test
    fun `a paced send leaves the pulse to the outbound packet tap`() = runTest(testDispatcher) {
        val (service, session) = handshakenService()
        val seen = mutableListOf<MeshActivity>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { service.meshActivity.collect { seen += it } }
        val text =
            MeshPacket.Builder()
                .also {
                    it.to = 2
                    it.decoded = Data.Builder().also { d -> d.portnum = PortNum.TEXT_MESSAGE_APP }.build()
                }
                .build()

        assertNotNull(service.sendPaced(session, text))
        runCurrent()
        yield()

        assertEquals(emptyList(), seen)
    }

    @Test
    fun `disconnect drains the session then disconnects and releases the link`() = runTest(testDispatcher) {
        val (service, link) = connectedService()
        val session = assertNotNull(service.activeSession.value)
        val release = CompletableDeferred<Unit>()
        var workFinished = false
        var sessionWasCurrent = false
        val work =
            assertNotNull(service.sessionScope(session)).launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    release.await()
                    workFinished = true
                    sessionWasCurrent = service.activeSession.value == session
                }
            }

        val disconnect = launch { service.disconnect() }
        assertFalse(disconnect.isCompleted, "disconnect waits for the session work")
        assertEquals(0, link.disconnects, "the client stays up until the session's work has drained")
        assertFalse(service.isSessionActive(session), "teardown rejects new work at once")

        release.complete(Unit)
        work.join()
        disconnect.join()

        assertTrue(workFinished, "the drain waits for the session work to run to its end, not cancel it")
        assertTrue(sessionWasCurrent, "the session stays published until the work returns")
        assertEquals(1, link.disconnects)
        assertTrue(link.closed)
        assertNull(service.activeSession.value)
        assertEquals(ConnectionState.Disconnected, serviceRepository.connectionState.value)
    }

    @Test
    fun `work requested while teardown drains is rejected and never runs`() = runTest(testDispatcher) {
        // Regression: admission still open during the drain would let new work start under a closing session.
        val (service, _) = connectedService()
        val session = assertNotNull(service.activeSession.value)
        val release = CompletableDeferred<Unit>()
        val work = holdSessionWork(service, session, release)
        val disconnect = launch { service.disconnect() }
        var ran = false

        assertNull(service.sessionScope(session))
        assertFalse(service.runInSession(session) { ran = true })
        assertFalse(ran)

        release.complete(Unit)
        work.join()
        disconnect.join()
    }

    @Test
    fun `the next session cannot be admitted while the previous session's work is still running`() =
        runTest(testDispatcher) {
            // Regression: opening session N+1 mid-write for session N breaks the database-atomicity contract.
            val (service, link) = connectedService()
            val session = assertNotNull(service.activeSession.value)
            val release = CompletableDeferred<Unit>()
            val work = holdSessionWork(service, session, release)
            val close = launch { link.host.closeSession(session) }

            assertFailsWith<IllegalStateException> { link.host.openSession() }

            release.complete(Unit)
            close.join()
            work.join()

            assertEquals(session.generation + 1, link.host.openSession()?.generation)
        }

    private fun holdSessionWork(
        service: SharedRadioInterfaceService,
        session: RadioSessionContext,
        release: CompletableDeferred<Unit>,
    ): Job = assertNotNull(service.sessionScope(session)).launch(start = CoroutineStart.UNDISPATCHED) {
        withContext(NonCancellable) { release.await() }
    }

    @Test
    fun `a link that is no longer selected admits no session`() = runTest(testDispatcher) {
        val (service, first) = connectedService()
        val firstSession = assertNotNull(service.activeSession.value)

        service.setDeviceAddress(TCP)

        val second = links.opened.last()
        assertEquals(TCP, second.address)
        assertNull(first.host.openSession(), "the old link's pipeline must not open a session on the new radio")
        val secondSession = assertNotNull(second.host.openSession())
        assertTrue(secondSession.generation > firstSession.generation)
        assertSame(second.client, service.clientForSession(secondSession))
        assertNull(service.clientForSession(firstSession))
    }

    @Test
    fun `Bluetooth or the network or the selected USB device coming back hurries the client`() =
        runTest(testDispatcher) {
            val service = service(SERIAL)
            service.connect()
            val link = links.opened.single()
            val before = link.retries

            bluetoothRepository.setBluetoothEnabled(false)
            bluetoothRepository.setBluetoothEnabled(true)
            network.networkAvailable.value = false
            network.networkAvailable.value = true
            serialDeviceKeys.value = setOf("other")
            serialDeviceKeys.value = setOf("other", SERIAL.drop(1))

            assertEquals(before + 3, link.retries)
        }

    @Test
    fun `connect holds the link while Bluetooth is off and opens it once the adapter is on`() =
        runTest(testDispatcher) {
            bluetoothRepository.setBluetoothEnabled(false)

            service().connect()

            assertTrue(links.opened.isEmpty())
            assertIs<ConnectionState.Disconnected>(serviceRepository.connectionState.value)

            bluetoothRepository.setBluetoothEnabled(true)

            assertEquals(1, links.opened.single().connects)
        }

    @Test
    fun `a connect holds while the adapter is off even if the published state says enabled`() =
        runTest(testDispatcher) {
            // The adapter went off while its cached state stayed enabled; the direct read decides the hold.
            bluetoothRepository.setAdapterEnabled(false)

            service().connect()

            assertTrue(
                links.opened.isEmpty(),
                "an adapter that is off is not opened when the cached state still says on",
            )
            assertIs<ConnectionState.Disconnected>(serviceRepository.connectionState.value)

            bluetoothRepository.setAdapterEnabled(true)

            assertEquals(1, links.opened.single().connects)
        }

    @Test
    fun `a connect held on a stale disabled state opens when the adapter reports enabled`() = runTest(testDispatcher) {
        bluetoothRepository.setBluetoothEnabled(false)
        val service = service()

        service.connect()
        assertTrue(links.opened.isEmpty())
        assertIs<ConnectionState.Disconnected>(serviceRepository.connectionState.value)

        // The adapter reports on while the published state stays disabled, as when an off/on pair was conflated.
        bluetoothRepository.setAdapterEnabled(true)

        assertEquals(1, links.opened.single().connects)
    }

    @Test
    fun `a link that is not Bluetooth opens while the adapter is off`() = runTest(testDispatcher) {
        // Regression guard: the adapter hold applies only to Bluetooth addresses.
        bluetoothRepository.setBluetoothEnabled(false)

        service(TCP).connect()

        assertEquals(1, links.opened.single().connects)
    }

    @Test
    fun `Bluetooth coming back starts over a client parked in a fresh connect`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val parked = links.opened.single()
        parked.retryEndsBackoff = false

        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        assertTrue(parked.closed)
        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().connects)
    }

    @Test
    fun `Bluetooth coming back leaves a link that is not Bluetooth alone`() = runTest(testDispatcher) {
        // Regression guard: Bluetooth restoration does not replace a link on another transport.
        val service = service(TCP)
        service.connect()
        val link = links.opened.single()
        link.retryEndsBackoff = false
        // The network observer's first read also nudges the client, so count from here.
        val before = link.retries

        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        assertFalse(link.closed)
        assertEquals(1, links.opened.size)
        assertEquals(before + 1, link.retries)
    }

    @Test
    fun `connecting with Bluetooth already on opens one link`() = runTest(testDispatcher) {
        // The observer's first read of an enabled adapter is not a return from off; it starts nothing over. The
        // network watch's first read would nudge the client, so keep the network unavailable here.
        links.retryEndsBackoff = false
        network.networkAvailable.value = false

        service().connect()

        assertEquals(1, links.opened.size)
        assertEquals(0, links.opened.single().retries, "the first read does not end a backoff")
    }

    @Test
    fun `connect replaces a client that stopped trying`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val failed = links.opened.single()
        failed.connection.value = ConnectionState.Failed(MeshtasticException.Transport("refused"))

        service.connect()

        assertTrue(failed.closed)
        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().connects)
    }

    @Test
    fun `a link whose snapshot was not installed closes and leaves the connection failed`() = runTest(testDispatcher) {
        // Regression: a failed install left the client connected and the app short of Connected with no way on.
        val (service, link) = connectedService(TCP)
        val errors = mutableListOf<String>()
        backgroundScope.launch { service.connectionError.collect { errors += it } }
        link.connection.value = ConnectionState.Connected

        link.host.onSnapshotInstallFailed(assertNotNull(service.activeSession.value))

        assertTrue(link.closed)
        assertNull(service.activeSession.value)
        val state = assertIs<ConnectionState.Failed>(serviceRepository.connectionState.value)
        assertIs<MeshtasticException.HandshakeTimeout>(state.cause)

        service.connect()
        assertEquals(2, links.opened.size, "Connect opens a fresh link")
        // Last: on wasmJs the string resource loads asynchronously, and work launched after it would be queued.
        assertEquals(listOf(connectionErrorText(TransportDisconnectReason.HandshakeRecoveryExhausted)), errors)
    }

    @Test
    fun `a selected radio whose link cannot open is failed until it is put away`() = runTest(testDispatcher) {
        // Regression: a link that could not be built left the card on Disconnected with nothing shown.
        links.unopenable += TCP
        val service = service(TCP)

        service.connect()

        assertTrue(links.opened.isEmpty())
        assertIs<ConnectionState.Failed>(serviceRepository.connectionState.value)

        service.disconnect()

        assertEquals(ConnectionState.Disconnected, serviceRepository.connectionState.value)
    }

    @Test
    fun `a connect held for the adapter clears a stale failed state`() = runTest(testDispatcher) {
        // A held connect is idle, not the failure the last attempt that never opened a link left behind.
        links.unopenable += BLE
        val service = service()

        service.connect()

        assertIs<ConnectionState.Failed>(serviceRepository.connectionState.value)
        links.unopenable.clear()

        bluetoothRepository.setBluetoothEnabled(false)
        service.connect()

        assertEquals(ConnectionState.Disconnected, serviceRepository.connectionState.value)

        bluetoothRepository.setBluetoothEnabled(true)
        assertEquals(1, links.opened.size, "the held connect opens once the adapter is back")
        assertEquals(1, links.opened.single().connects)
    }

    @Test
    fun `a callback stuck behind the supervisor's mutex still sees the adapter's next return`() =
        runTest(testDispatcher) {
            links.retryEndsBackoff = false
            val service = service()
            service.connect()
            val closed = links.opened.single()
            closed.disconnectGate = CompletableDeferred()

            // An operation taking the port waits on the client's disconnect, so the supervisor's mutex is held
            // while the callback chain parks behind it. A first off and on queue the restore there; a second one
            // races past while it waits and must still reach the service once the mutex lets it through.
            val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
            bluetoothRepository.setBluetoothEnabled(false)
            bluetoothRepository.setBluetoothEnabled(true)
            bluetoothRepository.setBluetoothEnabled(false)
            bluetoothRepository.setBluetoothEnabled(true)

            radioOperationLock.release(lease)
            closed.disconnectGate?.complete(Unit)

            assertTrue(closed.closed)
            assertEquals(
                2,
                links.opened.size,
                "a return opens the replacement; a later return observed the same closing link and leaves it alone",
            )
            assertEquals(1, links.opened.last().connects)
        }

    @Test
    fun `an unsupported Bluetooth transport is not parked by the adapter's hold`() = runTest(testDispatcher) {
        // Regression guard: the hold needs a platform that can report the adapter turning on. FakeLinks admits the
        // address regardless of support; real BaseRadioLinks refuses a saved BLE address during admission instead,
        // leaving nothing open and the state Disconnected (not Failed).
        bluetoothRepository.isSupported = false
        bluetoothRepository.setBluetoothEnabled(false)

        service().connect()

        assertEquals(
            1,
            links.opened.size,
            "a link admitted without Bluetooth support is not held for an adapter that never comes",
        )
    }

    @Test
    fun `a disconnect while the adapter holds the connect ends the hold`() = runTest(testDispatcher) {
        bluetoothRepository.setBluetoothEnabled(false)
        val service = service()
        service.connect()
        assertTrue(links.opened.isEmpty())

        service.disconnect()

        bluetoothRepository.setBluetoothEnabled(true)
        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)
        assertTrue(links.opened.isEmpty(), "a stopped radio is not restarted by the adapter's returns")
    }

    @Test
    fun `the adapter's return nudges a client that stayed connecting without restarting it`() =
        runTest(testDispatcher) {
            // Regression guard: only a stalled Bluetooth connect without a backoff to end is replaced.
            val (service, link) = connectedService()
            val before = link.retries

            bluetoothRepository.setBluetoothEnabled(false)
            bluetoothRepository.setBluetoothEnabled(true)

            assertFalse(link.closed)
            assertEquals(1, links.opened.size)
            assertEquals(before + 1, link.retries, "the return nudges; only a client stranded connecting restarts")
        }

    @Test
    fun `the adapter's return leaves a connected link alone without a backoff to end`() = runTest(testDispatcher) {
        // Regression guard: only a Connecting Bluetooth link without a backoff to end is replaced.
        val (service, link) = connectedService()
        link.connection.value = ConnectionState.Connected
        link.retryEndsBackoff = false
        val before = link.retries

        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        assertFalse(link.closed)
        assertEquals(1, links.opened.size)
        assertEquals(before + 1, link.retries)
    }

    @Test
    fun `a connect held by maintenance clears a stale failed state`() = runTest(testDispatcher) {
        // A held connect is idle; neither the hold's own branch nor the environment observer leaves Failed showing.
        links.unopenable += TCP
        val service = service(TCP)

        service.connect()

        assertIs<ConnectionState.Failed>(serviceRepository.connectionState.value)
        links.unopenable.clear()

        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
        assertEquals(ConnectionState.Disconnected, serviceRepository.connectionState.value)

        service.connect()

        assertEquals(ConnectionState.Disconnected, serviceRepository.connectionState.value)
        assertTrue(links.opened.isEmpty(), "nothing opens while the port is held")

        radioOperationLock.release(lease)
        assertEquals(1, links.opened.size)
        assertEquals(1, links.opened.single().connects)
    }

    @Test
    fun `a firmware-maintenance operation closes the link and its end reopens it`() = runTest(testDispatcher) {
        val service = service(SERIAL)
        service.connect()
        val first = links.opened.single()

        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
        assertTrue(first.closed, "the maintenance flow owns the port")
        service.connect()
        assertEquals(1, links.opened.size, "nothing reopens the link while the port is held")

        radioOperationLock.release(lease)
        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().connects)
    }

    @Test
    fun `a GATT refresh request reaches the next Bluetooth link and a disconnect drops it`() = runTest(testDispatcher) {
        val service = service()
        // A firmware update deselects the radio, asks for the refresh, then selects the radio again.
        service.setDeviceAddress(null)
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        service.setDeviceAddress(BLE)
        assertEquals(1, links.opened.last().gattRefreshes)
        service.setDeviceAddress(TCP)
        service.setDeviceAddress(BLE)
        assertEquals(0, links.opened.last().gattRefreshes, "one request refreshes one link")

        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, links.opened.last().gattRefreshes, "the open Bluetooth link takes it at once")

        service.setDeviceAddress(null)
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        service.disconnect()
        service.setDeviceAddress(BLE)
        assertEquals(0, links.opened.last().gattRefreshes, "a disconnect drops a pending request")
    }

    @Test
    fun `a GATT refresh request carries through parked replacements to the link that connects`() =
        runTest(testDispatcher) {
            links.retryEndsBackoff = false
            val service = service()
            service.connect()
            val parked = links.opened.single()
            assertEquals(0, parked.gattRefreshes)

            // The firmware asks while the radio's link is parked in its first connecting.
            service.requestGattCacheInvalidationOnNextConnect(BLE)
            assertEquals(1, parked.gattRefreshes, "the open link takes the request at once")

            bluetoothRepository.setBluetoothEnabled(false)
            bluetoothRepository.setBluetoothEnabled(true)

            assertTrue(parked.closed)
            assertEquals(2, links.opened.size)
            assertEquals(1, links.opened.last().gattRefreshes, "the request carries to the link that replaces it")

            bluetoothRepository.setBluetoothEnabled(false)
            bluetoothRepository.setBluetoothEnabled(true)

            assertEquals(3, links.opened.size)
            assertEquals(
                0,
                links.opened.last().gattRefreshes,
                "one request refreshes one link, never a second transfer",
            )
        }

    @Test
    fun `a GATT refresh request stops after its link connects`() = runTest(testDispatcher) {
        val service = service()
        service.setDeviceAddress(null)
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        service.setDeviceAddress(BLE)

        val connected = links.opened.single()
        assertEquals(1, connected.gattRefreshes)
        connected.connection.value = ConnectionState.Connected
        connected.connection.value = ConnectionState.Failed(MeshtasticException.Transport("refused"))

        service.connect()

        assertTrue(connected.closed)
        assertEquals(2, links.opened.size)
        assertEquals(0, links.opened.last().gattRefreshes, "the request does not outlive the connect it armed")
    }

    @Test
    fun `selecting another radio ends a request bound to the deselected one`() = runTest(testDispatcher) {
        val service = service(BLE)
        service.setDeviceAddress(null)
        service.requestGattCacheInvalidationOnNextConnect(BLE)

        service.setDeviceAddress(BLE_OTHER)

        assertEquals(0, links.opened.single().gattRefreshes, "another radio's link never takes the request")
        service.setDeviceAddress(BLE)
        assertEquals(0, links.opened.last().gattRefreshes, "the request ended with the deselected radio")
    }

    @Test
    fun `a stale admission from a replaced link never spends the re-armed request`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, first.gattRefreshes, "the open link takes the request at once")

        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
        assertTrue(first.closed, "the maintenance flow closes the link inside its first connecting")

        assertNull(first.host.openSession(), "the replaced link's pipeline admits no session")

        radioOperationLock.release(lease)
        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().gattRefreshes, "the re-armed request still reaches the replacement")
    }

    @Test
    fun `a session admitted on another radio never spends a request armed for the deselected one`() =
        runTest(testDispatcher) {
            val service = service(TCP)
            service.connect()
            val tcp = links.opened.single()

            // The firmware arms the request for the radio it deselected while the selected radio's session is still
            // to be admitted.
            service.requestGattCacheInvalidationOnNextConnect(BLE)
            assertNotNull(tcp.host.openSession())

            service.setDeviceAddress(BLE)

            assertEquals(1, links.opened.last().gattRefreshes, "the request still reaches the radio it was armed for")
        }

    @Test
    fun `a GATT refresh request overtaken by a deselect is dropped`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        link.disconnectGate = CompletableDeferred()

        val disconnecting = launch { service.disconnect() }
        val request =
            launch(start = CoroutineStart.UNDISPATCHED) {
                service.requestGattCacheInvalidationOnNextConnect(BLE)
            }
        service.setDeviceAddress(null)
        link.disconnectGate?.complete(Unit)
        disconnecting.join()
        request.join()
        runCurrent()

        service.setDeviceAddress(BLE)

        assertEquals(0, links.opened.last().gattRefreshes, "a request the deselect overtook is not stored")
    }

    @Test
    fun `a selection published while a GATT refresh is binding drops the stale request`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        first.onRefreshGattCache = { service.setDeviceAddress(TCP) }

        service.requestGattCacheInvalidationOnNextConnect(BLE)
        runCurrent()

        assertEquals(TCP, service.getDeviceAddress())
        assertEquals(2, links.opened.size, "the switch opens the other radio's link")
        service.setDeviceAddress(BLE)

        assertEquals(BLE, links.opened.last().address)
        assertEquals(
            0,
            links.opened.last().gattRefreshes,
            "a request the selection published over is not stored for a later Bluetooth link",
        )
    }

    @Test
    fun `a failure is shown once and a reconnect after a working connection says nothing`() = runTest(testDispatcher) {
        val service = service(TCP)
        val errors = mutableListOf<String>()
        backgroundScope.launch { service.connectionError.collect { errors += it } }
        service.connect()
        val link = links.opened.single()
        val refused = MeshtasticException.Transport("refused")
        link.reasons[refused] = TransportDisconnectReason.WebSocketConnectFailed

        link.connection.value = ConnectionState.Reconnecting(refused, attempt = 1)
        link.connection.value = ConnectionState.Reconnecting(refused, attempt = 2)
        link.connection.value = ConnectionState.Connected
        link.connection.value = ConnectionState.Reconnecting(refused, attempt = 1)
        link.connection.value =
            ConnectionState.Failed(MeshtasticException.FirmwareTooOld(required = 30, present = 20))

        assertEquals(
            listOf(
                connectionErrorText(TransportDisconnectReason.WebSocketConnectFailed),
                connectionErrorText(TransportDisconnectReason.FirmwareTooOld),
            ),
            errors,
        )
    }

    /** Persists like DataStore: a write lands only when the test commits it, in order. */
    private class DeferredRadioPrefs(saved: String?) : RadioPrefs {
        override val devAddr = MutableStateFlow(saved)
        override val devName = MutableStateFlow<String?>(null)

        override suspend fun awaitDevAddr(): String? = devAddr.value

        private val pending = ArrayDeque<String?>()

        override fun setDevAddr(address: String?) {
            pending.addLast(address)
        }

        override fun setDevName(name: String?) {
            devName.value = name
        }

        fun commitThrough(address: String) {
            do {
                val next = pending.removeFirst()
                devAddr.value = next
            } while (next != address)
        }
    }

    @Test
    fun `a late commit of an older selection does not rewind the selected address`() = runTest(testDispatcher) {
        val prefs = DeferredRadioPrefs(saved = "xAA:AA:AA:AA:AA:AA")
        val service = service(prefs = prefs)

        service.setDeviceAddress("xBB:BB:BB:BB:BB:BB")
        service.setDeviceAddress("xCC:CC:CC:CC:CC:CC")
        prefs.commitThrough("xBB:BB:BB:BB:BB:BB")

        assertEquals("xCC:CC:CC:CC:CC:CC", service.currentDeviceAddressFlow.value)
    }

    @Test
    fun `the saved address still reaches the flow when it loads after construction`() = runTest(testDispatcher) {
        val prefs = DeferredRadioPrefs(saved = null)
        val service = service(prefs = prefs)

        prefs.devAddr.value = "xAA:AA:AA:AA:AA:AA"

        assertEquals("xAA:AA:AA:AA:AA:AA", service.currentDeviceAddressFlow.value)
    }

    private companion object {
        const val BLE = "xAA:BB:CC:DD:EE:FF"

        /** A second Bluetooth radio, so a request bound to one can meet another radio's link. */
        const val BLE_OTHER = "xAA:BB:CC:DD:EE:11"
        const val TCP = "t192.0.2.1"
        const val SERIAL = "s1027:29987:0"
    }
}
