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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.meshtastic.core.ble.AdapterAvailability
import org.meshtastic.core.ble.BluetoothRepository
import org.meshtastic.core.common.state.RadioOperation
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.common.util.NO_DEVICE_SELECTED
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.MeshActivity
import org.meshtastic.core.network.repository.SerialDevicePresence
import org.meshtastic.core.repository.CarriedGattCacheRefresh
import org.meshtastic.core.repository.LinkAdmissionState
import org.meshtastic.core.repository.RadioLinks
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.TransportDisconnectReason
import org.meshtastic.core.repository.runInSession
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.bluetooth_scan_start_failed
import org.meshtastic.core.testing.ble.FakeBluetoothRepository
import org.meshtastic.core.testing.lifecycle.TestLifecycleOwner
import org.meshtastic.core.testing.network.FakeNetworkRepository
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeRadioPrefs
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.Data
import org.meshtastic.proto.LockdownAuth
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MqttClientProxyMessage
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.ConfigPhase
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.HandshakeProgress
import org.meshtastic.sdk.MeshtasticException
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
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
        try {
            runTest(testDispatcher) { services.forEach { it.disconnect() } }
        } finally {
            lifecycleOwner.destroy()
            Dispatchers.resetMain()
        }
    }

    private fun service(
        address: String? = BLE,
        prefs: RadioPrefs = radioPrefs,
        bluetooth: BluetoothRepository = bluetoothRepository,
        links: RadioLinks = this.links,
        dispatchers: CoroutineDispatchers = this.dispatchers,
    ): SharedRadioInterfaceService {
        val analytics = FakePlatformAnalytics()
        if (prefs === radioPrefs) radioPrefs.setDevAddr(address)
        return SharedRadioInterfaceService(
            dispatchers = dispatchers,
            bluetoothRepository = bluetooth,
            environment =
            LinkEnvironmentObserver(
                bluetoothRepository = bluetooth,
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
            .also { service ->
                if (address != null) service.completeLinkAdmission(address)
                services += service
            }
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
    fun `handshake progress follows the open link and ends with it`() = runTest(testDispatcher) {
        val (service, link) = connectedService()
        val seen = mutableListOf<HandshakeProgress?>()
        backgroundScope.launch { service.handshakeProgress.collect { seen += it } }
        val progress = HandshakeProgress(10, 17, 8, nodes = 47, expectedNodes = 120)

        link.handshakeProgress.value = progress
        service.disconnect()

        assertEquals(listOf(null, progress, null), seen)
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

    /**
     * Drives the client handshake from the background scope so this test coroutine never suspends. A suspension here
     * would leave the rest of the test body inside the unconfined event loop, where the replacement launch made by
     * [FakeLink.onSessionScopeActive] is deferred until after the call under test returns. The handshake's inter-stage
     * settle delays are virtual, so the scheduler steps past them without suspending the test.
     */
    private fun TestScope.handshakenService(): Pair<SharedRadioInterfaceService, RadioSessionContext> {
        links.handshakeScope = backgroundScope
        val (service, link) = connectedService()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { link.client.connect() }
        runCurrent()
        var settleSteps = 0
        while (link.client.connection.value !is ConnectionState.Connected && settleSteps < 10) {
            advanceTimeBy(100L)
            runCurrent()
            settleSteps++
        }
        assertEquals(ConnectionState.Connected, link.client.connection.value)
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

        service.completeLinkAdmission(TCP)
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
    fun `a session client lookup stays on its admitted link after a replacement`() = runTest(testDispatcher) {
        val (service, first) = connectedService()
        val session = assertNotNull(service.activeSession.value)
        first.onSessionScopeActive = {
            service.completeLinkAdmission(TCP)
            service.setDeviceAddress(TCP)
        }

        assertSame(first.client, service.clientForSession(session))
        assertEquals(2, links.opened.size, "the lookup replaced the selected link during the admission check")
        assertEquals(TCP, links.opened.last().address)
        assertTrue(first.closed)
    }

    @Test
    fun `an admitted session paces sends through its own link after a replacement`() = runTest(testDispatcher) {
        val (service, session) = handshakenService()
        val first = links.opened.single()
        first.onSessionScopeActive = {
            service.completeLinkAdmission(TCP)
            service.setDeviceAddress(TCP)
        }
        val packet =
            MeshPacket.Builder()
                .also {
                    it.to = 2
                    it.decoded = Data.Builder().also { data -> data.portnum = PortNum.TEXT_MESSAGE_APP }.build()
                }
                .build()
        val sentBefore = first.transport.outboundPackets().size

        assertNotNull(service.sendPaced(session, packet))
        assertEquals(2, links.opened.size, "the send replaced the selected link during the admission check")
        val second = links.opened.last()
        assertEquals(TCP, second.address)
        assertTrue(first.closed)
        runCurrent()
        yield()
        assertTrue(
            first.transport.outboundPackets().drop(sentBefore).any {
                it.decoded?.portnum == PortNum.TEXT_MESSAGE_APP
            },
            "the packet went out on the admitted link's client",
        )
        assertTrue(second.transport.outboundFrames().isEmpty(), "the replacement's client received nothing")
    }

    @Test
    fun `an admitted session lockdown stays on its admitted link after a replacement`() = runTest(testDispatcher) {
        val (service, session) = handshakenService()
        val first = links.opened.single()
        first.onSessionScopeActive = {
            service.completeLinkAdmission(TCP)
            service.setDeviceAddress(TCP)
        }
        val sentBefore = first.transport.outboundPackets().size

        assertTrue(service.tryLockdown(session, LockdownAuth.Builder().build()))
        assertEquals(2, links.opened.size, "the lockdown replaced the selected link during the admission check")
        val second = links.opened.last()
        assertEquals(TCP, second.address)
        assertTrue(first.closed)
        runCurrent()
        yield()
        assertTrue(
            first.transport.outboundPackets().drop(sentBefore).any {
                it.decoded?.portnum == PortNum.ADMIN_APP
            },
            "the lockdown went out on the admitted link's client",
        )
        assertTrue(second.transport.outboundFrames().isEmpty(), "the replacement's client received nothing")
    }

    @Test
    fun `an admitted null-session MQTT delivery stays on its admitted link after a replacement`() =
        runTest(testDispatcher) {
            val (service, _) = handshakenService()
            val first = links.opened.single()
            first.onSessionScopeActive = {
                service.completeLinkAdmission(TCP)
                service.setDeviceAddress(TCP)
            }
            val sentBefore = first.transport.outboundFrames().size

            assertTrue(service.deliverMqttProxy(MqttClientProxyMessage.Builder().build()))
            assertEquals(2, links.opened.size, "the delivery replaced the selected link during the admission check")
            val second = links.opened.last()
            assertEquals(TCP, second.address)
            assertTrue(first.closed)
            runCurrent()
            yield()
            assertTrue(
                first.transport.outboundFrames().size > sentBefore,
                "the delivery went out on the admitted link's client",
            )
            assertTrue(second.transport.outboundFrames().isEmpty(), "the replacement's client received nothing")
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
    fun `deselecting a stopped service keeps its stopped admission`() = runTest(testDispatcher) {
        val service = service()
        service.stopLinkAdmission()

        service.setDeviceAddress(null)

        assertEquals(LinkAdmissionState.Stopped, service.linkAdmission.value)
    }

    @Test
    fun `a begin cannot reopen a stopped admission`() = runTest(testDispatcher) {
        val service = service()
        service.stopLinkAdmission()

        service.beginLinkAdmission(BLE)

        assertEquals(LinkAdmissionState.Stopped, service.linkAdmission.value)
        assertFalse(serviceRepository.connectPending.value)
    }

    @Test
    fun `an explicit switch claims admission unless the service is stopped`() = runTest(testDispatcher) {
        val service = service()
        service.beginLinkAdmission(BLE)

        assertEquals(LinkAdmissionState.Pending(BLE), service.claimLinkAdmission(LinkAdmissionState.Ready(TCP)))
        assertEquals(LinkAdmissionState.Ready(TCP), service.linkAdmission.value)
        assertFalse(
            service.transitionLinkAdmission(LinkAdmissionState.Pending(BLE), LinkAdmissionState.Ready(BLE)),
            "a stale startup completion cannot overwrite the switch admission",
        )
        assertEquals(LinkAdmissionState.Ready(TCP), service.linkAdmission.value)

        service.stopLinkAdmission()
        assertNull(service.claimLinkAdmission(LinkAdmissionState.Ready(BLE)))
        assertEquals(LinkAdmissionState.Stopped, service.linkAdmission.value)
    }

    @Test
    fun `a superseded startup completion cannot win the admission CAS`() = runTest(testDispatcher) {
        val service = service(BLE)
        assertTrue(service.claimStartupAdmission(BLE, startupGeneration = 1))
        assertTrue(service.claimStartupAdmission(BLE, startupGeneration = 2))

        assertFalse(
            service.transitionLinkAdmission(LinkAdmissionState.Pending(BLE, 1), LinkAdmissionState.Ready(BLE)),
            "a replacement startup's identical-address claim must not be completed by the superseded startup",
        )
        assertFalse(
            service.transitionLinkAdmission(LinkAdmissionState.Pending(BLE, 1), LinkAdmissionState.Failed(BLE)),
            "a replacement startup's claim must not be failed by the superseded startup either",
        )
        assertEquals(LinkAdmissionState.Pending(BLE, 2), service.linkAdmission.value)

        assertTrue(
            service.transitionLinkAdmission(LinkAdmissionState.Pending(BLE, 2), LinkAdmissionState.Ready(BLE)),
        )
    }

    @Test
    fun `a superseded startup cannot claim after its replacement installed`() = runTest(testDispatcher) {
        val service = service(BLE)
        val superseded = CoroutineScope(Job())
        val replacement = CoroutineScope(Job())
        var liveOwner: CoroutineScope? = superseded

        assertTrue(service.installStartupScope(superseded) { liveOwner === superseded })
        assertTrue(service.claimStartupAdmission(BLE, 1, superseded))
        assertEquals(LinkAdmissionState.Pending(BLE, 1), service.linkAdmission.value)

        service.stopLinkAdmission()
        liveOwner = replacement
        assertTrue(service.installStartupScope(replacement) { liveOwner === replacement })
        assertTrue(service.claimStartupAdmission(BLE, 2, replacement))

        assertFalse(
            service.claimStartupAdmission(BLE, 1, superseded),
            "a superseded startup must not claim over the replacement's claim",
        )
        assertEquals(LinkAdmissionState.Pending(BLE, 2), service.linkAdmission.value)

        assertTrue(
            service.transitionLinkAdmission(LinkAdmissionState.Pending(BLE, 2), LinkAdmissionState.Ready(BLE)),
        )
        superseded.cancel()
        replacement.cancel()
    }

    @Test
    fun `a stale install after its replacement installed is refused`() = runTest(testDispatcher) {
        val service = service(BLE)
        val superseded = CoroutineScope(Job())
        val replacement = CoroutineScope(Job())
        var liveOwner: CoroutineScope? = superseded

        assertTrue(service.installStartupScope(superseded) { liveOwner === superseded })
        assertTrue(service.claimStartupAdmission(BLE, 1, superseded))

        // The replacement takes the live-owner slot before the superseded launch resumes inside
        // installStartupScope.
        liveOwner = replacement
        assertFalse(
            service.installStartupScope(superseded) { liveOwner === superseded },
            "a superseded startup must not install over the replacement",
        )
        assertTrue(service.installStartupScope(replacement) { liveOwner === replacement })
        assertTrue(service.claimStartupAdmission(BLE, 2, replacement))

        // The refused install left no claim ownership behind: the superseded scope still cannot claim, and the
        // replacement's claim completes normally.
        assertFalse(service.claimStartupAdmission(BLE, 1, superseded))
        assertEquals(LinkAdmissionState.Pending(BLE, 2), service.linkAdmission.value)
        assertTrue(
            service.transitionLinkAdmission(LinkAdmissionState.Pending(BLE, 2), LinkAdmissionState.Ready(BLE)),
        )
        superseded.cancel()
        replacement.cancel()
    }

    @Test
    fun `a stale install after a stop is refused`() = runTest(testDispatcher) {
        val service = service(BLE)
        val superseded = CoroutineScope(Job())
        var liveOwner: CoroutineScope? = superseded

        assertTrue(service.installStartupScope(superseded) { liveOwner === superseded })

        service.stopLinkAdmission()
        liveOwner = null

        assertFalse(
            service.installStartupScope(superseded) { liveOwner === superseded },
            "a stop must end the superseded startup's install",
        )
        assertEquals(LinkAdmissionState.Stopped, service.linkAdmission.value)
        assertFalse(service.claimStartupAdmission(BLE, 1, superseded))
        superseded.cancel()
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
    fun `an admission change that closes admission drops a held connect at once`() = runTest(testDispatcher) {
        bluetoothRepository.setBluetoothEnabled(false)
        val service = service()

        service.connect()
        assertTrue(serviceRepository.connectPending.value, "the adapter's hold is showing")

        // Preparation fails with no link section running afterwards; the hold cannot outlive its ready admission.
        service.failLinkAdmission(BLE)

        assertFalse(
            serviceRepository.connectPending.value,
            "an admission that cannot carry the hold stops reporting it",
        )
    }

    @Test
    fun `claiming admission for another radio drops the previous radio's hold`() = runTest(testDispatcher) {
        bluetoothRepository.setBluetoothEnabled(false)
        val service = service()

        service.connect()
        assertTrue(serviceRepository.connectPending.value, "the adapter's hold is showing")

        // A device switch claims the new radio's admission before its selection is published.
        service.claimLinkAdmission(LinkAdmissionState.Ready(BLE_OTHER))

        assertFalse(
            serviceRepository.connectPending.value,
            "the previous radio's hold does not carry to the claimed radio",
        )
    }

    @Test
    fun `admission reopening for the held radio re-arms its hold`() = runTest(testDispatcher) {
        bluetoothRepository.setBluetoothEnabled(false)
        val service = service()

        service.connect()
        assertTrue(serviceRepository.connectPending.value, "the adapter's hold is showing")

        service.beginLinkAdmission(BLE)
        assertFalse(serviceRepository.connectPending.value, "preparation in progress is not a hold")

        service.completeLinkAdmission(BLE)
        assertTrue(
            serviceRepository.connectPending.value,
            "the connect intent survives preparation and its hold is showing again",
        )
    }

    @Test
    fun `a connect held by transport suppression reports it will resume on its own`() = runTest(testDispatcher) {
        val service = service(SERIAL)
        service.connect()
        val link = links.opened.single()

        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)

        assertTrue(link.closed, "the maintenance flow owns the port")
        assertIs<ConnectionState.Disconnected>(serviceRepository.connectionState.value)
        assertTrue(serviceRepository.connectPending.value)

        radioOperationLock.release(lease)

        assertEquals(2, links.opened.size)
        assertFalse(serviceRepository.connectPending.value, "the hold ends once the link opens")
    }

    @Test
    fun `a connect cancelled while maintenance owns the port stays cancelled when it ends`() = runTest(testDispatcher) {
        val service = service(SERIAL)
        service.connect()
        links.opened.single()

        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
        runCurrent()

        assertTrue(serviceRepository.connectPending.value, "the maintenance's hold is showing")

        service.disconnect()

        assertFalse(serviceRepository.connectPending.value, "the card's Stop Connecting cancels the held connect")

        radioOperationLock.release(lease)
        runCurrent()

        assertEquals(1, links.opened.size, "a cancelled hold does not reopen when the maintenance ends")
        assertFalse(serviceRepository.connectPending.value)
    }

    @Test
    fun `a stop clears the pending connect so the adapter's return opens nothing`() = runTest(testDispatcher) {
        bluetoothRepository.setBluetoothEnabled(false)

        val service = service()
        service.connect()
        assertTrue(serviceRepository.connectPending.value)

        service.disconnect()

        assertFalse(serviceRepository.connectPending.value)

        bluetoothRepository.setBluetoothEnabled(true)

        assertTrue(links.opened.isEmpty(), "a stopped connect stays stopped when the adapter returns")
    }

    @Test
    fun `a connect that opens at once is never reported as held`() = runTest(testDispatcher) {
        val service = service()
        service.connect()

        assertEquals(1, links.opened.single().connects)
        assertFalse(serviceRepository.connectPending.value, "the open-at-once connect is not held")

        // Pair the immediate open with a held reconnect so the pending report is exercised in the same scenario.
        service.disconnect()
        bluetoothRepository.setBluetoothEnabled(false)
        service.connect()
        assertEquals(1, links.opened.size, "the held connect opens no link")
        assertIs<ConnectionState.Disconnected>(serviceRepository.connectionState.value)
        assertTrue(serviceRepository.connectPending.value, "the adapter's hold is showing")

        bluetoothRepository.setBluetoothEnabled(true)

        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().connects)
        assertFalse(serviceRepository.connectPending.value, "the hold ends once the link opens")
    }

    @Test
    fun `a failed attempt is not reported as held`() = runTest(testDispatcher) {
        links.unopenable += BLE
        bluetoothRepository.setBluetoothEnabled(false)
        val service = service()

        service.connect()
        assertTrue(links.opened.isEmpty())
        assertTrue(serviceRepository.connectPending.value, "the adapter's hold is showing")

        bluetoothRepository.setBluetoothEnabled(true)

        assertIs<ConnectionState.Failed>(serviceRepository.connectionState.value)
        assertTrue(links.opened.isEmpty(), "the unopenable attempt opened no link")
        assertFalse(serviceRepository.connectPending.value, "the failed attempt clears the hold")
    }

    @Test
    fun `a stopped service clears a held connect flag`() = runTest(testDispatcher) {
        bluetoothRepository.setBluetoothEnabled(false)
        val service = service()
        service.connect()
        assertTrue(serviceRepository.connectPending.value)

        service.stopLinkAdmission()

        assertIs<LinkAdmissionState.Stopped>(service.linkAdmission.value)
        assertFalse(serviceRepository.connectPending.value)

        bluetoothRepository.setBluetoothEnabled(true)

        assertTrue(
            links.opened.isEmpty(),
            "a stopped service does not open a held connect when the adapter returns",
        )
        assertFalse(serviceRepository.connectPending.value)
    }

    @Test
    fun `a link section that exits under maintenance reports the held connect`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        link.disconnectGate = CompletableDeferred()

        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
        runCurrent()
        link.disconnectGate?.complete(Unit)
        runCurrent()

        assertTrue(
            serviceRepository.connectPending.value,
            "the section exit reports the hold while maintenance owns the port",
        )

        radioOperationLock.release(lease)
        runCurrent()

        assertEquals(2, links.opened.size)
        assertFalse(serviceRepository.connectPending.value)
    }

    @Test
    fun `a stop during an in-flight link section clears the pending report`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        link.disconnectGate = CompletableDeferred()

        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
        runCurrent()
        service.stopLinkAdmission()
        link.disconnectGate?.complete(Unit)
        runCurrent()

        // The section publishes at its exit while the stop has already landed and the operation still owns the
        // port. Without the stop that exit reports the hold; the report's admission read keeps it from re-arming
        // it.
        assertIs<LinkAdmissionState.Stopped>(service.linkAdmission.value)
        assertFalse(serviceRepository.connectPending.value, "the delayed section exit does not re-arm the hold")
        assertEquals(1, links.opened.size, "the stopped service opens no replacement")

        radioOperationLock.release(lease)
        runCurrent()

        assertEquals(LinkAdmissionState.Stopped, service.linkAdmission.value)
        assertFalse(serviceRepository.connectPending.value)
        assertEquals(1, links.opened.size, "the stopped service stays stopped when maintenance ends")
    }

    @Test
    fun `a queued adapter loss after the live return leaves the failed state unheld`() = runTest(testDispatcher) {
        val gated = GatedDispatcher()
        Dispatchers.setMain(gated)
        try {
            val base = FakeBluetoothRepository().apply { setBluetoothEnabled(true) }
            val delayed = BufferedAvailabilityBluetoothRepository(base)
            val connectionStates = mutableListOf<ConnectionState>()
            val pendingReports = mutableListOf<Boolean>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                serviceRepository.connectionState.collect { connectionStates += it }
            }
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                serviceRepository.connectPending.collect { pendingReports += it }
            }
            links.unopenable += BLE
            val service = service(bluetooth = delayed)
            service.connect()

            assertIs<ConnectionState.Failed>(serviceRepository.connectionState.value)
            assertTrue(links.opened.isEmpty())
            assertFalse(serviceRepository.connectPending.value)
            val failedCount = connectionStates.size

            // Hold the observer's launched loss while the adapter turns off and comes back live. The
            // queued loss section re-reads the live adapter when it runs, so the delayed off is stale.
            gated.hold = true
            delayed.queue(false)
            delayed.deliver()
            gated.resumeOne()

            assertEquals(1, gated.queuedTasks, "the loss callback enqueues its link section")
            delayed.setLiveEnabled(true)
            val readsBeforeLoss = base.adapterEnabledReads
            gated.resumeOne()
            val readsAfterLoss = base.adapterEnabledReads
            gated.hold = false
            gated.drain()

            assertEquals(
                readsBeforeLoss + 2,
                readsAfterLoss,
                "the queued loss re-read the live adapter in its section and its exit report",
            )
            assertIs<ConnectionState.Failed>(
                serviceRepository.connectionState.value,
                "the live return leaves the failed state in place",
            )
            assertFalse(
                serviceRepository.connectPending.value,
                "the returned adapter publishes no held report while the failure stands",
            )
            assertTrue(
                connectionStates.drop(failedCount).none { it is ConnectionState.Disconnected },
                "the queued loss never publishes a transient Disconnected",
            )
            assertTrue(pendingReports.none { it }, "the returned adapter never reports a held connect")

            links.unopenable.clear()
            delayed.queue(true)
            delayed.deliver()
            gated.drain()

            assertEquals(1, links.opened.size, "the later return opens exactly one link")
            assertEquals(1, links.opened.single().connects)
            assertEquals(ConnectionState.Connecting(attempt = 1), serviceRepository.connectionState.value)
            assertFalse(serviceRepository.connectPending.value, "the opened link ends the hold")
        } finally {
            gated.hold = false
            gated.drain()
            Dispatchers.setMain(testDispatcher)
        }
    }

    @Test
    fun `a throwing link section under maintenance reports the held connect until release`() = runTest(testDispatcher) {
        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
        var failAddressCheck = false
        val failingLinks =
            object : RadioLinks by links {
                override fun isAddressValid(address: String?): Boolean {
                    if (failAddressCheck) {
                        failAddressCheck = false
                        throw IllegalStateException("address admission failed")
                    }
                    return links.isAddressValid(address)
                }
            }
        val service = service(links = failingLinks)
        service.connect()
        service.disconnect()
        assertFalse(serviceRepository.connectPending.value, "the stopped connect publishes no hold")

        failAddressCheck = true
        assertFailsWith<IllegalStateException> { service.connectSelected(BLE) }

        assertTrue(
            serviceRepository.connectPending.value,
            "the throwing section still publishes the live maintenance hold",
        )
        assertTrue(links.opened.isEmpty(), "the failing address check opened no link")

        radioOperationLock.release(lease)
        runCurrent()

        assertEquals(1, links.opened.size, "releasing maintenance opens the requested link")
        assertEquals(1, links.opened.single().connects)
        assertEquals(ConnectionState.Connecting(attempt = 1), serviceRepository.connectionState.value)
        assertFalse(serviceRepository.connectPending.value, "the opened link ends the hold")
    }

    @Test
    fun `switching radios ends a hold instead of carrying it to the new radio`() = runTest(testDispatcher) {
        bluetoothRepository.setBluetoothEnabled(false)
        val service = service()

        service.connect()
        assertTrue(serviceRepository.connectPending.value, "the adapter's hold is showing")

        // The switch revokes the old radio's connect before it publishes the new selection, so between the radios
        // no hold is reported at all and the new radio is armed only for itself.
        service.disconnect()
        assertFalse(
            serviceRepository.connectPending.value,
            "the switch's disconnect ends the old radio's hold first",
        )
        service.completeLinkAdmission(TCP)
        service.setDeviceAddress(TCP)

        val link = links.opened.single()
        assertEquals(TCP, service.getDeviceAddress())
        assertEquals(TCP, link.address)
        assertEquals(1, link.connects)
        assertFalse(link.closed)
        assertFalse(serviceRepository.connectPending.value, "the new radio's link opened; the hold did not carry")
        assertEquals(ConnectionState.Connecting(attempt = 1), serviceRepository.connectionState.value)
    }

    @Test
    fun `a switch to a radio the environment also holds reports the new radio's own hold`() = runTest(testDispatcher) {
        bluetoothRepository.setBluetoothEnabled(false)
        val service = service()
        service.connect()
        assertTrue(serviceRepository.connectPending.value, "the first radio's hold is showing")

        service.disconnect()
        assertFalse(serviceRepository.connectPending.value)
        service.completeLinkAdmission(BLE_OTHER)
        service.setDeviceAddress(BLE_OTHER)

        assertTrue(
            serviceRepository.connectPending.value,
            "the second radio's hold is its own, armed by its selection",
        )

        service.disconnect()
        assertFalse(serviceRepository.connectPending.value, "the second radio's Disconnect cancels its own hold")
        bluetoothRepository.setBluetoothEnabled(true)
        assertTrue(links.opened.isEmpty(), "a cancelled hold on the second radio stays cancelled")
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
    fun `connect replaces a client left Disconnected after its attempt ended`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val stopped = links.opened.single()
        stopped.connection.value = ConnectionState.Disconnected

        service.connect()

        assertTrue(stopped.closed)
        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().connects)
    }

    @Test
    fun `pending and failed link admission open nothing until completed`() = runTest(testDispatcher) {
        val service = service()
        service.beginLinkAdmission(BLE)

        service.connect()
        service.connectSelected(BLE)

        assertTrue(links.opened.isEmpty())
        assertEquals(LinkAdmissionState.Pending(BLE), service.linkAdmission.value)

        service.failLinkAdmission(BLE)
        service.connect()

        assertTrue(links.opened.isEmpty())
        assertEquals(LinkAdmissionState.Failed(BLE), service.linkAdmission.value)

        service.completeLinkAdmission(BLE)
        service.connectSelected(BLE)

        assertEquals(1, links.opened.size)
        assertEquals(BLE, links.opened.single().address)
        assertEquals(1, links.opened.single().connects)
    }

    @Test
    fun `ready link admission for another address opens nothing`() = runTest(testDispatcher) {
        val service = service(BLE)
        service.completeLinkAdmission(TCP)

        service.connect()
        service.connectSelected(BLE)

        assertTrue(links.opened.isEmpty())
        assertEquals(LinkAdmissionState.Ready(TCP), service.linkAdmission.value)
    }

    @Test
    fun `a switched selection waits for its own link admission before opening`() = runTest(testDispatcher) {
        val service = service(BLE)
        service.connect()
        val first = links.opened.single()

        service.setDeviceAddress(TCP)

        assertTrue(first.closed)
        assertEquals(1, links.opened.size)

        service.completeLinkAdmission(TCP)
        service.connect()

        assertEquals(2, links.opened.size)
        val second = links.opened.last()
        assertEquals(TCP, second.address)
        assertEquals(1, second.connects)
    }

    @Test
    fun `connectSelected replaces a stopped client for the still-selected radio`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val stopped = links.opened.single()
        stopped.connection.value = ConnectionState.Failed(MeshtasticException.Transport("refused"))

        service.connectSelected(BLE)

        assertTrue(stopped.closed)
        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().connects)
        assertNotNull(links.opened.last().host.openSession())
    }

    @Test
    fun `a stale connectSelected after the selection moved opens nothing`() = runTest(testDispatcher) {
        val service = service(BLE)
        service.connect()
        service.completeLinkAdmission(TCP)
        service.setDeviceAddress(TCP)
        val switched = links.opened.last()
        val retries = switched.retries

        service.connectSelected(BLE)

        assertEquals(2, links.opened.size, "the stale tap must not reopen the deselected radio")
        assertFalse(switched.closed)
        assertEquals(retries, switched.retries, "the stale tap must not hurry the new radio's client")
        assertEquals(TCP, service.getDeviceAddress())
    }

    @Test
    fun `a stale connectSelected after a deselection never re-arms the radio`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        service.setDeviceAddress(null)

        service.connectSelected(BLE)
        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        assertEquals(1, links.opened.size, "the deselected radio stays down however the environment recovers")
        assertTrue(links.opened.single().closed)
        assertEquals(ConnectionState.Disconnected, serviceRepository.connectionState.value)
    }

    @Test
    fun `connectSelected hurries a live client instead of restarting it`() = runTest(testDispatcher) {
        val (service, link) = connectedService()
        val session = assertNotNull(service.activeSession.value)
        link.connection.value = ConnectionState.Connected
        val retries = link.retries

        service.connectSelected(BLE)

        assertEquals(1, links.opened.size)
        assertFalse(link.closed)
        assertEquals(retries + 1, link.retries)
        assertSame(session, service.activeSession.value)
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
    fun `a failed install while the adapter holds the live session reports the held connect`() =
        runTest(testDispatcher) {
            val (service, link) = connectedService()
            val session = assertNotNull(service.activeSession.value)
            link.connection.value = ConnectionState.Connected
            bluetoothRepository.setBluetoothEnabled(false)

            assertSame(session, service.activeSession.value, "the session stays live until the install fails")
            assertFalse(link.closed, "the adapter turning off leaves the active link to the install path")
            assertFalse(serviceRepository.connectPending.value, "the hold waits for the link section to close")

            link.host.onSnapshotInstallFailed(session)

            assertTrue(link.closed)
            assertEquals(1, link.disconnects)
            assertNull(service.activeSession.value)
            assertIs<ConnectionState.Disconnected>(serviceRepository.connectionState.value)
            assertTrue(serviceRepository.connectPending.value, "the held connect is reported once the link closes")
        }

    @Test
    fun `the adapter turning off reports the hold a failed install left behind`() = runTest(testDispatcher) {
        val (service, link) = connectedService()
        val session = assertNotNull(service.activeSession.value)
        link.connection.value = ConnectionState.Connected
        link.host.onSnapshotInstallFailed(session)

        assertTrue(link.closed)
        assertIs<ConnectionState.Failed>(serviceRepository.connectionState.value)
        assertFalse(
            serviceRepository.connectPending.value,
            "the failed install is not a hold while the adapter is on",
        )

        bluetoothRepository.setBluetoothEnabled(false)

        assertTrue(serviceRepository.connectPending.value, "the retained connect is held while the adapter is off")
        assertEquals(
            ConnectionState.Disconnected,
            serviceRepository.connectionState.value,
            "the held connect reads as idle instead of the failed install",
        )

        bluetoothRepository.setBluetoothEnabled(true)

        assertEquals(2, links.opened.size, "the held connect opens once the adapter returns")
        assertEquals(1, links.opened.last().connects)
        assertFalse(serviceRepository.connectPending.value, "the hold ends once the link opens")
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
    fun `a stale return cannot disturb the replacement link`() = runTest(testDispatcher) {
        links.retryEndsBackoff = false
        val service = service()
        service.connect()
        val closed = links.opened.single()
        val heldGate = CompletableDeferred<Unit>()
        val replacementGate = CompletableDeferred<Unit>()
        closed.disconnectGate = heldGate
        runCurrent()

        // An operation taking the port waits on the client's disconnect, so the supervisor's mutex is held while
        // the callback chain parks behind it, and adapter readings published there queue their returns behind the
        // mutex. Each queued return re-reads the adapter only once it holds the lock: released with the adapter
        // off, both returns wait, and the next on is the delivery that opens the replacement. The return queued
        // after that observed the predecessor, so it only nudges the parked replacement and never closes or
        // restarts it.
        try {
            val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
            bluetoothRepository.setBluetoothEnabled(false)
            bluetoothRepository.setBluetoothEnabled(true)
            bluetoothRepository.setBluetoothEnabled(false)
            bluetoothRepository.setBluetoothEnabled(true)
            bluetoothRepository.setBluetoothEnabled(false)

            // Maintenance stays leased through the release, so each exiting section short-circuits its hold
            // report before reading the adapter. The delta is the two queued returns' own locked re-checks and
            // nothing else: a return that read before the lock or skipped its check leaves the delta short.
            val readsBeforeRelease = bluetoothRepository.adapterEnabledReads
            heldGate.complete(Unit)
            assertEquals(
                2,
                bluetoothRepository.adapterEnabledReads - readsBeforeRelease,
                "both queued returns re-read the adapter once the mutex freed",
            )
            assertTrue(closed.closed)
            assertEquals(
                1,
                links.opened.size,
                "both returns wait while the locked re-read finds the adapter off",
            )

            radioOperationLock.release(lease)
            bluetoothRepository.setBluetoothEnabled(true)
            assertEquals(2, links.opened.size, "the next on is the delivery that opens the replacement")
            val replacement = links.opened.last()
            assertEquals(1, replacement.connects)

            replacement.disconnectGate = replacementGate
            val secondLease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
            bluetoothRepository.setBluetoothEnabled(false)
            bluetoothRepository.setBluetoothEnabled(true)
            bluetoothRepository.setBluetoothEnabled(false)
            bluetoothRepository.setBluetoothEnabled(true)
            radioOperationLock.release(secondLease)
            replacementGate.complete(Unit)

            assertEquals(
                3,
                links.opened.size,
                "a return opens the next replacement; a later stale return leaves it alone",
            )
            val third = links.opened.last()
            assertEquals(1, third.connects)
            assertEquals(1, third.retries, "the stale return nudges the parked replacement exactly once")
            assertFalse(third.closed, "the stale return neither closes nor restarts the replacement")
        } finally {
            heldGate.complete(Unit)
            replacementGate.complete(Unit)
        }
    }

    @Test
    fun `a stale return does not wake a settled replacement link`() = runTest(testDispatcher) {
        // The stale routing nudge only reaches a link parked in its own connect; a replacement that finished
        // connecting stays untouched, retries included.
        val delayed =
            BufferedAvailabilityBluetoothRepository(FakeBluetoothRepository().apply { setBluetoothEnabled(true) })
        links.retryEndsBackoff = false
        val service = service(bluetooth = delayed)
        service.connect()
        val first = links.opened.single()
        delayed.queue(false)
        delayed.queue(true)
        service.setDeviceAddress(BLE)
        val replacement = links.opened.last()
        assertTrue(first.closed)
        assertEquals(2, links.opened.size)
        val retriesBefore = replacement.retries
        val connectsBefore = replacement.connects
        replacement.connection.value = ConnectionState.Connected

        delayed.deliver()

        assertEquals(2, links.opened.size, "the stale return neither closes nor restarts the settled link")
        assertFalse(replacement.closed)
        assertEquals(connectsBefore, replacement.connects)
        assertEquals(retriesBefore, replacement.retries, "a settled replacement gets no nudge from a stale return")
    }

    @Test
    fun `a fresh return restarts a replacement link parked in its own connect`() = runTest(testDispatcher) {
        // Regression guard: the stale-return guard drops only a delivery whose observed link no longer exists.
        // A return that observes the replacement itself is fresh, so the parked client it finds is started over.
        val service = service()
        service.connect()
        val first = links.opened.single()
        first.retryEndsBackoff = false

        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        val replacement = links.opened.last()
        assertTrue(first.closed)
        assertEquals(2, links.opened.size)
        replacement.retryEndsBackoff = false

        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        assertTrue(replacement.closed, "a fresh return observes the replacement and starts it over")
        assertEquals(3, links.opened.size, "the restart opens a third client, not the parked one")
        assertEquals(1, links.opened.last().connects)
    }

    @Test
    fun `a delayed return older than the replacement link does not restart it`() = runTest(testDispatcher) {
        val delayed =
            BufferedAvailabilityBluetoothRepository(FakeBluetoothRepository().apply { setBluetoothEnabled(true) })
        links.retryEndsBackoff = false
        val service = service(bluetooth = delayed)
        service.connect()
        val first = links.opened.single()

        // Old off/on readings are queued while the first link exists, then a newer link opens before they arrive.
        delayed.queue(false)
        delayed.queue(true)
        service.setDeviceAddress(BLE)
        val replacement = links.opened.last()
        assertTrue(first.closed)
        assertEquals(2, links.opened.size)
        assertFalse(replacement.closed)
        val connectsBefore = replacement.connects

        delayed.deliver()
        assertEquals(2, links.opened.size, "the delayed older return must not restart the newer handshaking link")
        assertFalse(replacement.closed)
        assertEquals(connectsBefore, replacement.connects)

        delayed.queue(false)
        delayed.queue(true)
        delayed.deliver()
        assertTrue(replacement.closed, "a return published after the replacement opened is fresh")
        assertEquals(3, links.opened.size)
    }

    @Test
    fun `a link opened after the observed off is not replaced by its delayed on`() = runTest(testDispatcher) {
        val delayed =
            BufferedAvailabilityBluetoothRepository(FakeBluetoothRepository().apply { setBluetoothEnabled(true) })
        links.retryEndsBackoff = false
        val service = service(bluetooth = delayed)
        service.connect()
        val first = links.opened.single()

        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
        assertTrue(first.closed)
        delayed.queue(false)
        delayed.deliver()
        // The adapter turns on before Android delivers the matching ON broadcast; a live read opens the
        // replacement.
        delayed.setLiveEnabled(true)
        radioOperationLock.release(lease)
        val replacement = links.opened.last()
        assertEquals(2, links.opened.size)
        assertFalse(replacement.closed)

        delayed.queue(true)
        delayed.deliver()

        assertFalse(
            replacement.closed,
            "the delayed on that permitted this link's open is not evidence that it stalled across the cycle",
        )
        assertEquals(2, links.opened.size)

        delayed.queue(false)
        delayed.queue(true)
        delayed.deliver()

        assertTrue(replacement.closed, "a later adapter cycle still replaces the stalled link")
        assertEquals(3, links.opened.size)
    }

    @Test
    fun `a delayed return nudges a parked Bluetooth replacement without restarting it`() = runTest(testDispatcher) {
        val delayed =
            BufferedAvailabilityBluetoothRepository(FakeBluetoothRepository().apply { setBluetoothEnabled(true) })
        links.retryEndsBackoff = false
        val service = service(bluetooth = delayed)
        service.connect()
        val first = links.opened.single()
        delayed.queue(false)
        delayed.queue(true)
        service.setDeviceAddress(BLE)
        val replacement = links.opened.last()
        val retriesBefore = replacement.retries
        val connectsBefore = replacement.connects

        delayed.deliver()

        assertTrue(first.closed)
        assertEquals(2, links.opened.size, "the delayed return preserves the replacement link")
        assertFalse(replacement.closed)
        assertEquals(connectsBefore, replacement.connects, "the replacement starts no second connect")
        assertEquals(retriesBefore + 1, replacement.retries, "the delayed return nudges the parked link")
    }

    @Test
    fun `a delayed return does not wake an unrelated TCP link`() = runTest(testDispatcher) {
        val delayed =
            BufferedAvailabilityBluetoothRepository(FakeBluetoothRepository().apply { setBluetoothEnabled(true) })
        links.retryEndsBackoff = false
        val service = service(TCP, bluetooth = delayed)
        service.connect()
        delayed.queue(false)
        delayed.queue(true)
        service.setDeviceAddress(TCP)
        val replacement = links.opened.last()
        val retriesBefore = replacement.retries
        val connectsBefore = replacement.connects

        delayed.deliver()

        assertEquals(2, links.opened.size, "the delayed Bluetooth return leaves the TCP link in place")
        assertFalse(replacement.closed)
        assertEquals(connectsBefore, replacement.connects)
        assertEquals(retriesBefore, replacement.retries, "an unrelated TCP link is not woken")
    }

    @Test
    fun `a connection published after the arm spends the refresh without a scheduler step`() = runTest {
        val service = standardSteppedService()
        service.connect()
        runCurrent()
        val link = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, link.gattRefreshes)
        assertEquals(BLE, service.pendingGattCacheInvalidationAddress)

        link.connection.value = ConnectionState.Connected

        assertNull(
            service.pendingGattCacheInvalidationAddress,
            "the post-arm connection spends the request at publication",
        )
        runCurrent()
        assertNull(service.pendingGattCacheInvalidationAddress)
        assertNull(service.disconnect(), "a post-arm connection does not transfer")
    }

    @Test
    fun `a connection published before the arm stays pending across scheduler steps`() = runTest {
        val service = standardSteppedService()
        service.connect()
        runCurrent()
        val link = links.opened.single()
        assertNotNull(link.host.openSession())
        link.connection.value = ConnectionState.Connected
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(BLE, service.pendingGattCacheInvalidationAddress, "the queued connection predates the arm")

        runCurrent()

        assertEquals(1, link.gattRefreshes)
        assertEquals(BLE, service.pendingGattCacheInvalidationAddress, "scheduler steps leave it pending")
        assertEquals(BLE, service.disconnect()?.address, "the connection before arming does not spend the transfer")
    }

    @Test
    fun `a reconnect after arming spends the refresh when a pre-arm connection was published`() = runTest {
        val service = standardSteppedService()
        service.connect()
        runCurrent()
        val link = links.opened.single()
        link.connection.value = ConnectionState.Connected
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, link.gattRefreshes)
        assertEquals(BLE, service.pendingGattCacheInvalidationAddress, "the pre-arm connection does not spend it")

        link.connection.value = ConnectionState.Reconnecting(MeshtasticException.Transport("dropped"), attempt = 1)
        link.connection.value = ConnectionState.Connected

        assertNull(service.pendingGattCacheInvalidationAddress, "the reconnect after arming spends the request")
        runCurrent()
        assertNull(service.pendingGattCacheInvalidationAddress)
        assertNull(service.disconnect(), "a spent reconnect does not transfer the request")
    }

    @Test
    fun `a connection superseded before the next scheduler step spends the refresh`() = runTest {
        val service = standardSteppedService()
        service.connect()
        runCurrent()
        val link = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, link.gattRefreshes)
        assertEquals(BLE, service.pendingGattCacheInvalidationAddress)

        link.connection.value = ConnectionState.Connected
        link.connection.value = ConnectionState.Disconnected

        assertNull(service.pendingGattCacheInvalidationAddress, "the post-arm connection still spends the request")
        runCurrent()
        assertNull(service.pendingGattCacheInvalidationAddress)
        assertNull(service.disconnect(), "a spent request does not transfer")
    }

    @Test
    fun `an off reading published while a link opens does not guard it from its return`() = runTest(testDispatcher) {
        val delayed =
            BufferedAvailabilityBluetoothRepository(FakeBluetoothRepository().apply { setBluetoothEnabled(true) })
        links.retryEndsBackoff = false
        delayed.onEnabledRead = {
            delayed.queue(false)
            delayed.deliver()
        }
        val service = service(bluetooth = delayed)
        service.connect()
        runCurrent()
        val first = links.opened.single()
        assertFalse(first.closed)

        delayed.setLiveEnabled(true)
        delayed.queue(true)
        delayed.deliver()
        runCurrent()

        assertTrue(
            first.closed,
            "the off reading published during the open does not mark the link as opened after it",
        )
        assertEquals(2, links.opened.size)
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
    fun `a connect held since before startup opens on the release alone`() = runTest(testDispatcher) {
        // The hold predates the service's first connect, so the holder collector's first delivery is the hold
        // itself
        // and drop(1) swallows it as the at-start snapshot. The release below is then the first value that passes
        // the
        // chain: recovery must fire on it alone, with no second environment event to lean on.
        network.networkAvailable.value = false
        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
        val service = service(TCP)

        service.connect()
        assertTrue(links.opened.isEmpty(), "the hold opens nothing")
        assertIs<ConnectionState.Disconnected>(serviceRepository.connectionState.value)
        // The lifecycle scope delivers a StateFlow's current snapshot before its collector first suspends;
        // runCurrent()
        // pins that ordering here, so the release below cannot be conflated into the dropped snapshot.
        runCurrent()

        radioOperationLock.release(lease)

        assertEquals(1, links.opened.size, "the release alone reopens, without another environment event")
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
        service.completeLinkAdmission(BLE)
        service.setDeviceAddress(BLE)
        assertEquals(1, links.opened.last().gattRefreshes)
        service.completeLinkAdmission(TCP)
        service.setDeviceAddress(TCP)
        service.completeLinkAdmission(BLE)
        service.setDeviceAddress(BLE)
        assertEquals(0, links.opened.last().gattRefreshes, "one request refreshes one link")

        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, links.opened.last().gattRefreshes, "the open Bluetooth link takes it at once")

        service.setDeviceAddress(null)
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        service.disconnect()
        service.completeLinkAdmission(BLE)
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
    fun `a stop spends the transfer of a request its closing link held`() = runTest(testDispatcher) {
        links.retryEndsBackoff = false
        val service = service()
        service.connect()
        val first = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, first.gattRefreshes)

        assertEquals(
            CarriedGattCacheRefresh(BLE, reOffered = true),
            service.disconnect(),
            "a request the closing link held spends its one transfer on the carry",
        )

        service.requestGattCacheInvalidationOnNextConnect(BLE, reOffered = true)
        service.connect()
        assertEquals(1, links.opened.last().gattRefreshes, "the carried request still reaches the reopened link")

        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        assertEquals(3, links.opened.size)
        assertEquals(
            0,
            links.opened.last().gattRefreshes,
            "the carry leaves no transfer for the reopened link's replacement",
        )
        assertNull(service.pendingGattCacheInvalidationAddress)
    }

    @Test
    fun `a stop keeps the transfer of a request no link took yet`() = runTest(testDispatcher) {
        links.retryEndsBackoff = false
        val service = service()
        service.requestGattCacheInvalidationOnNextConnect(BLE)

        assertEquals(
            CarriedGattCacheRefresh(BLE, reOffered = false),
            service.disconnect(),
            "a request no link took keeps its transfer for the link the reactivation opens",
        )

        service.requestGattCacheInvalidationOnNextConnect(BLE)
        service.connect()
        assertEquals(1, links.opened.single().gattRefreshes)

        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().gattRefreshes, "the unspent transfer reaches the replacement once")

        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        assertEquals(3, links.opened.size)
        assertEquals(0, links.opened.last().gattRefreshes, "one request never transfers twice")
    }

    @Test
    fun `a stop discards a request that already reached its replacement`() = runTest(testDispatcher) {
        links.retryEndsBackoff = false
        val service = service()
        service.connect()
        val first = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, first.gattRefreshes)

        bluetoothRepository.setBluetoothEnabled(false)
        bluetoothRepository.setBluetoothEnabled(true)

        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().gattRefreshes, "the replacement takes the request's one transfer")

        assertNull(
            service.disconnect(),
            "a request that spent its transfer on the replacement is not carried by a later stop",
        )

        service.connect()
        assertEquals(0, links.opened.last().gattRefreshes, "the reactivation opens with no refresh armed")
        assertNull(service.pendingGattCacheInvalidationAddress)
    }

    @Test
    fun `a GATT refresh request queued across a stop is dropped`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        val gate = CompletableDeferred<Unit>()
        link.disconnectGate = gate

        try {
            val stopping = launch { service.disconnect() }
            val request =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    service.requestGattCacheInvalidationOnNextConnect(BLE)
                }
            gate.complete(Unit)
            stopping.join()
            request.join()
        } finally {
            gate.complete(Unit)
        }

        service.setDeviceAddress(BLE)
        assertEquals(0, links.opened.last().gattRefreshes, "a request queued across the stop is not stored")
    }

    @Test
    fun `disconnect returns a pending GATT refresh after its link drains`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, link.gattRefreshes)
        val gate = CompletableDeferred<Unit>()
        link.disconnectGate = gate
        var transferred: CarriedGattCacheRefresh? = null
        var stopReturned = false

        val stopping = launch {
            transferred = service.disconnect()
            stopReturned = true
        }
        try {
            runCurrent()
            assertEquals(1, link.disconnects)
            assertFalse(stopReturned, "the stop waits for the link's disconnect to drain")
            assertEquals(BLE, service.pendingGattCacheInvalidationAddress)
        } finally {
            gate.complete(Unit)
        }

        stopping.join()
        assertTrue(stopReturned)
        assertEquals(
            CarriedGattCacheRefresh(BLE, reOffered = true),
            transferred,
            "the untouched request is handed back to the switch with its transfer spent on the carry",
        )
        assertNull(service.pendingGattCacheInvalidationAddress, "the stop clears the request slot")
        assertTrue(link.closed)
    }

    @Test
    fun `a lifecycle stop during the drain cancels the pending GATT refresh transfer`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, link.gattRefreshes)
        val gate = CompletableDeferred<Unit>()
        link.disconnectGate = gate
        var transferred: CarriedGattCacheRefresh? = null
        var stopReturned = false

        val stopping = launch {
            transferred = service.disconnect()
            stopReturned = true
        }
        try {
            runCurrent()
            assertEquals(1, link.disconnects)
            assertFalse(stopReturned)
            service.stopLinkAdmission()
            assertNull(service.pendingGattCacheInvalidationAddress)
        } finally {
            gate.complete(Unit)
        }

        stopping.join()
        assertTrue(stopReturned)
        assertNull(transferred, "the lifecycle stop cancels the request the stop was draining")
        assertNull(service.pendingGattCacheInvalidationAddress)
        assertTrue(link.closed)
    }

    @Test
    fun `a connection observed during the drain supersedes the pending GATT refresh transfer`() =
        runTest(testDispatcher) {
            val service = service()
            service.connect()
            val link = links.opened.single()
            service.requestGattCacheInvalidationOnNextConnect(BLE)
            assertEquals(1, link.gattRefreshes)
            val gate = CompletableDeferred<Unit>()
            link.disconnectGate = gate
            var transferred: CarriedGattCacheRefresh? = null
            var stopReturned = false

            val stopping = launch {
                transferred = service.disconnect()
                stopReturned = true
            }
            try {
                runCurrent()
                assertEquals(1, link.disconnects)
                assertFalse(stopReturned)
                link.connection.value = ConnectionState.Connected
                runCurrent()
            } finally {
                gate.complete(Unit)
            }

            stopping.join()
            assertTrue(stopReturned)
            assertNull(transferred, "a connection after binding spends the request before it can transfer")
            assertNull(service.pendingGattCacheInvalidationAddress)
            assertTrue(link.closed)
        }

    @Test
    fun `a GATT refresh request made after a stop reaches the next link`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        service.disconnect()
        assertTrue(first.closed)

        service.requestGattCacheInvalidationOnNextConnect(BLE)
        service.connect()

        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().gattRefreshes, "a request after the stop stands for the next connect")
    }

    @Test
    fun `a lifecycle stop clears a pending GATT refresh and rejects an older arm`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, link.gattRefreshes)
        assertEquals(BLE, service.pendingGattCacheInvalidationAddress)
        val lifecycleBeforeStop = service.lifecycleStopGeneration

        service.stopLinkAdmission()

        assertNull(service.pendingGattCacheInvalidationAddress, "the lifecycle stop clears the pending refresh")
        service.requestGattCacheInvalidationOnNextConnect(
            BLE,
            expectedLifecycleStopGeneration = lifecycleBeforeStop,
        )
        assertNull(
            service.pendingGattCacheInvalidationAddress,
            "an arm carrying the pre-stop generation is rejected",
        )
        assertEquals(1, link.gattRefreshes, "the rejected arm never reaches the link")
    }

    @Test
    fun `a GATT refresh requested after a lifecycle stop stands across the restart`() = runTest(testDispatcher) {
        val service = service()
        service.stopLinkAdmission()
        val lifecycleAfterStop = service.lifecycleStopGeneration
        service.requestGattCacheInvalidationOnNextConnect(
            BLE,
            expectedLifecycleStopGeneration = lifecycleAfterStop,
        )
        assertEquals(BLE, service.pendingGattCacheInvalidationAddress)

        val scope = CoroutineScope(Job())
        assertTrue(service.installStartupScope(scope) { true })
        assertTrue(service.claimStartupAdmission(BLE, 1L, scope))
        service.completeLinkAdmission(BLE)
        service.connect()

        assertEquals(1, links.opened.size)
        assertEquals(1, links.opened.single().gattRefreshes, "the post-stop request reaches the restarted link")
        assertEquals(BLE, service.pendingGattCacheInvalidationAddress)
        scope.cancel()
    }

    /**
     * The one production interleaving the fake cannot produce: a [SharedRadioInterfaceService.disconnect] is serialized
     * with the arm on the link mutex, but the lock-free [stopLinkAdmission] can land inside the link's refresh hook.
     */
    @Test
    fun `a lifecycle stop inside the refresh hook rejects the queued arm`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        first.onRefreshGattCache = { service.stopLinkAdmission() }

        service.requestGattCacheInvalidationOnNextConnect(BLE)

        assertEquals(1, first.gattRefreshes, "the hook ran before the arm was rejected")
        assertNull(service.pendingGattCacheInvalidationAddress, "a stop inside the hook overtakes the arm")

        service.disconnect()
        val scope = CoroutineScope(Job())
        assertTrue(service.installStartupScope(scope) { true })
        service.completeLinkAdmission(BLE)
        service.connect()
        assertEquals(0, links.opened.last().gattRefreshes, "the rejected arm never reaches the restarted link")
        scope.cancel()
    }

    @Test
    fun `each deselection form drops the pending refresh`() = runTest(testDispatcher) {
        for (deselection in listOf(null, "", NO_DEVICE_SELECTED)) {
            val service = service()
            service.connect()
            service.requestGattCacheInvalidationOnNextConnect(BLE)
            assertEquals(BLE, service.pendingGattCacheInvalidationAddress, "the arm stands before deselecting")

            assertTrue(service.setDeviceAddress(deselection))
            assertNull(
                service.pendingGattCacheInvalidationAddress,
                "the deselection $deselection ends the refresh",
            )
            assertNull(service.disconnect(), "the dropped refresh transfers nothing for $deselection")
        }
    }

    @Test
    fun `a refused selection change preserves the pending refresh and the selection`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        first.connection.value = ConnectionState.Connected
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, first.gattRefreshes)

        assertFalse(service.setDeviceAddress(BLE), "an identical selection for the connected radio is refused")
        assertEquals(BLE, service.getDeviceAddress())
        assertEquals(
            BLE,
            service.pendingGattCacheInvalidationAddress,
            "the refusal leaves the armed request standing",
        )
        assertEquals(BLE, service.disconnect()?.address, "the preserved request transfers to the switch")
        assertNull(service.pendingGattCacheInvalidationAddress)
    }

    @Test
    fun `a failed selection persist preserves the pending refresh and the selection`() = runTest(testDispatcher) {
        val backing = FakeRadioPrefs().apply { devAddr.value = BLE }
        val service = service(address = BLE, prefs = ThrowingOnWritePrefs(backing))
        service.connect()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(BLE, service.pendingGattCacheInvalidationAddress)

        assertFailsWith<IllegalStateException> { service.setDeviceAddress(TCP) }
        assertEquals(BLE, service.getDeviceAddress(), "the failed persist leaves the selection")
        assertEquals(
            BLE,
            service.pendingGattCacheInvalidationAddress,
            "the failed persist leaves the armed request",
        )
        assertEquals(BLE, service.disconnect()?.address, "the preserved request transfers to the switch")
    }

    @Test
    fun `a selection change during the stop drain withholds the refresh transfer`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, first.gattRefreshes)
        val gate = CompletableDeferred<Unit>()
        first.disconnectGate = gate
        var transferred: CarriedGattCacheRefresh? = null
        var stopReturned = false

        val stopping = launch {
            transferred = service.disconnect()
            stopReturned = true
        }
        try {
            runCurrent()
            assertEquals(1, first.disconnects)
            assertFalse(stopReturned, "the stop waits for the link's disconnect to drain")
            service.completeLinkAdmission(TCP)
            service.setDeviceAddress(TCP)
            assertEquals(TCP, service.getDeviceAddress())
        } finally {
            gate.complete(Unit)
        }

        stopping.join()
        assertTrue(stopReturned)
        assertNull(transferred, "a request the drain-race selection dropped is never handed back")
        assertNull(service.pendingGattCacheInvalidationAddress)
    }

    @Test
    fun `a same-address reselect during the stop drain keeps the refresh transfer`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, first.gattRefreshes)
        val gate = CompletableDeferred<Unit>()
        first.disconnectGate = gate
        var transferred: CarriedGattCacheRefresh? = null

        val stopping = launch { transferred = service.disconnect() }
        try {
            runCurrent()
            assertFalse(stopping.isCompleted, "the stop waits for the link's disconnect to drain")
            service.setDeviceAddress(BLE)
        } finally {
            gate.complete(Unit)
        }

        stopping.join()
        assertEquals(BLE, transferred?.address, "a request the same-address reselect preserved transfers")
        assertNull(service.pendingGattCacheInvalidationAddress, "the stop clears the request slot")
    }

    @Test
    fun `a GATT refresh arm queued across a lifecycle stop is dropped`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        val gate = CompletableDeferred<Unit>()
        link.disconnectGate = gate

        try {
            val stopping = launch { service.disconnect() }
            val request =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    service.requestGattCacheInvalidationOnNextConnect(BLE)
                }
            service.stopLinkAdmission()
            gate.complete(Unit)
            stopping.join()
            request.join()
        } finally {
            gate.complete(Unit)
        }

        assertNull(service.pendingGattCacheInvalidationAddress, "the lifecycle stop drops the queued arm")
        val scope = CoroutineScope(Job())
        assertTrue(service.installStartupScope(scope) { true })
        assertTrue(service.claimStartupAdmission(BLE, 1L, scope))
        service.completeLinkAdmission(BLE)
        service.connect()
        assertEquals(2, links.opened.size)
        assertEquals(
            0,
            links.opened.last().gattRefreshes,
            "the dropped arm never reaches the restarted link",
        )
        scope.cancel()
    }

    @Test
    fun `a GATT refresh request stops after its link connects`() = runTest(testDispatcher) {
        val service = service()
        service.setDeviceAddress(null)
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        service.completeLinkAdmission(BLE)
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
    fun `a GATT refresh request is pending until its bound link observes a connection`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, link.gattRefreshes)
        assertEquals(
            BLE,
            service.pendingGattCacheInvalidationAddress,
            "the bound request stays pending before the link connects",
        )

        link.connection.value = ConnectionState.Connected

        assertNull(
            service.pendingGattCacheInvalidationAddress,
            "a connection after arming spends the request before session admission or teardown",
        )
    }

    @Test
    fun `a GATT refresh armed while connected stays pending until the next connection`() = runTest(testDispatcher) {
        val (service, link) = connectedService()
        link.connection.value = ConnectionState.Connected
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, link.gattRefreshes)
        assertEquals(
            BLE,
            service.pendingGattCacheInvalidationAddress,
            "a connection before arming does not spend the request",
        )

        link.connection.value = ConnectionState.Reconnecting(MeshtasticException.Transport("reboot"), attempt = 1)
        link.connection.value = ConnectionState.Connected

        assertNull(
            service.pendingGattCacheInvalidationAddress,
            "the first connection after arming spends the request",
        )
    }

    @Test
    fun `a GATT refresh armed while admission is published is preserved`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        var armed = false
        backgroundScope.launch(Dispatchers.Unconfined) {
            service.activeSession.collect { session ->
                if (session != null && !armed) {
                    armed = true
                    service.requestGattCacheInvalidationOnNextConnect(BLE)
                }
            }
        }
        runCurrent()

        assertNotNull(link.host.openSession())
        runCurrent()

        assertTrue(armed)
        assertEquals(1, link.gattRefreshes)
        assertEquals(
            BLE,
            service.pendingGattCacheInvalidationAddress,
            "a request armed while admission is published belongs to the next connect",
        )
    }

    @Test
    fun `selecting another radio ends a request bound to the deselected one`() = runTest(testDispatcher) {
        val service = service(BLE)
        service.setDeviceAddress(null)
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        service.completeLinkAdmission(BLE_OTHER)

        service.setDeviceAddress(BLE_OTHER)

        assertEquals(0, links.opened.single().gattRefreshes, "another radio's link never takes the request")
        service.completeLinkAdmission(BLE)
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
    fun `a session admitted on the selected radio leaves a request armed for another radio`() =
        runTest(testDispatcher) {
            val service = service(TCP)
            service.connect()
            val tcp = links.opened.single()

            // The firmware arms the request for another radio while the selected radio's session is still to be
            // admitted.
            service.requestGattCacheInvalidationOnNextConnect(BLE)
            assertNotNull(tcp.host.openSession())
            service.completeLinkAdmission(BLE)

            service.setDeviceAddress(BLE)

            assertEquals(1, links.opened.last().gattRefreshes, "the request still reaches the radio it was armed for")
        }

    @Test
    fun `a GATT refresh request overtaken by a deselect is dropped`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val link = links.opened.single()
        val gate = CompletableDeferred<Unit>()
        link.disconnectGate = gate

        try {
            val disconnecting = launch { service.disconnect() }
            val request =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    service.requestGattCacheInvalidationOnNextConnect(BLE)
                }
            service.setDeviceAddress(null)
            gate.complete(Unit)
            disconnecting.join()
            request.join()
        } finally {
            gate.complete(Unit)
        }
        runCurrent()
        service.completeLinkAdmission(BLE)

        service.setDeviceAddress(BLE)

        assertEquals(0, links.opened.last().gattRefreshes, "a request the deselect overtook is not stored")
    }

    @Test
    fun `a selection published while a GATT refresh is binding drops the stale request`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        first.onRefreshGattCache = { service.setDeviceAddress(TCP) }
        service.completeLinkAdmission(TCP)

        service.requestGattCacheInvalidationOnNextConnect(BLE)
        runCurrent()

        assertEquals(TCP, service.getDeviceAddress())
        assertEquals(2, links.opened.size, "the switch opens the other radio's link")
        service.completeLinkAdmission(BLE)
        service.setDeviceAddress(BLE)

        assertEquals(BLE, links.opened.last().address)
        assertEquals(
            0,
            links.opened.last().gattRefreshes,
            "a request the selection published over is not stored for a later Bluetooth link",
        )
    }

    @Test
    fun `a GATT refresh armed after a past connection reaches its same-address replacement once`() =
        runTest(testDispatcher) {
            val (service, first) = connectedService()
            first.connection.value = ConnectionState.Connected
            first.connection.value = ConnectionState.Reconnecting(MeshtasticException.Transport("reboot"), attempt = 1)

            service.requestGattCacheInvalidationOnNextConnect(BLE)
            assertEquals(1, first.gattRefreshes, "the connected link takes the request for its next connect")

            service.setDeviceAddress(BLE)
            runCurrent()

            assertTrue(first.closed)
            assertEquals(2, links.opened.size)
            assertEquals(1, links.opened.last().gattRefreshes, "the same-address replacement refreshes once")

            service.setDeviceAddress(BLE)
            runCurrent()

            assertEquals(3, links.opened.size)
            assertEquals(
                0,
                links.opened.last().gattRefreshes,
                "the handoff cap stops a later replacement taking the request again",
            )
        }

    @Test
    fun `a GATT refresh armed while connected survives a same-address reselect`() = runTest(testDispatcher) {
        val (service, first) = connectedService()
        first.connection.value = ConnectionState.Connected

        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, first.gattRefreshes)

        first.connection.value = ConnectionState.Failed(MeshtasticException.Transport("reboot"))
        service.setDeviceAddress(BLE)
        runCurrent()

        assertTrue(first.closed)
        assertEquals(2, links.opened.size)
        assertEquals(1, links.opened.last().gattRefreshes)
    }

    @Test
    fun `a GATT refresh is not re-offered after its link reconnects`() = runTest(testDispatcher) {
        val (service, first) = connectedService()
        first.connection.value = ConnectionState.Connected
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, first.gattRefreshes)

        first.connection.value = ConnectionState.Reconnecting(MeshtasticException.Transport("retry"), attempt = 1)
        first.connection.value = ConnectionState.Connected
        first.connection.value = ConnectionState.Failed(MeshtasticException.Transport("refused"))

        service.connect()
        runCurrent()

        assertTrue(first.closed)
        assertEquals(2, links.opened.size)
        assertEquals(0, links.opened.last().gattRefreshes, "a connection after arming consumes the request")
    }

    @Test
    fun `a session admitted after a GATT refresh spends the request`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        first.connection.value = ConnectionState.Connected
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, first.gattRefreshes)

        assertNotNull(first.host.openSession())
        first.connection.value = ConnectionState.Reconnecting(MeshtasticException.Transport("retry"), attempt = 1)

        service.setDeviceAddress(BLE)
        runCurrent()

        assertTrue(first.closed)
        assertEquals(2, links.opened.size)
        assertEquals(0, links.opened.last().gattRefreshes, "admission after arming consumes the request")
    }

    @Test
    fun `a GATT refresh for another radio is not carried to this radio's replacement`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        service.requestGattCacheInvalidationOnNextConnect(BLE_OTHER)
        assertEquals(BLE_OTHER, service.pendingGattCacheInvalidationAddress)

        val lease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
        assertTrue(first.closed)
        radioOperationLock.release(lease)
        runCurrent()

        assertEquals(2, links.opened.size)
        assertEquals(0, links.opened.last().gattRefreshes, "another radio's request never reaches this link")
        assertEquals(BLE_OTHER, service.pendingGattCacheInvalidationAddress)

        service.completeLinkAdmission(BLE_OTHER)
        service.setDeviceAddress(BLE_OTHER)
        runCurrent()

        assertEquals(1, links.opened.last().gattRefreshes, "the request still reaches the radio it was armed for")
    }

    @Test
    fun `a GATT refresh armed on a link does not survive disconnect`() = runTest(testDispatcher) {
        val (service, first) = connectedService()
        first.connection.value = ConnectionState.Connected
        first.connection.value = ConnectionState.Failed(MeshtasticException.Transport("refused"))
        service.requestGattCacheInvalidationOnNextConnect(BLE)
        assertEquals(1, first.gattRefreshes)

        service.disconnect()
        assertNull(service.pendingGattCacheInvalidationAddress)
        service.connect()
        runCurrent()

        assertEquals(2, links.opened.size)
        assertEquals(0, links.opened.last().gattRefreshes, "a stop drops the request armed on the link")
    }

    @Test
    fun `a GATT refresh queued across a same-address reselect is stored and handed over`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        first.onRefreshGattCache = { service.setDeviceAddress(BLE) }

        service.requestGattCacheInvalidationOnNextConnect(BLE)
        runCurrent()

        assertTrue(first.closed)
        assertEquals(2, links.opened.size)
        assertEquals(
            1,
            links.opened.last().gattRefreshes,
            "a same-address reselect does not invalidate the queued request",
        )
    }

    @Test
    fun `a GATT refresh queued across an A to B to A reselect is dropped`() = runTest(testDispatcher) {
        val service = service()
        service.connect()
        val first = links.opened.single()
        first.onRefreshGattCache = {
            service.setDeviceAddress(TCP)
            service.setDeviceAddress(BLE)
        }

        service.requestGattCacheInvalidationOnNextConnect(BLE)
        runCurrent()

        assertEquals(BLE, service.getDeviceAddress())
        assertNull(service.pendingGattCacheInvalidationAddress)
        assertEquals(0, links.opened.last().gattRefreshes, "the A-to-B-to-A selection overtook the queued request")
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

    // The refusal tests step the service's whole machinery — its injected dispatchers and, through Main, the
    // process-lifecycle scope — over one StandardTestDispatcher scheduler: nothing runs unless the test awaits a
    // published state or an error event, so every silence below is proven against a processed state, not against
    // work that has not run yet. setMain lasts until tearDown resets it.
    private fun TestScope.standardSteppedService(): SharedRadioInterfaceService {
        val stepped = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(stepped)
        return service(
            dispatchers = CoroutineDispatchers(io = stepped, main = stepped, default = stepped),
        )
    }

    // The fake seeds the reason map directly, standing in for the link's failureReason; the data-module tests cover
    // the production classifier and the factory wiring that supplies it.
    private suspend fun scanRefusalErrorTexts(): Pair<String, String> {
        assertEquals(
            Res.string.bluetooth_scan_start_failed,
            TransportDisconnectReason.BleScanRegistrationFailed.toConnectionErrorMessage(),
            "the scan refusal resolves to the scan start failure text",
        )
        val scan = connectionErrorText(TransportDisconnectReason.BleScanRegistrationFailed)
        val firmware = connectionErrorText(TransportDisconnectReason.FirmwareTooOld)
        assertNotEquals(firmware, scan, "the scan mapping must not resolve to the firmware text")
        return scan to firmware
    }

    // Both post-connection guards in one pass. The reconnect carries a reason the dedupe has never shown, so only
    // the connected suppression can keep it quiet; the terminal Failed then names the refusal shown before the
    // connection with no other failure in between, so only a reset shown reason lets it through. Both states are
    // awaited on the published flow before the firmware barrier closes the pass: the refusal text as the next
    // event proves the reconnect silent and the reset live, and the firmware text after it proves nothing extra.
    @Test
    fun `a reconnect after a working connection stays quiet and the shown reason resets`() = runTest {
        val service = standardSteppedService()
        val errors = Channel<String>(Channel.UNLIMITED)
        backgroundScope.launch { service.connectionError.collect { errors.send(it) } }
        try {
            service.connect()
            serviceRepository.connectionState.first { it is ConnectionState.Connecting }
            val link = links.opened.single()
            val refused = MeshtasticException.Transport("scan registration refused")
            link.reasons[refused] = TransportDisconnectReason.BleScanRegistrationFailed
            val contested = MeshtasticException.Transport("another client took the radio")
            link.reasons[contested] = TransportDisconnectReason.ReplacedByAnotherClient
            val (scan, firmware) = scanRefusalErrorTexts()
            val barrier = MeshtasticException.FirmwareTooOld(required = 30, present = 20)

            link.connection.value = ConnectionState.Reconnecting(refused, attempt = 1)
            serviceRepository.connectionState.first {
                it == ConnectionState.Reconnecting(refused, attempt = 1)
            }
            assertEquals(scan, errors.receive(), "the reconnect before the connection names the refusal")

            link.connection.value = ConnectionState.Connected
            serviceRepository.connectionState.first { it is ConnectionState.Configuring }
            link.connection.value = ConnectionState.Reconnecting(contested, attempt = 1)
            serviceRepository.connectionState.first {
                it == ConnectionState.Reconnecting(contested, attempt = 1)
            }
            link.connection.value = ConnectionState.Failed(refused)
            serviceRepository.connectionState.first { it == ConnectionState.Failed(refused) }
            link.connection.value = ConnectionState.Failed(barrier)
            serviceRepository.connectionState.first { it == ConnectionState.Failed(barrier) }
            assertEquals(
                scan,
                errors.receive(),
                "the post-connection reconnect emitted nothing and the reset shown reason let the refusal through",
            )
            assertEquals(firmware, errors.receive(), "the barrier failure is the only other event")
        } finally {
            service.disconnect()
        }
    }

    /** Persists like DataStore: a write lands only when the test commits it, in order. */
    private class DeferredRadioPrefs(saved: String?) : RadioPrefs {
        override val devAddr = MutableStateFlow(saved)
        override val devName = MutableStateFlow<String?>(null)

        override suspend fun awaitDevAddr(): String? = devAddr.value

        private val pending = ArrayDeque<String?>()

        /** Runs after the write queues, so a test can land the asynchronous commit inside the write window. */
        var onSetDevAddr: (String?) -> Unit = {}

        override fun setDevAddr(address: String?) {
            pending.addLast(address)
            onSetDevAddr(address)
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
    fun `a first selection persisted before the flow mirrors it overtakes a queued refresh`() =
        runTest(testDispatcher) {
            val firstAddress = "xAA:AA:AA:AA:AA:AA"
            val nextAddress = "xBB:BB:BB:BB:BB:BB"
            val prefs = DeferredRadioPrefs(saved = firstAddress)
            prefs.onSetDevAddr = { address ->
                if (address == nextAddress) prefs.commitThrough(nextAddress)
            }
            val service = service(address = firstAddress, prefs = prefs)
            service.connect()
            val first = links.opened.single()
            first.onRefreshGattCache = { service.setDeviceAddress(nextAddress) }

            service.requestGattCacheInvalidationOnNextConnect(firstAddress)
            runCurrent()

            assertEquals(nextAddress, service.getDeviceAddress())
            assertNull(
                service.pendingGattCacheInvalidationAddress,
                "the first selection's move overtakes the queued refresh before the mirrored write",
            )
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

    /** Runs dispatched work inline while open and holds it in a manual queue while [hold] is enabled. */
    private class GatedDispatcher : CoroutineDispatcher() {
        var hold = false
        private val queued = ArrayDeque<Runnable>()

        val queuedTasks: Int
            get() = queued.size

        override fun isDispatchNeeded(context: CoroutineContext): Boolean = hold

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (hold) queued.addLast(block) else block.run()
        }

        fun resumeOne() {
            check(queued.isNotEmpty()) { "no dispatched work is held" }
            queued.removeFirst().run()
        }

        fun drain() {
            while (queued.isNotEmpty()) queued.removeFirst().run()
        }
    }

    /** A Bluetooth repository whose adapter readings can be queued and delivered after a newer link opens. */
    private class BufferedAvailabilityBluetoothRepository(private val base: FakeBluetoothRepository) :
        BluetoothRepository by base {
        private val pending = ArrayDeque<AdapterAvailability>()
        private val events = MutableSharedFlow<AdapterAvailability>(replay = 1, extraBufferCapacity = 16)
        private var sequence = 1L

        override val adapterAvailability: Flow<AdapterAvailability> = events

        override val adapterAvailabilitySequence: Long
            get() = sequence

        init {
            events.tryEmit(AdapterAvailability(enabled = true, sequence = sequence))
        }

        fun queue(enabled: Boolean) {
            base.setAdapterEnabled(enabled)
            sequence++
            pending.addLast(AdapterAvailability(enabled = enabled, sequence = sequence))
        }

        /** Runs once after reading the live adapter state, so a test can publish an off reading during the open. */
        var onEnabledRead: (() -> Unit)? = null

        override fun isAdapterEnabled(): Boolean {
            val enabled = base.isAdapterEnabled()
            onEnabledRead?.let { hook ->
                onEnabledRead = null
                hook()
            }
            return enabled
        }

        /** Updates the live adapter read without assigning or publishing a reading. */
        fun setLiveEnabled(enabled: Boolean) {
            base.setAdapterEnabled(enabled)
        }

        fun deliver() {
            while (pending.isNotEmpty()) events.tryEmit(pending.removeFirst())
        }
    }

    /** A prefs store whose write fails, as a failed DataStore write does. */
    private class ThrowingOnWritePrefs(private val backing: FakeRadioPrefs) : RadioPrefs by backing {
        override fun setDevAddr(address: String?): Unit = throw IllegalStateException("radio prefs store failed")
    }

    private companion object {
        const val BLE = "xAA:BB:CC:DD:EE:FF"

        /** A second Bluetooth radio, so a request bound to one can meet another radio's link. */
        const val BLE_OTHER = "xAA:BB:CC:DD:EE:11"
        const val TCP = "t192.0.2.1"
        const val SERIAL = "s1027:29987:0"
    }
}
