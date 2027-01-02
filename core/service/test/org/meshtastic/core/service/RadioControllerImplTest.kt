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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.common.util.NO_DEVICE_SELECTED
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Position
import org.meshtastic.core.network.repository.SerialDevicePresence
import org.meshtastic.core.repository.ConnectionIdentity
import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.EditSettingsTransactionException
import org.meshtastic.core.repository.LinkAdmissionState
import org.meshtastic.core.repository.LocalNodeUnavailableException
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.REMOTE_READ_TIMEOUT
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.testing.admin.FakeAdminApi
import org.meshtastic.core.testing.ble.FakeBluetoothRepository
import org.meshtastic.core.testing.database.FakeDatabaseManager
import org.meshtastic.core.testing.lifecycle.TestLifecycleOwner
import org.meshtastic.core.testing.location.FakeMeshLocationManager
import org.meshtastic.core.testing.network.FakeNetworkRepository
import org.meshtastic.core.testing.node.FakeNeighborInfoHandler
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.node.FakeTracerouteHandler
import org.meshtastic.core.testing.packet.FakeMeshDataHandler
import org.meshtastic.core.testing.packet.FakePacketHandler
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeMeshPrefs
import org.meshtastic.core.testing.prefs.FakeRadioPrefs
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.Config
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.HamParameters
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.OTAMode
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
import org.meshtastic.proto.SharedContact
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminApi
import org.meshtastic.sdk.AdminEdit
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ChannelIndex
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.TransportIdentity
import org.meshtastic.sdk.testing.FakeRadioTransport
import org.meshtastic.sdk.testing.toFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val TEST_PUBLIC_KEY = ByteArray(32) { 0x2B.toByte() }.toByteString()

private val EDIT_SESSION = RadioSessionContext(generation = 7L, address = "tcp:edit")

// Marks "derive the active session from the selected address"; compared by identity, never equal to a real session.
private val DERIVED_SESSION = RadioSessionContext(generation = -1L, address = "derived")

class RadioControllerImplTest {

    private val nodeRepository = FakeNodeRepository()
    private val packetHandler = FakePacketHandler()
    private val nodeManager = FakeNodeManager()
    private val radioInterfaceService = FakeRadioInterfaceService()
    private val locationManager = FakeMeshLocationManager()
    private val packetRepository = FakePacketRepository()
    private val dataHandler = FakeMeshDataHandler()
    private val analytics = FakePlatformAnalytics()
    private val meshPrefs = FakeMeshPrefs()
    private val uiPrefs = FakeUiPrefs()
    private val databaseManager = FakeDatabaseManager()
    private val serviceNotifications = FakeMeshNotificationManager()
    private val radioConfigRepository = FakeRadioConfigRepository()

    /** Makes the transport report [address] as its selection without counting it as a request. */
    private fun selectTransportAddress(address: String?) {
        val accept = radioInterfaceService.setDeviceAddressResult
        radioInterfaceService.setDeviceAddressResult = { true }
        radioInterfaceService.setDeviceAddress(address)
        radioInterfaceService.deviceAddressRequests.clear()
        radioInterfaceService.setDeviceAddressResult = accept
    }

    private fun createController(
        serviceRepository: ServiceRepository = ServiceRepositoryImpl(),
        myNodeNum: Int? = 1234,
        deviceAddress: String? = null,
        connectionIdentity: ConnectionIdentity? = null,
        sessionGeneration: Long = 0L,
        activeSession: RadioSessionContext? = DERIVED_SESSION,
        readyDatabaseAddress: String? = deviceAddress,
        linkAdmissionAddress: String? = deviceAddress,
        onDeviceAddressChanged: (() -> Unit)? = null,
        scope: CoroutineScope,
        sessionScope: CoroutineScope = scope,
    ): RadioControllerImpl {
        nodeManager.myNodeNum.value = myNodeNum
        nodeManager.connectionIdentity.value = connectionIdentity
        radioInterfaceService.setSessionGeneration(sessionGeneration)
        val resolvedActiveSession =
            if (activeSession === DERIVED_SESSION) {
                deviceAddress?.let { RadioSessionContext(sessionGeneration, it) }
            } else {
                activeSession
            }
        radioInterfaceService.setActiveSession(resolvedActiveSession)
        radioInterfaceService.sessionActiveResolver = { radioInterfaceService.activeSession.value == it }
        radioInterfaceService.sessionScopeResolver = {
            if (radioInterfaceService.activeSession.value == it) sessionScope else null
        }
        meshPrefs.deviceAddress.value = deviceAddress
        selectTransportAddress(deviceAddress)
        databaseManager.setReadyAddress(readyDatabaseAddress)
        if (linkAdmissionAddress != null) radioInterfaceService.completeLinkAdmission(linkAdmissionAddress)
        radioInterfaceService.setDeviceAddressResult = { false }
        return RadioControllerImpl(
            serviceRepository = serviceRepository,
            nodeRepository = nodeRepository,
            tracerouteHandler = FakeTracerouteHandler(),
            neighborInfoHandler = FakeNeighborInfoHandler(),
            packetHandler = packetHandler,
            nodeManager = nodeManager,
            radioInterfaceService = radioInterfaceService,
            sessionAdmin = SessionAdmin(radioInterfaceService, scope.asServiceScope()),
            locationManager = locationManager,
            packetRepository = lazy { packetRepository },
            dataHandler = lazy { dataHandler },
            analytics = analytics,
            meshPrefs = meshPrefs,
            uiPrefs = uiPrefs,
            databaseManager = databaseManager,
            serviceNotifications = serviceNotifications,
            radioOperationLock = RadioOperationLock(),
            radioConfigRepository = radioConfigRepository,
            scope = scope.asServiceScope(),
            deviceAddressChangeHook = { onDeviceAddressChanged?.invoke() },
            deviceSwitchLock = DeviceSwitchMutex(),
        )
    }

    private inner class RealServiceContext(
        val shared: SharedRadioInterfaceService,
        val links: FakeLinks,
        val lock: RadioOperationLock,
        val bluetooth: FakeBluetoothRepository,
        private val controllerScope: CoroutineScope,
        private val serviceRepository: ServiceRepositoryImpl,
    ) {
        fun createController(radio: RadioInterfaceService = shared): RadioControllerImpl = RadioControllerImpl(
            serviceRepository = serviceRepository,
            nodeRepository = nodeRepository,
            tracerouteHandler = FakeTracerouteHandler(),
            neighborInfoHandler = FakeNeighborInfoHandler(),
            packetHandler = packetHandler,
            nodeManager = nodeManager,
            radioInterfaceService = radio,
            sessionAdmin = SessionAdmin(radio, controllerScope.asServiceScope()),
            locationManager = locationManager,
            packetRepository = lazy { packetRepository },
            dataHandler = lazy { dataHandler },
            analytics = analytics,
            meshPrefs = meshPrefs,
            uiPrefs = uiPrefs,
            databaseManager = databaseManager,
            serviceNotifications = serviceNotifications,
            radioOperationLock = lock,
            radioConfigRepository = radioConfigRepository,
            scope = controllerScope.asServiceScope(),
            deviceAddressChangeHook = {},
            deviceSwitchLock = DeviceSwitchMutex(),
        )
    }

    /**
     * Wires the service lifecycle stop to land inside a switch of [target]'s database swap — refusing the switch's
     * admission claim — and hands back the startup scope the test then installs, claims and completes as the restart.
     */
    private fun TestScope.stoppedSwitchWithRestartScope(
        target: String,
        shared: SharedRadioInterfaceService,
    ): CoroutineScope {
        val startupScope = CoroutineScope(Job() + UnconfinedTestDispatcher(testScheduler))
        databaseManager.onSwitchActiveDatabase = { address ->
            if (address == target) shared.stopLinkAdmission()
        }
        return startupScope
    }

    private suspend fun TestScope.withRealRadio(
        prefsAddress: String? = null,
        body: suspend RealServiceContext.() -> Unit,
    ) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val lifecycleOwner = TestLifecycleOwner()
        var shared: SharedRadioInterfaceService? = null
        try {
            val bluetooth = FakeBluetoothRepository().apply { setBluetoothEnabled(true) }
            val links = FakeLinks()
            val lock = RadioOperationLock()
            val prefs = FakeRadioPrefs().apply { devAddr.value = prefsAddress }
            val serviceRepository = ServiceRepositoryImpl()
            val service =
                SharedRadioInterfaceService(
                    dispatchers = CoroutineDispatchers(io = dispatcher, main = dispatcher, default = dispatcher),
                    environment =
                    LinkEnvironmentObserver(
                        bluetoothRepository = bluetooth,
                        networkRepository = FakeNetworkRepository(),
                        serialDevicePresence =
                        object : SerialDevicePresence {
                            override val deviceKeys: StateFlow<Set<String>> = MutableStateFlow(emptySet())
                        },
                        radioOperationLock = lock,
                        processLifecycle = lifecycleOwner.lifecycle,
                    ),
                    bluetoothRepository = bluetooth,
                    processLifecycle = lifecycleOwner.lifecycle,
                    radioPrefs = prefs,
                    links = links,
                    analytics = analytics,
                    radioOperationLock = lock,
                    serviceStateWriter = serviceRepository,
                )
            shared = service
            RealServiceContext(service, links, lock, bluetooth, backgroundScope, serviceRepository).body()
        } finally {
            try {
                withContext(NonCancellable) { shared?.disconnect() }
            } finally {
                lifecycleOwner.destroy()
                Dispatchers.resetMain()
            }
        }
    }

    @Test
    fun staleAddressIdentityCannotAssociateSelectedTransport() = runTest {
        createController(
            scope = backgroundScope,
            deviceAddress = "tcp:new",
            connectionIdentity = ConnectionIdentity(0L, "ble:old", 42, "device"),
        )
        runCurrent()

        assertTrue(databaseManager.associations.isEmpty())
    }

    @Test
    fun delayedOldIdentityCannotPairWithNewAddress() = runTest {
        createController(
            scope = backgroundScope,
            deviceAddress = "ble:old",
            connectionIdentity = ConnectionIdentity(0L, "ble:old", 42, "device"),
            activeSession = RadioSessionContext(0L, "ble:old"),
        )
        meshPrefs.deviceAddress.value = "tcp:new"
        radioInterfaceService.setActiveSession(RadioSessionContext(1L, "tcp:new"))
        runCurrent()

        assertTrue(databaseManager.associations.isEmpty())
    }

    @Test
    fun freshAddressBoundIdentityAssociatesExactlyOnceWithNodeFallback() = runTest {
        createController(scope = backgroundScope, deviceAddress = "tcp:selected")
        runCurrent()

        nodeManager.connectionIdentity.value = ConnectionIdentity(0L, "tcp:selected", 99, null)
        runCurrent()

        assertEquals(
            1,
            databaseManager.associations.count { it == FakeDatabaseManager.Association("tcp:selected", 99, null) },
        )
    }

    @Test
    fun samePhysicalIdentityAssociatesEachAddressBoundSession() = runTest {
        createController(
            scope = backgroundScope,
            deviceAddress = "ble:one",
            activeSession = RadioSessionContext(0L, "ble:one"),
        )
        runCurrent()

        nodeManager.connectionIdentity.value = ConnectionIdentity(0L, "ble:one", 123, "device")
        runCurrent()
        nodeManager.connectionIdentity.value = null
        meshPrefs.deviceAddress.value = "tcp:two"
        radioInterfaceService.setActiveSession(RadioSessionContext(0L, "tcp:two"))
        nodeManager.connectionIdentity.value = ConnectionIdentity(0L, "tcp:two", 123, "device")
        runCurrent()

        assertEquals(
            1,
            databaseManager.associations.count { it == FakeDatabaseManager.Association("ble:one", 123, "device") },
        )
        assertEquals(
            1,
            databaseManager.associations.count { it == FakeDatabaseManager.Association("tcp:two", 123, "device") },
        )
    }

    @Test
    fun collectorStartupDoesNotMissFirstSessionGenerationBoundary() = runTest {
        createController(scope = backgroundScope, sessionGeneration = 0L)
        radioInterfaceService.setSessionGeneration(1L)
        runCurrent()

        assertEquals(1, nodeManager.staleIdentityClears.count { it == 1L })
    }

    @Test
    fun freshIdentityPublishedBeforeBoundaryCollectorRunsIsPreserved() = runTest {
        val oldIdentity = ConnectionIdentity(0L, "ble:same", 42, "device")

        createController(scope = backgroundScope, connectionIdentity = oldIdentity, sessionGeneration = 0L)
        radioInterfaceService.setSessionGeneration(1L)
        val freshIdentity = oldIdentity.copy(sessionGeneration = 1L)
        nodeManager.connectionIdentity.value = freshIdentity
        runCurrent()

        assertEquals(freshIdentity, nodeManager.connectionIdentity.value)
        assertEquals(1, nodeManager.staleIdentityClears.count { it == 1L })
    }

    @Test
    fun sameAddressReconnectRejectsOldGenerationUntilFreshIdentityArrives() = runTest {
        createController(
            scope = backgroundScope,
            deviceAddress = "ble:same",
            connectionIdentity = ConnectionIdentity(1L, "ble:same", 42, "device"),
            sessionGeneration = 2L,
        )
        runCurrent()
        assertTrue(databaseManager.associations.isEmpty())

        nodeManager.connectionIdentity.value = ConnectionIdentity(2L, "ble:same", 42, "device")
        runCurrent()

        assertEquals(
            1,
            databaseManager.associations.count { it == FakeDatabaseManager.Association("ble:same", 42, "device") },
        )
    }

    @Test
    fun sessionChangeCancelsInFlightAssociation() = runTest {
        val associationStarted = CompletableDeferred<Unit>()
        val associationCancelled = CompletableDeferred<Unit>()
        val releaseAssociation = CompletableDeferred<Unit>()
        databaseManager.onAssociateDevice = { address, nodeNum, deviceId, _ ->
            if (address == "tcp:selected" && nodeNum == 99 && deviceId == "device") {
                associationStarted.complete(Unit)
                try {
                    releaseAssociation.await()
                } catch (cancellation: CancellationException) {
                    associationCancelled.complete(Unit)
                    throw cancellation
                }
            }
        }

        createController(
            scope = backgroundScope,
            deviceAddress = "tcp:selected",
            connectionIdentity = ConnectionIdentity(1L, "tcp:selected", 99, "device"),
            sessionGeneration = 1L,
            activeSession = RadioSessionContext(1L, "tcp:selected"),
        )
        runCurrent()
        assertTrue(associationStarted.isCompleted)

        radioInterfaceService.setActiveSession(null)
        runCurrent()

        assertTrue(associationCancelled.isCompleted)
        releaseAssociation.complete(Unit)
        assertEquals(
            1,
            databaseManager.associations.count { it == FakeDatabaseManager.Association("tcp:selected", 99, "device") },
        )
    }

    // Regression: association ran outside its session's scope, so teardown, which cancels that scope before the
    // session stops being active, left it running to write for a closed session.
    @Test
    fun sessionTeardownCancelsInFlightAssociation() = runTest {
        val associationStarted = CompletableDeferred<Unit>()
        val associationCancelled = CompletableDeferred<Unit>()
        databaseManager.onAssociateDevice = { address, nodeNum, deviceId, _ ->
            if (address == "tcp:selected" && nodeNum == 99 && deviceId == "device") {
                associationStarted.complete(Unit)
                try {
                    awaitCancellation()
                } catch (cancellation: CancellationException) {
                    associationCancelled.complete(Unit)
                    throw cancellation
                }
            }
        }
        val sessionScope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext.job))

        createController(
            scope = backgroundScope,
            deviceAddress = "tcp:selected",
            connectionIdentity = ConnectionIdentity(1L, "tcp:selected", 99, "device"),
            sessionGeneration = 1L,
            activeSession = RadioSessionContext(1L, "tcp:selected"),
            sessionScope = sessionScope,
        )
        runCurrent()
        assertTrue(associationStarted.isCompleted)

        sessionScope.cancel()
        runCurrent()

        assertTrue(associationCancelled.isCompleted)
    }

    @Test
    fun connectionStateAndClientNotificationDelegateToServiceRepository() = runTest {
        val serviceRepository = ServiceRepositoryImpl()
        val controller = createController(scope = backgroundScope, serviceRepository = serviceRepository)
        val notification = ClientNotification.Builder().build()

        assertSame(serviceRepository.connectionState, controller.connectionState)
        assertSame(serviceRepository.clientNotification, controller.clientNotification)

        serviceRepository.setConnectionState(ConnectionState.Connecting(attempt = 1))
        serviceRepository.setClientNotification(notification)

        assertEquals(ConnectionState.Connecting(attempt = 1), controller.connectionState.value)
        assertSame(notification, controller.clientNotification.value)

        controller.clearClientNotification()

        assertNull(serviceRepository.clientNotification.value)
    }

    @Test
    fun sendMessageDelegatesToPacketHandler() = runTest {
        val controller = createController(scope = backgroundScope, myNodeNum = 456)
        val packet = DataPacket(to = NodeAddress.ID_BROADCAST, channel = 1, text = "ping")

        controller.sendMessage(packet)

        assertEquals(listOf(packet), packetHandler.sentPackets)
        assertEquals(
            listOf(FakeMeshDataHandler.RememberedPacket(packet, 456, updateNotification = false, session = null)),
            dataHandler.rememberedPackets,
        )
    }

    @Test
    fun queuedClaimSendSkipsUnboundHistoryPersistenceAndKeepsAnalytics() = runTest {
        val controller = createController(scope = backgroundScope, myNodeNum = 456)
        val packet = DataPacket(to = NodeAddress.ID_BROADCAST, channel = 1, text = "queued")
        val source = packetRepository.activeSource()
        val claim =
            QueuedClaim.Claimed(
                persisted = PersistedPacket(PersistedPacketId(456, 42L), packet, source, attemptToken = 7L),
                owner = DatabaseOwner("storage-1"),
            )

        controller.sendQueuedMessage(claim)

        assertEquals(listOf(claim), packetHandler.sentQueuedClaims)
        assertEquals(listOf(packet), packetHandler.sentPackets)
        assertEquals(listOf(source), packetHandler.sentAdmittedSources)
        assertTrue(
            dataHandler.rememberedPackets.isEmpty(),
            "a queued claim send must not write history through the unbound path",
        )
        assertEquals(listOf("data_send"), analytics.events.map { it.first })
    }

    @Test
    fun sendMessageDoesNotPersistWhenQueueRejects() = runTest {
        val controller = createController(scope = backgroundScope, myNodeNum = 456)
        val packet = DataPacket(to = NodeAddress.ID_BROADCAST, channel = 1, text = "ping")
        val rejection = RadioRequestRejectedException("Data packet")
        packetHandler.sendDataFailure = rejection

        val failure = assertFailsWith<RadioRequestRejectedException> { controller.sendMessage(packet) }

        assertSame(rejection, failure)
        assertTrue(dataHandler.rememberedPackets.isEmpty())
    }

    @Test
    fun localChannelDoesNotPersistWithoutARadioSession() = runTest {
        val controller = editController(backgroundScope, recordingAdmin(), myNodeNum = 456, activeSession = null)
        val channel =
            Channel.Builder()
                .also { wb ->
                    wb.index = 0
                    wb.role = Channel.Role.PRIMARY
                    wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build()
                }
                .build()

        assertFailsWith<RadioRequestRejectedException> { controller.setLocalChannel(channel) }

        assertTrue(radioConfigRepository.channelSettingsUpdates.isEmpty())
    }

    @Test
    fun fixedPositionWithoutASessionIsRejectedBeforeTheLocalUpdate() = runTest {
        val controller = editController(backgroundScope, recordingAdmin(), activeSession = null)
        val position = Position(latitude = 1.0, longitude = 2.0, altitude = 3)

        assertFailsWith<RadioRequestRejectedException> { controller.setFixedPosition(123, position) }

        assertTrue(nodeManager.receivedPositions.isEmpty())
    }

    @Test
    fun fixedPositionIsSentThroughTheSdkAndProjectedLocally() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        controller.setFixedPosition(1234, Position(latitude = 1.0, longitude = 2.0, altitude = 3))

        assertEquals(listOf("fixed_position:10000000"), admin.commands)
        assertEquals(1, nodeManager.receivedPositions.count { it.fromNum == 1234 && it.myNodeNum == 1234 })
    }

    @Test
    fun removingAFixedPositionSendsTheRemovalWithoutProjectingZero() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        controller.setFixedPosition(99, Position(latitude = 0.0, longitude = 0.0, altitude = 0))

        assertEquals(listOf("remove_fixed_position"), admin.commands)
        assertEquals(listOf(NodeId(99)), admin.targets)
        assertTrue(nodeManager.receivedPositions.isEmpty())
    }

    @Test
    fun fixedPositionIsRejectedBeforeSendingWhenTheLocalNodeIsUnknown() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin, myNodeNum = null)

        assertFailsWith<LocalNodeUnavailableException> {
            controller.setFixedPosition(99, Position(latitude = 1.0, longitude = 2.0, altitude = 3))
        }

        assertTrue(admin.commands.isEmpty())
    }

    @Test
    fun sendSharedContactReportsTheSdkResult() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val nodeNum = 321
        val user =
            User.Builder()
                .also { wb ->
                    wb.id = NodeAddress.numToDefaultId(nodeNum)
                    wb.long_name = "Remote Node"
                    wb.short_name = "RN"
                    wb.public_key = TEST_PUBLIC_KEY
                }
                .build()
        val node = Node(num = nodeNum, user = user, manuallyVerified = true)
        nodeRepository.setNodes(listOf(node))

        assertTrue(controller.sendSharedContact(nodeNum))
        assertEquals(listOf("contact:321:true"), admin.commands)

        admin.contactResult = AdminResult.Timeout
        assertFalse(controller.sendSharedContact(nodeNum))
    }

    @Test
    fun remoteReadsGoThroughTheSdkWithTheRemoteReadTimeout() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        assertTrue(controller.getOwner(destNum = 101) is AdminResult.Success)
        controller.getConfig(destNum = 102, configType = 2)
        controller.getModuleConfig(destNum = 103, moduleConfigType = 4)
        controller.getChannel(destNum = 104, index = 6)
        controller.getRingtone(destNum = 105)
        controller.getCannedMessages(destNum = 106)
        controller.getDeviceConnectionStatus(destNum = 107)
        controller.getDeviceMetadata(destNum = 108)

        assertEquals(
            listOf("owner", "config:2", "module:4", "channel:6", "ringtone", "canned", "connection", "metadata"),
            admin.commands,
        )
        assertEquals((101..108).map(::NodeId), admin.targets)
        assertEquals(List(8) { REMOTE_READ_TIMEOUT }, admin.rpcTimeouts)
    }

    @Test
    fun localReadsUseTheSessionAdminDirectly() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        controller.getOwner(destNum = 1234)

        assertEquals(listOf("owner"), admin.commands)
        assertTrue(admin.targets.isEmpty() && admin.rpcTimeouts.isEmpty())
    }

    @Test
    fun adminCallsWithoutASessionAreUnreachable() = runTest {
        val controller = editController(backgroundScope, recordingAdmin(), activeSession = null)

        assertEquals(AdminResult.NodeUnreachable, controller.getOwner(destNum = 101))
        assertEquals(AdminResult.NodeUnreachable, controller.reboot(destNum = 101))
    }

    @Test
    fun stopProvideLocationDelegatesToLocationManager() = runTest {
        val controller = createController(scope = backgroundScope)

        controller.stopProvideLocation()

        assertTrue(locationManager.stopCount > 0)
    }

    @Test
    fun setDeviceAddressSwitchesDatabaseAndTransport() = runTest {
        val controller = createController(scope = backgroundScope)
        meshPrefs.deviceAddress.value = "old:addr"
        val callOrder = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { callOrder += "disconnect" }
        nodeManager.onSetAllowNodeDbWrites = { allowed -> if (!allowed) callOrder += "writes-off" }
        meshPrefs.onSetDeviceAddress = { address -> if (address == "tcp:192.168.1.1") callOrder += "prefs" }
        databaseManager.onSwitchActiveDatabase = { address ->
            if (address == "tcp:192.168.1.1") callOrder += "database"
        }
        radioInterfaceService.setDeviceAddressResult = { address ->
            if (address == "tcp:192.168.1.1") callOrder += "transport"
            address == "tcp:192.168.1.1"
        }

        controller.setDeviceAddress("tcp:192.168.1.1")
        advanceUntilIdle()

        assertEquals(listOf("disconnect", "writes-off", "database", "prefs", "transport"), callOrder)
    }

    @Test
    fun `a pre-armed GATT refresh survives the switch stop and arms before the reselect`() = runTest {
        val controller = createController(scope = backgroundScope)
        meshPrefs.deviceAddress.value = "n"
        val target = "xAA:BB:CC:DD:EE:FF"
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            address == target
        }

        controller.requestGattCacheInvalidationOnNextConnect(target)
        calls.clear()
        controller.setDeviceAddress(target)

        assertEquals(target, radioInterfaceService.gattCacheInvalidationRequestedFor)
        assertEquals(
            listOf("disconnect", "gatt:$target", "select:$target"),
            calls,
            "the pre-arm is re-issued after the internal stop and before the target is reselected",
        )
    }

    @Test
    fun `a deselected firmware restore re-arms a pre-armed refresh carried across its stop`() = runTest {
        val controller = createController(scope = backgroundScope)
        meshPrefs.deviceAddress.value = "n"
        val target = "xAA:BB:CC:DD:EE:FF"
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            address == target
        }

        controller.requestGattCacheInvalidationOnNextConnect(target)
        val authorization = controller.beginFirmwareUpdate(target)
        calls.clear()
        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = false))

        assertEquals(target, radioInterfaceService.gattCacheInvalidationRequestedFor)
        assertEquals(
            listOf("disconnect", "gatt:$target", "select:$target"),
            calls,
            "the restore carries the pre-arm across its stop and re-arms before reselecting",
        )
    }

    @Test
    fun `firmware restore follows the live selection when prefs lag`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val live = "x11:22:33:44:55:66"
        val controller = createController(scope = backgroundScope, deviceAddress = live)
        meshPrefs.deviceAddress.value = target
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            true
        }

        val restored = controller.restoreAfterFirmwareUpdate(target, authorization = null, refreshGattCache = true)

        assertFalse(restored)
        assertTrue(calls.isEmpty(), "a skipped restore neither stops nor arms over the newer radio")
        assertNull(radioInterfaceService.gattCacheInvalidationRequestedFor)
        assertEquals(live, radioInterfaceService.getDeviceAddress())
    }

    @Test
    fun `firmware restore arms the refresh only after the internal stop and before reselect`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val controller = createController(scope = backgroundScope, deviceAddress = null)
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            address == target
        }

        val authorization = controller.beginFirmwareUpdate(target)
        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))

        assertEquals(listOf("disconnect", "gatt:$target", "select:$target"), calls)
        assertEquals(target, radioInterfaceService.gattCacheInvalidationRequestedFor)
        assertEquals(target, radioInterfaceService.getDeviceAddress())
    }

    @Test
    fun `firmware restore reruns activation for a failed same-address radio`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = target,
                activeSession = null,
                linkAdmissionAddress = target,
            )
        radioInterfaceService.failLinkAdmission(target)
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { calls += "gatt:$it" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            address == target
        }

        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization = null, refreshGattCache = true))

        assertEquals(listOf<String?>(target), databaseManager.switchedAddresses)
        assertEquals(target, databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Ready(target), radioInterfaceService.linkAdmission.value)
        assertEquals(listOf("disconnect", "gatt:$target", "select:$target"), calls)
        assertEquals(target, radioInterfaceService.gattCacheInvalidationRequestedFor)
        assertEquals(target, radioInterfaceService.getDeviceAddress())
    }

    @Test
    fun `firmware restore reruns activation when a same-address ready admission is stale`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = target,
                activeSession = null,
                readyDatabaseAddress = null,
                linkAdmissionAddress = target,
            )
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { calls += "gatt:$it" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            address == target
        }

        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization = null, refreshGattCache = true))

        assertEquals(listOf<String?>(target), databaseManager.switchedAddresses)
        assertEquals(target, databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Ready(target), radioInterfaceService.linkAdmission.value)
        assertEquals(listOf("disconnect", "gatt:$target", "select:$target"), calls)
        assertEquals(target, radioInterfaceService.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `firmware restore keeps the transport-only path for a healthy same-address radio`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val controller = createController(scope = backgroundScope, deviceAddress = target, activeSession = null)
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { calls += "gatt:$it" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            true
        }

        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization = null, refreshGattCache = true))

        assertEquals(listOf("gatt:$target", "select:$target"), calls)
        assertTrue(databaseManager.switchedAddresses.isEmpty(), "a healthy same-address restore does not reactivate")
        assertEquals(LinkAdmissionState.Ready(target), radioInterfaceService.linkAdmission.value)
        assertEquals(target, radioInterfaceService.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a flash-authorized deselected live selection restores the firmware target`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val controller = createController(scope = backgroundScope, deviceAddress = NO_DEVICE_SELECTED)
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            address == target
        }

        val authorization = controller.beginFirmwareUpdate(target)
        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))

        assertEquals(listOf("disconnect", "gatt:$target", "select:$target"), calls)
        assertEquals(target, radioInterfaceService.gattCacheInvalidationRequestedFor)
        assertEquals(target, radioInterfaceService.getDeviceAddress())
    }

    @Test
    fun `a deselected wireless restore without flash authorization is refused without side effects`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val controller = createController(scope = backgroundScope, deviceAddress = NO_DEVICE_SELECTED)
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            true
        }

        assertFalse(controller.restoreAfterFirmwareUpdate(target, authorization = null, refreshGattCache = true))

        assertTrue(calls.isEmpty(), "an unauthorized restore never switches, stops or arms")
        assertNull(radioInterfaceService.gattCacheInvalidationRequestedFor)
        assertEquals(NO_DEVICE_SELECTED, radioInterfaceService.getDeviceAddress())
        assertTrue(databaseManager.switchedAddresses.isEmpty())
        assertTrue(meshPrefs.deviceAddressWrites.isEmpty())
    }

    @Test
    fun `an explicit disconnect already on the sentinel invalidates the flash authorization`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val controller = createController(scope = backgroundScope, deviceAddress = target)
        radioInterfaceService.setDeviceAddressResult = { it == target || it == NO_DEVICE_SELECTED || it == null }

        val authorization = controller.beginFirmwareUpdate(target)
        controller.releaseForFirmwareUpdate(authorization)
        assertEquals(NO_DEVICE_SELECTED, radioInterfaceService.getDeviceAddress())
        controller.setDeviceAddress(NO_DEVICE_SELECTED)

        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            true
        }
        databaseManager.switchedAddresses.clear()
        assertFalse(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
        assertTrue(calls.isEmpty(), "the repeated disconnect revoked the restore before any side effect")
        assertNull(radioInterfaceService.gattCacheInvalidationRequestedFor)
        assertEquals(NO_DEVICE_SELECTED, radioInterfaceService.getDeviceAddress())
        assertTrue(databaseManager.switchedAddresses.isEmpty())
    }

    @Test
    fun `a selection then disconnect refuses the earlier flash restore`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        val controller = createController(scope = backgroundScope, deviceAddress = target)
        radioInterfaceService.setDeviceAddressResult = { it in setOf(target, other, NO_DEVICE_SELECTED, null) }

        val authorization = controller.beginFirmwareUpdate(target)
        controller.releaseForFirmwareUpdate(authorization)
        controller.setDeviceAddress(other)
        controller.setDeviceAddress(NO_DEVICE_SELECTED)

        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            true
        }
        databaseManager.switchedAddresses.clear()
        assertFalse(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
        assertTrue(calls.isEmpty())
        assertEquals(NO_DEVICE_SELECTED, radioInterfaceService.getDeviceAddress())
        assertNull(radioInterfaceService.gattCacheInvalidationRequestedFor)
        assertTrue(databaseManager.switchedAddresses.isEmpty())
    }

    @Test
    fun `a stale flash release does not deselect another radio`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        val controller = createController(scope = backgroundScope, deviceAddress = target)
        radioInterfaceService.setDeviceAddressResult = { true }

        val authorization = controller.beginFirmwareUpdate(target)
        // Simulate the transport moving on without this controller's own switch path.
        radioInterfaceService.setDeviceAddress(other)
        controller.releaseForFirmwareUpdate(authorization)

        assertEquals(other, radioInterfaceService.getDeviceAddress(), "a stale release leaves the new radio alone")
        assertFalse(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
        assertEquals(other, radioInterfaceService.getDeviceAddress())
    }

    @Test
    fun `a stale release keeps the restore alive over the untouched pre-flash selection`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val before = "x11:22:33:44:55:66"
        val controller = createController(scope = backgroundScope, deviceAddress = before)
        radioInterfaceService.setDeviceAddressResult = { it in setOf(target, before, NO_DEVICE_SELECTED, null) }

        // A disconnected recovery screen flashes a saved target while another radio stays selected, so the
        // wireless handlers' own release is stale: the flash target was never the live selection.
        val authorization = controller.beginFirmwareUpdate(target)
        controller.releaseForFirmwareUpdate(authorization)

        assertEquals(before, radioInterfaceService.getDeviceAddress(), "the stale release leaves the live radio alone")
        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
        assertEquals(
            target,
            radioInterfaceService.getDeviceAddress(),
            "the selection the flash started under is replaced when nobody changed it",
        )
        assertEquals(target, radioInterfaceService.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a restore refuses a selection the user makes during a stale-release flash`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val before = "x11:22:33:44:55:66"
        val during = "x33:33:33:33:33:33"
        val controller = createController(scope = backgroundScope, deviceAddress = before)
        radioInterfaceService.setDeviceAddressResult = { true }

        val authorization = controller.beginFirmwareUpdate(target)
        controller.releaseForFirmwareUpdate(authorization)
        controller.setDeviceAddress(during)

        assertFalse(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
        assertEquals(during, radioInterfaceService.getDeviceAddress(), "the mid-flash selection stays")
        assertNull(radioInterfaceService.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a stale release loses the deselected-restore right`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        val controller = createController(scope = backgroundScope, deviceAddress = target)
        radioInterfaceService.setDeviceAddressResult = { true }

        val authorization = controller.beginFirmwareUpdate(target)
        // The transport moved on without this controller's own switch path, so the flash's release is stale and never
        // deselected anything.
        radioInterfaceService.setDeviceAddress(other)
        controller.releaseForFirmwareUpdate(authorization)
        radioInterfaceService.setDeviceAddress(NO_DEVICE_SELECTED)

        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            true
        }
        assertFalse(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
        assertTrue(calls.isEmpty(), "a deselection this flash never performed grants no restore")
        assertEquals(NO_DEVICE_SELECTED, radioInterfaceService.getDeviceAddress())
        assertNull(radioInterfaceService.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a newer flash authorization replaces the previous one`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val controller = createController(scope = backgroundScope, deviceAddress = NO_DEVICE_SELECTED)
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            address == target
        }

        val first = controller.beginFirmwareUpdate(target)
        val second = controller.beginFirmwareUpdate(target)
        assertFalse(controller.restoreAfterFirmwareUpdate(target, first, refreshGattCache = true))
        assertTrue(calls.isEmpty(), "the superseded authorization has no side effect")
        assertTrue(controller.restoreAfterFirmwareUpdate(target, second, refreshGattCache = false))
        assertEquals(target, radioInterfaceService.getDeviceAddress())
    }

    @Test
    fun `a stale release from a superseded flash leaves the newer flash selected and restorable`() = runTest {
        val staleTarget = "xAA:BB:CC:DD:EE:FF"
        val selected = "x11:22:33:44:55:66"
        val controller = createController(scope = backgroundScope, deviceAddress = selected)
        radioInterfaceService.setDeviceAddressResult = { true }

        val stale = controller.beginFirmwareUpdate(staleTarget)
        val fresh = controller.beginFirmwareUpdate(selected)
        controller.releaseForFirmwareUpdate(stale)

        assertEquals(selected, radioInterfaceService.getDeviceAddress(), "the stale release leaves the newer target")
        controller.releaseForFirmwareUpdate(fresh)
        assertEquals(NO_DEVICE_SELECTED, radioInterfaceService.getDeviceAddress())
        assertTrue(controller.restoreAfterFirmwareUpdate(selected, fresh, refreshGattCache = false))
    }

    @Test
    fun `a same-address user reselect restores without the flash authorization but a later disconnect still wins`() =
        runTest {
            val target = "xAA:BB:CC:DD:EE:FF"
            val controller = createController(scope = backgroundScope, deviceAddress = target)
            radioInterfaceService.setDeviceAddressResult = { it in setOf(target, NO_DEVICE_SELECTED, null) }

            val authorization = controller.beginFirmwareUpdate(target)
            controller.releaseForFirmwareUpdate(authorization)
            controller.setDeviceAddress(target)
            assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))

            controller.setDeviceAddress(NO_DEVICE_SELECTED)
            val calls = mutableListOf<String>()
            radioInterfaceService.onDisconnect = { calls += "disconnect" }
            radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
            radioInterfaceService.setDeviceAddressResult = { address ->
                calls += "select:$address"
                true
            }
            assertFalse(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
            assertTrue(calls.isEmpty())
            assertEquals(NO_DEVICE_SELECTED, radioInterfaceService.getDeviceAddress())
        }

    @Test
    fun `a deselected serial restore keeps its legacy behavior`() = runTest {
        val target = "s/dev/ttyUSB0"
        val controller = createController(scope = backgroundScope, deviceAddress = NO_DEVICE_SELECTED)
        val calls = mutableListOf<String>()
        radioInterfaceService.onDisconnect = { calls += "disconnect" }
        radioInterfaceService.onRequestGattCacheInvalidation = { address -> calls += "gatt:$address" }
        radioInterfaceService.setDeviceAddressResult = { address ->
            calls += "select:$address"
            address == target
        }

        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization = null, refreshGattCache = true))
        assertEquals(listOf("disconnect", "select:$target"), calls)
        assertEquals(target, radioInterfaceService.getDeviceAddress())
    }

    @Test
    fun `runIfRadioOwned requires the live selection and active session`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        val controller = createController(scope = backgroundScope, deviceAddress = target, activeSession = null)
        radioInterfaceService.setActiveSession(RadioSessionContext(generation = 5L, address = target))
        var runs = 0

        assertEquals(
            "ok",
            controller.runIfRadioOwned(target, 5L) {
                runs++
                "ok"
            },
        )
        assertNull(
            controller.runIfRadioOwned(target, 6L) {
                runs++
                "wrong session"
            },
        )
        assertNull(
            controller.runIfRadioOwned(other, 5L) {
                runs++
                "wrong selection"
            },
        )
        radioInterfaceService.setActiveSession(RadioSessionContext(generation = 6L, address = target))
        assertNull(
            controller.runIfRadioOwned(target, 5L) {
                runs++
                "replaced session"
            },
        )
        assertEquals(1, runs)
    }

    @Test
    fun `a firmware restore reaches the link opened through the real service`() = runTest {
        withRealRadio {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = "n"
            val controller = createController()
            val target = "xAA:BB:CC:DD:EE:FF"

            val authorization = controller.beginFirmwareUpdate(target)
            assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
            advanceUntilIdle()

            assertEquals(target, shared.getDeviceAddress())
            assertEquals(1, links.opened.single().gattRefreshes, "the replacement link takes the GATT refresh")
        }
    }

    @Test
    fun `a restore replaces another radio's pending refresh with its own`() = runTest {
        withRealRadio {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = "n"
            val controller = createController()
            val target = "xAA:BB:CC:DD:EE:FF"
            val other = "x11:22:33:44:55:66"

            shared.requestGattCacheInvalidationOnNextConnect(other)
            assertEquals(other, shared.pendingGattCacheInvalidationAddress)

            val authorization = controller.beginFirmwareUpdate(target)
            assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
            advanceUntilIdle()

            assertEquals(target, shared.getDeviceAddress())
            assertEquals(
                target,
                shared.pendingGattCacheInvalidationAddress,
                "the restore leaves its own target's refresh armed",
            )
            assertEquals(1, links.opened.single().gattRefreshes, "the opened link takes the target's refresh")
        }
    }

    @Test
    fun `releasing a flash deselects and drops its pending refresh`() = runTest {
        withRealRadio(prefsAddress = "xAA:BB:CC:DD:EE:FF") {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = "xAA:BB:CC:DD:EE:FF"
            shared.completeLinkAdmission("xAA:BB:CC:DD:EE:FF")
            val controller = createController()
            val target = "xAA:BB:CC:DD:EE:FF"

            val authorization = controller.beginFirmwareUpdate(target)
            shared.requestGattCacheInvalidationOnNextConnect(target)
            assertEquals(target, shared.pendingGattCacheInvalidationAddress)

            controller.releaseForFirmwareUpdate(authorization)
            advanceUntilIdle()

            assertNull(shared.getDeviceAddress(), "the release leaves the radio deselected")
            assertNull(
                shared.pendingGattCacheInvalidationAddress,
                "the deselection ends the armed refresh",
            )
        }
    }

    @Test
    fun `a restore reselects the target over a pre-flash selection left untouched`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val before = "x11:22:33:44:55:66"
        val controller = createController(scope = backgroundScope, deviceAddress = before)
        radioInterfaceService.setDeviceAddressResult = { it in setOf(target, before, NO_DEVICE_SELECTED, null) }

        val authorization = controller.beginFirmwareUpdate(target)
        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))

        assertEquals(
            target,
            radioInterfaceService.getDeviceAddress(),
            "the selection the flash started under is replaced when nobody changed it",
        )
        assertEquals(target, radioInterfaceService.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a restore refuses a selection changed during the flash`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val before = "x11:22:33:44:55:66"
        val during = "x33:33:33:33:33:33"
        val controller = createController(scope = backgroundScope, deviceAddress = before)
        radioInterfaceService.setDeviceAddressResult = { true }

        val authorization = controller.beginFirmwareUpdate(target)
        controller.setDeviceAddress(during)

        assertFalse(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
        assertEquals(during, radioInterfaceService.getDeviceAddress(), "the mid-flash selection stays")
        assertNull(radioInterfaceService.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a restore refuses a pre-flash selection moved and put back during the flash`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val before = "x11:22:33:44:55:66"
        val moved = "x33:33:33:33:33:33"
        val controller = createController(scope = backgroundScope, deviceAddress = before)
        radioInterfaceService.setDeviceAddressResult = { true }

        val authorization = controller.beginFirmwareUpdate(target)
        controller.setDeviceAddress(moved)
        controller.setDeviceAddress(before)

        assertFalse(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
        assertEquals(before, radioInterfaceService.getDeviceAddress(), "the reverted selection stays selected")
        assertNull(radioInterfaceService.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a failed same-address firmware restore activation opens no link and keeps the selection`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            shared.completeLinkAdmission(target)
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            databaseManager.setReadyAddress(null)
            databaseManager.onSwitchActiveDatabase = { throw IllegalStateException("activation failed") }
            val controller = createController()

            assertFailsWith<IllegalStateException> {
                controller.restoreAfterFirmwareUpdate(target, authorization = null, refreshGattCache = true)
            }
            advanceUntilIdle()

            assertEquals(target, shared.getDeviceAddress())
            assertEquals(LinkAdmissionState.Failed(target), shared.linkAdmission.value)
            assertEquals(target, meshPrefs.deviceAddress.value)
            assertTrue(meshPrefs.deviceAddressWrites.isEmpty())
            assertTrue(links.opened.isEmpty(), "no link opens while activation failed")
        }
    }

    @Test
    fun `a pending GATT refresh is carried across a same-address reactivation`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            links.retryEndsBackoff = false
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            shared.completeLinkAdmission(target)
            shared.connect()
            val first = links.opened.single()
            shared.requestGattCacheInvalidationOnNextConnect(target)
            assertEquals(1, first.gattRefreshes)
            assertEquals(
                target,
                shared.pendingGattCacheInvalidationAddress,
                "the request stays pending while its link has not connected",
            )
            databaseManager.setReadyAddress(null)
            val controller = createController()

            controller.setDeviceAddress(target)
            advanceUntilIdle()

            assertEquals(2, links.opened.size)
            assertEquals(
                1,
                links.opened.last().gattRefreshes,
                "a pending request survives the activation stop and reaches the replacement link",
            )
            assertEquals(
                target,
                shared.pendingGattCacheInvalidationAddress,
                "the carried request is bound to the replacement link until it connects",
            )

            // The carry spent the request's single transfer on the reactivation, so a replacement of the reopened
            // link receives nothing.
            bluetooth.setBluetoothEnabled(false)
            bluetooth.setBluetoothEnabled(true)

            assertEquals(3, links.opened.size)
            assertEquals(
                0,
                links.opened.last().gattRefreshes,
                "the carry through the reactivation leaves no transfer for the replacement link",
            )
            assertNull(shared.pendingGattCacheInvalidationAddress)
        }
    }

    @Test
    fun `a replacement-carried refresh is not carried again by a same-address reactivation`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            links.retryEndsBackoff = false
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            shared.completeLinkAdmission(target)
            shared.connect()
            val first = links.opened.single()
            shared.requestGattCacheInvalidationOnNextConnect(target)
            assertEquals(1, first.gattRefreshes)

            // An internal replacement spends the request's single transfer before the reactivation runs.
            bluetooth.setBluetoothEnabled(false)
            bluetooth.setBluetoothEnabled(true)

            assertEquals(2, links.opened.size)
            assertEquals(
                1,
                links.opened.last().gattRefreshes,
                "the replacement takes the request's one transfer",
            )

            databaseManager.setReadyAddress(null)
            val controller = createController()

            controller.setDeviceAddress(target)
            advanceUntilIdle()

            assertEquals(3, links.opened.size)
            assertEquals(
                0,
                links.opened.last().gattRefreshes,
                "the reactivation does not hand a spent request to the reopened link",
            )
            assertNull(shared.pendingGattCacheInvalidationAddress)
        }
    }

    @Test
    fun `a restore-armed refresh keeps its own transfer across a replacement`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio {
            links.retryEndsBackoff = false
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = "n"
            val controller = createController()

            val authorization = controller.beginFirmwareUpdate(target)
            assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
            advanceUntilIdle()

            assertEquals(1, links.opened.single().gattRefreshes, "the restore arms a fresh request for the link")

            bluetooth.setBluetoothEnabled(false)
            bluetooth.setBluetoothEnabled(true)

            assertEquals(2, links.opened.size)
            assertEquals(
                1,
                links.opened.last().gattRefreshes,
                "a fresh request carries to its replacement once, like any explicit arm",
            )

            bluetooth.setBluetoothEnabled(false)
            bluetooth.setBluetoothEnabled(true)

            assertEquals(3, links.opened.size)
            assertEquals(0, links.opened.last().gattRefreshes, "one request never reaches a second replacement")
        }
    }

    @Test
    fun `a firmware restore arms the GATT cache refresh for a Bluetooth address only - bluetooth armed`() = runTest {
        withRealRadio {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = "n"
            val controller = createController()
            val target = "xAA:BB:CC:DD:EE:FF"

            val authorization = controller.beginFirmwareUpdate(target)
            assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
            advanceUntilIdle()

            assertEquals(target, shared.getDeviceAddress())
            assertEquals(1, links.opened.single().gattRefreshes, "the opened Bluetooth link takes the refresh")
        }
    }

    @Test
    fun `a firmware restore arms the GATT cache refresh for a Bluetooth address only - tcp not armed`() = runTest {
        withRealRadio {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = "n"
            val controller = createController()
            val target = "tcp:192.168.1.2"

            val authorization = controller.beginFirmwareUpdate(target)
            assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))
            advanceUntilIdle()

            assertEquals(target, shared.getDeviceAddress())
            assertNull(
                shared.pendingGattCacheInvalidationAddress,
                "production arms the cache refresh for Bluetooth addresses only",
            )
            assertEquals(
                0,
                links.opened.single().gattRefreshes,
                "the opened TCP link takes no cache refresh",
            )
        }
    }

    @Test
    fun `a spent GATT refresh is not re-armed by a same-address reactivation`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            shared.completeLinkAdmission(target)
            shared.connect()
            val first = links.opened.single()
            shared.requestGattCacheInvalidationOnNextConnect(target)
            assertEquals(1, first.gattRefreshes)
            first.connection.value = ConnectionState.Connected
            assertNull(
                shared.pendingGattCacheInvalidationAddress,
                "a connection observed after arming spends the request",
            )
            databaseManager.setReadyAddress(null)
            val controller = createController()

            controller.setDeviceAddress(target)
            advanceUntilIdle()

            assertEquals(2, links.opened.size)
            assertEquals(
                0,
                links.opened.last().gattRefreshes,
                "the reactivation does not restore a request its link already spent",
            )
            assertNull(shared.pendingGattCacheInvalidationAddress, "no request stays armed for the replacement")
        }
    }

    @Test
    fun `a connection observed while the switch stops does not re-arm its GATT refresh`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            shared.completeLinkAdmission(target)
            shared.connect()
            val first = links.opened.single()
            shared.requestGattCacheInvalidationOnNextConnect(target)
            assertEquals(1, first.gattRefreshes)
            databaseManager.setReadyAddress(null)
            val controller = createController()
            val gate = CompletableDeferred<Unit>()
            first.disconnectGate = gate

            val switching = launch { controller.setDeviceAddress(target) }
            try {
                runCurrent()
                assertEquals(1, first.disconnects, "the switch's stop is parked inside the link disconnect")
                first.connection.value = ConnectionState.Connected
                runCurrent()
            } finally {
                gate.complete(Unit)
            }
            advanceUntilIdle()
            switching.join()

            assertEquals(2, links.opened.size)
            assertEquals(
                0,
                links.opened.last().gattRefreshes,
                "a connection observed during the stop spends the request before it can transfer",
            )
            assertNull(shared.pendingGattCacheInvalidationAddress)
        }
    }

    @Test
    fun `a lifecycle stop during a switch drops the refresh carried across it`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            shared.completeLinkAdmission(target)
            shared.connect()
            val first = links.opened.single()
            shared.requestGattCacheInvalidationOnNextConnect(target)
            assertEquals(1, first.gattRefreshes)
            assertEquals(target, shared.pendingGattCacheInvalidationAddress)

            databaseManager.setReadyAddress(null)
            val controller = createController()
            val startupScope = stoppedSwitchWithRestartScope(target, shared)

            controller.setDeviceAddress(target)
            advanceUntilIdle()

            assertEquals(
                LinkAdmissionState.Stopped,
                shared.linkAdmission.value,
                "the switch ran with a refused admission claim",
            )
            assertEquals(1, links.opened.size, "a stopped admission opens no link")
            assertNull(
                shared.pendingGattCacheInvalidationAddress,
                "the lifecycle stop invalidates the refresh armed before it",
            )

            // The restart: the platform service installs its startup scope, claims and completes admission.
            shared.installStartupScope(startupScope) { true }
            shared.claimStartupAdmission(target, startupGeneration = 1L, startupScope)
            shared.completeLinkAdmission(target)
            shared.connect()

            assertEquals(2, links.opened.size)
            assertEquals(
                0,
                links.opened.last().gattRefreshes,
                "the restarted link does not inherit the refresh armed before the stop",
            )
            assertNull(shared.pendingGattCacheInvalidationAddress)
            startupScope.cancel()
        }
    }

    @Test
    fun `a lifecycle stop after the switch admission claim rejects the carried refresh`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            shared.completeLinkAdmission(target)
            shared.connect()
            val first = links.opened.single()
            shared.requestGattCacheInvalidationOnNextConnect(target)
            assertEquals(1, first.gattRefreshes)

            databaseManager.setReadyAddress(null)
            val startupScope = CoroutineScope(Job() + UnconfinedTestDispatcher(testScheduler))
            val stoppingAfterClaim =
                object : RadioInterfaceService by shared {
                    override fun claimLinkAdmission(next: LinkAdmissionState): LinkAdmissionState? =
                        shared.claimLinkAdmission(next).also { replaced ->
                            if (replaced != null) shared.stopLinkAdmission()
                        }
                }
            val controller = createController(stoppingAfterClaim)

            controller.setDeviceAddress(target)
            advanceUntilIdle()

            assertEquals(LinkAdmissionState.Stopped, shared.linkAdmission.value)
            assertNull(
                shared.pendingGattCacheInvalidationAddress,
                "a stop after the admission claim rejects the arm the switch still holds",
            )

            shared.installStartupScope(startupScope) { true }
            shared.claimStartupAdmission(target, startupGeneration = 1L, startupScope)
            shared.completeLinkAdmission(target)
            shared.connect()

            assertEquals(2, links.opened.size)
            assertEquals(0, links.opened.last().gattRefreshes)
            assertNull(shared.pendingGattCacheInvalidationAddress)
            startupScope.cancel()
        }
    }

    @Test
    fun `a lifecycle stop after arming before the selection publish clears the refresh`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            shared.completeLinkAdmission(target)
            shared.connect()
            val first = links.opened.single()
            shared.requestGattCacheInvalidationOnNextConnect(target)
            assertEquals(1, first.gattRefreshes)

            databaseManager.setReadyAddress(null)
            val startupScope = CoroutineScope(Job() + UnconfinedTestDispatcher(testScheduler))
            var stopAfterArm = true
            val stoppingAfterArm =
                object : RadioInterfaceService by shared {
                    override suspend fun requestGattCacheInvalidationOnNextConnect(
                        address: String,
                        expectedLifecycleStopGeneration: Long?,
                        reOffered: Boolean,
                    ) {
                        shared.requestGattCacheInvalidationOnNextConnect(
                            address,
                            expectedLifecycleStopGeneration,
                            reOffered,
                        )
                        if (stopAfterArm) {
                            stopAfterArm = false
                            shared.stopLinkAdmission()
                        }
                    }
                }
            val controller = createController(stoppingAfterArm)

            controller.setDeviceAddress(target)
            advanceUntilIdle()

            assertEquals(LinkAdmissionState.Stopped, shared.linkAdmission.value)
            assertNull(
                shared.pendingGattCacheInvalidationAddress,
                "a stop between arming and the selection publish clears the pending refresh",
            )

            shared.installStartupScope(startupScope) { true }
            shared.claimStartupAdmission(target, startupGeneration = 1L, startupScope)
            shared.completeLinkAdmission(target)
            shared.connect()

            assertEquals(2, links.opened.size)
            assertEquals(0, links.opened.last().gattRefreshes)
            assertNull(shared.pendingGattCacheInvalidationAddress)
            startupScope.cancel()
        }
    }

    @Test
    fun `a GATT refresh requested after a lifecycle stop reaches the restarted link`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            val startupScope = CoroutineScope(Job() + UnconfinedTestDispatcher(testScheduler))

            shared.stopLinkAdmission()
            shared.installStartupScope(startupScope) { true }
            shared.claimStartupAdmission(target, startupGeneration = 1L, startupScope)
            shared.completeLinkAdmission(target)
            val controller = createController()
            controller.requestGattCacheInvalidationOnNextConnect(target)
            shared.connect()

            assertEquals(1, links.opened.size)
            assertEquals(
                1,
                links.opened.single().gattRefreshes,
                "an explicit request after the lifecycle stop stands for the restarted link",
            )
            assertEquals(target, shared.pendingGattCacheInvalidationAddress)
            startupScope.cancel()
        }
    }

    @Test
    fun `a spent refresh is not carried across a stopped switch to the restart`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            shared.completeLinkAdmission(target)
            shared.connect()
            val first = links.opened.single()
            shared.requestGattCacheInvalidationOnNextConnect(target)
            assertEquals(1, first.gattRefreshes)
            first.connection.value = ConnectionState.Connected
            assertNull(shared.pendingGattCacheInvalidationAddress, "the connection spends the request")

            databaseManager.setReadyAddress(null)
            val controller = createController()
            val startupScope = stoppedSwitchWithRestartScope(target, shared)

            controller.setDeviceAddress(target)
            advanceUntilIdle()

            assertEquals(LinkAdmissionState.Stopped, shared.linkAdmission.value)

            shared.installStartupScope(startupScope) { true }
            shared.claimStartupAdmission(target, startupGeneration = 1L, startupScope)
            shared.completeLinkAdmission(target)
            shared.connect()

            assertEquals(2, links.opened.size)
            assertEquals(
                0,
                links.opened.last().gattRefreshes,
                "a spent request is not resurrected on the restarted link",
            )
            assertNull(shared.pendingGattCacheInvalidationAddress)
            startupScope.cancel()
        }
    }

    @Test
    fun setDeviceAddressRestoresPreviousSelectionWhenTransportRejectsNewAddress() = runTest {
        val selectedAddress = meshPrefs.deviceAddress
        val controller = createController(scope = backgroundScope, deviceAddress = "old:addr")
        radioInterfaceService.setDeviceAddressResult = { it == "old:addr" }

        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("tcp:192.168.1.1") }

        assertTrue(radioInterfaceService.disconnectCount > 0)
        assertTrue("tcp:192.168.1.1" in databaseManager.switchedAddresses)
        assertTrue("old:addr" in databaseManager.switchedAddresses)
        assertTrue("tcp:192.168.1.1" in meshPrefs.deviceAddressWrites)
        assertTrue("old:addr" in meshPrefs.deviceAddressWrites)
        assertTrue("old:addr" in radioInterfaceService.deviceAddressRequests)
        assertEquals("old:addr", selectedAddress.value)
        assertEquals("old:addr", databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Ready("old:addr"), radioInterfaceService.linkAdmission.value)
    }

    @Test
    fun setDeviceAddressRestoresEachOrdinaryAdmissionStateWhenTransportRejectsNewAddress() = runTest {
        val previousStates =
            listOf(
                LinkAdmissionState.Pending("ble:A"),
                LinkAdmissionState.Ready("ble:A"),
                LinkAdmissionState.Failed("ble:A"),
                LinkAdmissionState.Stopped,
            )
        for (previous in previousStates) {
            databaseManager.onSwitchActiveDatabase = {}
            val controller = createController(scope = backgroundScope, deviceAddress = "ble:A")
            radioInterfaceService.setLinkAdmission(previous)
            radioInterfaceService.setDeviceAddressResult = { it == "ble:A" }

            assertFailsWith<IllegalStateException> { controller.setDeviceAddress("ble:B") }

            assertEquals(previous, radioInterfaceService.linkAdmission.value)
        }
    }

    @Test
    fun stopDuringDeviceSwitchWinsOverTentativeAdmission() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A")
        val switchEntered = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = { address ->
            if (address == "ble:B") {
                switchEntered.complete(Unit)
                releaseSwitch.await()
            }
        }
        radioInterfaceService.setDeviceAddressResult = { it == "ble:B" }

        val switching = launch { controller.setDeviceAddress("ble:B") }
        switchEntered.await()
        radioInterfaceService.stopLinkAdmission()
        releaseSwitch.complete(Unit)
        switching.join()

        assertEquals("ble:B", radioInterfaceService.getDeviceAddress())
        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)
    }

    @Test
    fun startupCompletionDuringPausedSwitchDoesNotStrandNewSelection() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        radioInterfaceService.setLinkAdmission(LinkAdmissionState.Pending("ble:A"))
        val switchEntered = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = { address ->
            if (address == "ble:B") {
                switchEntered.complete(Unit)
                releaseSwitch.await()
            }
        }
        radioInterfaceService.setDeviceAddressResult = { it == "ble:B" }

        val switching = launch { controller.setDeviceAddress("ble:B") }
        switchEntered.await()
        // The startup for the previous selection completes while the switch waits for its database activation.
        radioInterfaceService.completeLinkAdmission("ble:A")
        releaseSwitch.complete(Unit)
        switching.join()

        assertEquals(LinkAdmissionState.Ready("ble:B"), radioInterfaceService.linkAdmission.value)
        assertEquals("ble:B", radioInterfaceService.getDeviceAddress())
        controller.connectSelected("ble:B")
        assertEquals(1, radioInterfaceService.connectSelectedCalls)
        assertEquals(1, radioInterfaceService.connectCount)
    }

    @Test
    fun failedSwitchAfterStartupCompletionRestoresCompletedAdmission() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        radioInterfaceService.setLinkAdmission(LinkAdmissionState.Pending("ble:A"))
        val switchEntered = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = { address ->
            if (address == "ble:B") {
                switchEntered.complete(Unit)
                releaseSwitch.await()
            }
        }
        radioInterfaceService.setDeviceAddressResult = { it == "ble:A" }

        val switching = launch { assertFailsWith<IllegalStateException> { controller.setDeviceAddress("ble:B") } }
        switchEntered.await()
        radioInterfaceService.completeLinkAdmission("ble:A")
        releaseSwitch.complete(Unit)
        switching.join()

        assertEquals(LinkAdmissionState.Ready("ble:A"), radioInterfaceService.linkAdmission.value)
        assertEquals("ble:A", radioInterfaceService.getDeviceAddress())
    }

    @Test
    fun stopDuringFailedDeviceSwitchAndRollbackLeavesAdmissionStopped() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A")
        val switchEntered = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = { address ->
            when (address) {
                "ble:B" -> {
                    switchEntered.complete(Unit)
                    releaseSwitch.await()
                    throw IllegalStateException("switch failed")
                }

                "ble:A" -> throw IllegalStateException("rollback failed")

                else -> Unit
            }
        }
        radioInterfaceService.setDeviceAddressResult = { it == null }

        val switching = launch { assertFailsWith<IllegalStateException> { controller.setDeviceAddress("ble:B") } }
        switchEntered.await()
        radioInterfaceService.stopLinkAdmission()
        releaseSwitch.complete(Unit)
        switching.join()

        assertTrue(
            null in radioInterfaceService.deviceAddressRequests,
            "the fail-closed transport deselection must run before assertion",
        )
        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)
    }

    @Test
    fun stopDuringTransportRejectionDoesNotRestorePreviousAdmission() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A")
        radioInterfaceService.setDeviceAddressResult = { address ->
            if (address == "ble:B") {
                radioInterfaceService.stopLinkAdmission()
                false
            } else {
                address == "ble:A"
            }
        }

        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("ble:B") }

        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)
    }

    @Test
    fun setDeviceAddressRestoresStoppedAdmissionWhenTransportRejectsNewAddress() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A")
        radioInterfaceService.stopLinkAdmission()
        radioInterfaceService.setDeviceAddressResult = { it == "ble:A" }

        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("ble:B") }

        assertEquals("ble:A", radioInterfaceService.getDeviceAddress())
        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)
    }

    @Test
    fun setDeviceAddressFailsClosedWhenDatabaseRollbackFails() = runTest {
        val selectedAddress = meshPrefs.deviceAddress
        val controller = createController(scope = backgroundScope, deviceAddress = "old:addr")
        databaseManager.onSwitchActiveDatabase = { address ->
            if (address == "old:addr") throw IllegalStateException("database rollback failed")
        }
        radioInterfaceService.setDeviceAddressResult = { it == null }

        val failure = assertFailsWith<IllegalStateException> { controller.setDeviceAddress("tcp:new") }

        assertTrue(
            failure.suppressedExceptions.any { it.message == "database rollback failed" },
            "the database rollback failure must be surfaced on the original switch failure",
        )
        assertNull(selectedAddress.value, "fail-closed rollback must clear the persisted selection")
        assertTrue(nodeManager.allowNodeDbWritesCalls.count { !it } >= 2)
        assertTrue(null in radioInterfaceService.deviceAddressRequests)
        assertFalse("old:addr" in radioInterfaceService.deviceAddressRequests)
        assertFalse("old:addr" in meshPrefs.deviceAddressWrites)
        assertNull(databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Pending(null), radioInterfaceService.linkAdmission.value)
    }

    @Test
    fun setDeviceAddressUsesTransportSnapshotWhenPreferenceFlowLags() = runTest {
        val selectedAddress = meshPrefs.deviceAddress
        val controller = createController(scope = backgroundScope, deviceAddress = "old:preference")
        selectTransportAddress("tcp:first")
        radioInterfaceService.setDeviceAddressResult = { it == "tcp:first" }

        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("tcp:second") }

        assertTrue("tcp:first" in databaseManager.switchedAddresses)
        assertTrue("tcp:first" in meshPrefs.deviceAddressWrites)
        assertTrue("tcp:first" in radioInterfaceService.deviceAddressRequests)
        assertFalse("old:preference" in databaseManager.switchedAddresses)
        assertEquals("tcp:first", selectedAddress.value)
    }

    @Test
    fun setDeviceAddressRestoresPreviousSelectionWhenInitializationFails() = runTest {
        val selectedAddress = meshPrefs.deviceAddress
        val controller = createController(scope = backgroundScope, deviceAddress = "old:addr")
        nodeManager.onSetAllowNodeDbWrites = { throw IllegalStateException("forced initialization failure") }
        radioInterfaceService.setDeviceAddressResult = { it == "old:addr" }

        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("tcp:192.168.1.1") }

        assertTrue(radioInterfaceService.disconnectCount > 0)
        assertFalse("tcp:192.168.1.1" in databaseManager.switchedAddresses)
        assertTrue("old:addr" in databaseManager.switchedAddresses)
        assertFalse("tcp:192.168.1.1" in meshPrefs.deviceAddressWrites)
        assertTrue("old:addr" in meshPrefs.deviceAddressWrites)
        assertTrue("old:addr" in radioInterfaceService.deviceAddressRequests)
        assertEquals("old:addr", selectedAddress.value)
    }

    @Test
    fun concurrentDeviceSelectionsAreSerialized() = runTest {
        val selectedAddress = meshPrefs.deviceAddress
        val controller = createController(scope = backgroundScope, deviceAddress = "old:addr")
        val firstSwitchStarted = CompletableDeferred<Unit>()
        val releaseFirstSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = { address ->
            if (address == "tcp:first") {
                firstSwitchStarted.complete(Unit)
                releaseFirstSwitch.await()
            }
        }
        radioInterfaceService.setDeviceAddressResult = { it == "tcp:first" || it == "tcp:second" }

        val first = launch { controller.setDeviceAddress("tcp:first") }
        firstSwitchStarted.await()
        val second = launch { controller.setDeviceAddress("tcp:second") }
        runCurrent()

        assertEquals(0, databaseManager.switchedAddresses.count { it == "tcp:second" })

        releaseFirstSwitch.complete(Unit)
        first.join()
        second.join()

        assertEquals(1, databaseManager.switchedAddresses.count { it == "tcp:first" })
        assertEquals(1, databaseManager.switchedAddresses.count { it == "tcp:second" })
        assertEquals("tcp:second", selectedAddress.value)
    }

    @Test
    fun retryingPreviousRadioWhileDeviceSwitchIsPausedNeverConnects() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A")
        val switchEntered = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = { address ->
            if (address == "ble:B") {
                switchEntered.complete(Unit)
                releaseSwitch.await()
            }
        }
        radioInterfaceService.setDeviceAddressResult = { it == "ble:B" }

        val switching = launch { controller.setDeviceAddress("ble:B") }
        switchEntered.await()

        assertTrue(radioInterfaceService.disconnectCount > 0)
        assertEquals("ble:A", radioInterfaceService.getDeviceAddress())
        assertEquals("ble:B", databaseManager.switchedAddresses.single())
        assertNull(radioInterfaceService.activeSession.value)

        val retry = launch { controller.connectSelected("ble:A") }
        runCurrent()

        val rejectedWhilePaused = retry.isCompleted
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)

        releaseSwitch.complete(Unit)
        advanceUntilIdle()
        switching.join()
        retry.join()

        assertTrue(rejectedWhilePaused, "the retry must be rejected rather than wait for the in-flight switch")
        assertEquals("ble:B", radioInterfaceService.getDeviceAddress())
        assertEquals("ble:B", meshPrefs.deviceAddress.value)
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)
    }

    @Test
    fun sameAddressReactivationDoesNotQueueRetryUntilLaterManualRetry() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        radioInterfaceService.failLinkAdmission("ble:A")
        val switchEntered = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = { address ->
            if (address == "ble:A") {
                switchEntered.complete(Unit)
                releaseSwitch.await()
            }
        }
        radioInterfaceService.setDeviceAddressResult = { it == "ble:A" }

        val switching = launch { controller.setDeviceAddress("ble:A") }
        switchEntered.await()

        val retry = launch { controller.connectSelected("ble:A") }
        runCurrent()

        val rejectedWhilePaused = retry.isCompleted
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)

        releaseSwitch.complete(Unit)
        advanceUntilIdle()
        switching.join()
        retry.join()

        assertTrue(
            rejectedWhilePaused,
            "the same-address retry must be rejected rather than wait for the reactivation switch",
        )
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)
        assertEquals(LinkAdmissionState.Ready("ble:A"), radioInterfaceService.linkAdmission.value)
        assertEquals("ble:A", databaseManager.readyAddress.value)

        controller.connectSelected("ble:A")

        assertEquals(1, radioInterfaceService.connectSelectedCalls)
        assertEquals(1, radioInterfaceService.connectCount)
        assertEquals("ble:A", assertNotNull(radioInterfaceService.activeSession.value).address)
    }

    @Test
    fun cancelledRetryReleasesSwitchMutexForTheNextSelection() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        radioInterfaceService.setDeviceAddressResult = { it == "ble:B" }
        val retryEntered = CompletableDeferred<Unit>()
        radioInterfaceService.onConnectSelected = {
            retryEntered.complete(Unit)
            awaitCancellation()
        }

        val retry = launch { controller.connectSelected("ble:A") }
        retryEntered.await()
        retry.cancel()
        retry.join()

        val switching = launch { controller.setDeviceAddress("ble:B") }
        runCurrent()
        val switchCompleted = switching.isCompleted
        switching.cancel()
        switching.join()

        assertTrue(switchCompleted, "the cancelled retry must release the device-switch mutex")
    }

    @Test
    fun connectSelectedReleasesSwitchMutexWhenTransportRetryThrows() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        radioInterfaceService.setDeviceAddressResult = { it == "ble:B" }
        radioInterfaceService.onConnectSelected = { throw IllegalStateException("retry failed") }

        assertFailsWith<IllegalStateException> { controller.connectSelected("ble:A") }

        val switching = launch { controller.setDeviceAddress("ble:B") }
        runCurrent()
        val switchCompleted = switching.isCompleted
        switching.cancel()
        switching.join()

        assertTrue(switchCompleted, "the failed retry must release the device-switch mutex")
    }

    @Test
    fun deviceSwitchWaitsWhileRetryAdmissionIsSuspended() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        radioInterfaceService.setDeviceAddressResult = { it == "ble:B" }
        val retryEntered = CompletableDeferred<Unit>()
        val releaseRetry = CompletableDeferred<Unit>()
        radioInterfaceService.onConnectSelected = {
            retryEntered.complete(Unit)
            releaseRetry.await()
        }

        val retry = launch { controller.connectSelected("ble:A") }
        retryEntered.await()
        val switching = launch { controller.setDeviceAddress("ble:B") }
        runCurrent()

        assertTrue(switching.isActive, "the switch must wait for the in-flight retry admission")
        assertEquals(0, radioInterfaceService.disconnectCount)
        assertTrue(databaseManager.switchedAddresses.isEmpty())
        assertEquals("ble:A", radioInterfaceService.getDeviceAddress())
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)

        releaseRetry.complete(Unit)
        advanceUntilIdle()
        retry.join()
        switching.join()

        assertEquals("ble:B", radioInterfaceService.getDeviceAddress())
        assertEquals("ble:B", databaseManager.switchedAddresses.single())
        assertEquals(1, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)
    }

    @Test
    fun connectSelectedReopensStillSelectedRadioWithoutChangingSelection() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        meshPrefs.deviceAddress.value = "ble:stale-preference"

        controller.connectSelected("ble:A")

        assertEquals(1, radioInterfaceService.connectCount)
        val session = assertNotNull(radioInterfaceService.activeSession.value)
        assertEquals("ble:A", session.address)
        assertEquals("ble:A", radioInterfaceService.getDeviceAddress())
        assertTrue(radioInterfaceService.deviceAddressRequests.isEmpty())
        assertTrue(databaseManager.switchedAddresses.isEmpty())
        assertTrue(meshPrefs.deviceAddressWrites.isEmpty())
        assertEquals(0, radioInterfaceService.disconnectCount)
    }

    @Test
    fun connectSelectedRestartsStoppedServiceOnlyForTheCurrentSelection() = runTest {
        var starts = 0
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = "ble:A",
                activeSession = null,
                onDeviceAddressChanged = { starts++ },
            )
        radioInterfaceService.stopLinkAdmission()
        meshPrefs.deviceAddress.value = "ble:B"

        controller.connectSelected("ble:B")
        assertEquals(0, starts)
        controller.connectSelected("ble:A")

        assertEquals(1, starts)
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)
        assertTrue(radioInterfaceService.deviceAddressRequests.isEmpty())
        assertTrue(meshPrefs.deviceAddressWrites.isEmpty())
        assertTrue(databaseManager.switchedAddresses.isEmpty())

        radioInterfaceService.beginLinkAdmission("ble:A")
        controller.connectSelected("ble:A")
        assertEquals(1, starts)
        assertEquals(0, radioInterfaceService.connectCount)
    }

    @Test
    fun connectSelectedFailsClosedWhileStartupLinkAdmissionIsPending() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        assertEquals("ble:A", databaseManager.readyAddress.value)
        radioInterfaceService.beginLinkAdmission("ble:A")

        controller.connectSelected("ble:A")

        assertEquals(LinkAdmissionState.Pending("ble:A"), radioInterfaceService.linkAdmission.value)
        assertTrue(databaseManager.switchedAddresses.isEmpty())
        assertEquals(0, nodeManager.loadCachedNodeDbCount)
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)

        radioInterfaceService.completeLinkAdmission("ble:A")
        controller.connectSelected("ble:A")

        assertEquals(1, radioInterfaceService.connectSelectedCalls)
        assertEquals(1, radioInterfaceService.connectCount)
        assertEquals("ble:A", assertNotNull(radioInterfaceService.activeSession.value).address)
    }

    @Test
    fun connectSelectedFailsClosedAfterFailedStartupLinkAdmission() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        assertEquals("ble:A", databaseManager.readyAddress.value)
        radioInterfaceService.failLinkAdmission("ble:A")

        controller.connectSelected("ble:A")

        assertEquals(LinkAdmissionState.Failed("ble:A"), radioInterfaceService.linkAdmission.value)
        assertTrue(databaseManager.switchedAddresses.isEmpty())
        assertEquals(0, nodeManager.loadCachedNodeDbCount)
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)
    }

    @Test
    fun connectSelectedFailsClosedWhenLinkAdmissionBelongsToAnotherSelection() = runTest {
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = "ble:A",
                activeSession = null,
                readyDatabaseAddress = "ble:other",
                linkAdmissionAddress = "ble:other",
            )

        controller.connectSelected("ble:A")

        assertTrue(databaseManager.switchedAddresses.isEmpty())
        assertEquals(0, nodeManager.loadCachedNodeDbCount)
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)
        assertEquals("ble:other", databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Ready("ble:other"), radioInterfaceService.linkAdmission.value)
    }

    @Test
    fun connectSelectedConnectsAfterSuccessfulDeviceSwitch() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        radioInterfaceService.setDeviceAddressResult = { it == "ble:B" }

        controller.setDeviceAddress("ble:B")
        advanceUntilIdle()

        assertEquals("ble:B", databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Ready("ble:B"), radioInterfaceService.linkAdmission.value)
        assertEquals("ble:B", radioInterfaceService.getDeviceAddress())
        assertEquals(1, databaseManager.switchedAddresses.count { it == "ble:B" })

        controller.connectSelected("ble:B")

        assertEquals(1, radioInterfaceService.connectSelectedCalls)
        assertEquals(1, radioInterfaceService.connectCount)
        assertEquals("ble:B", assertNotNull(radioInterfaceService.activeSession.value).address)
    }

    @Test
    fun connectSelectedDoesNotRetryPersistedAddressWhenTransportHasNoSelection() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = null)
        meshPrefs.deviceAddress.value = "ble:A"

        controller.connectSelected("ble:A")

        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)
    }

    @Test
    fun connectSelectedDoesNotReopenRadioAfterDeselect() = runTest {
        val controller = createController(scope = backgroundScope, deviceAddress = "ble:A", activeSession = null)
        radioInterfaceService.setDeviceAddressResult = { it == "n" }
        controller.setDeviceAddress("n")

        controller.connectSelected("ble:A")

        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)
        assertEquals("n", radioInterfaceService.getDeviceAddress())
    }

    @Test
    fun setDeviceAddressSkipsSwitchWhenAddressUnchanged() = runTest {
        val controller = createController(scope = backgroundScope)
        meshPrefs.deviceAddress.value = "tcp:192.168.1.1"
        selectTransportAddress("tcp:192.168.1.1")

        controller.setDeviceAddress("tcp:192.168.1.1")
        advanceUntilIdle()

        // Database work is skipped, while both selectors are converged on the requested address.
        assertTrue("tcp:192.168.1.1" in radioInterfaceService.deviceAddressRequests)
        assertEquals(0, radioInterfaceService.disconnectCount)
        assertEquals(1, meshPrefs.deviceAddressWrites.count { it == "tcp:192.168.1.1" })
    }

    @Test
    fun `a connected same-address reselect keeps the live session owned`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        withRealRadio(prefsAddress = target) {
            nodeManager.myNodeNum.value = 1234
            nodeManager.connectionIdentity.value = null
            meshPrefs.deviceAddress.value = target
            databaseManager.setReadyAddress(target)
            shared.completeLinkAdmission(target)
            shared.connect()
            val link = links.opened.single()
            link.connection.value = ConnectionState.Connected
            runCurrent()
            val session = checkNotNull(link.host.openSession()) { "the connected link admits a session" }
            val controller = createController()

            controller.setDeviceAddress(target)
            advanceUntilIdle()

            assertEquals(target, shared.getDeviceAddress())
            assertSame(
                session,
                shared.activeSession.value,
                "a connected same-address reselect is a transport no-op that keeps the session",
            )
            assertTrue(shared.isSessionActive(session), "the preserved session still owns admission")
            val ownership = checkNotNull(controller.admitRadioOwnership(target, session.generation))
            ownership.release()
        }
    }

    @Test
    fun reselectingAFailedRadioRerunsActivationAndClaimsReady() = runTest {
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = "ble:A",
                activeSession = null,
                linkAdmissionAddress = null,
            )
        radioInterfaceService.failLinkAdmission("ble:A")
        radioInterfaceService.setDeviceAddressResult = { it == "ble:A" }

        controller.setDeviceAddress("ble:A")
        advanceUntilIdle()

        assertEquals(listOf<String?>("ble:A"), databaseManager.switchedAddresses)
        assertEquals("ble:A", databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Ready("ble:A"), radioInterfaceService.linkAdmission.value)
    }

    @Test
    fun repeatedActivationFailureOnReselectStaysFailedAndRecoversOnSuccess() = runTest {
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = "ble:A",
                activeSession = null,
                linkAdmissionAddress = null,
            )
        radioInterfaceService.failLinkAdmission("ble:A")
        radioInterfaceService.setDeviceAddressResult = { it == "ble:A" }
        var switchesToFail = 0
        databaseManager.onSwitchActiveDatabase = {
            if (switchesToFail > 0) {
                switchesToFail--
                throw IllegalStateException("activation failed")
            }
        }

        switchesToFail = 1
        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("ble:A") }
        advanceUntilIdle()
        assertEquals(LinkAdmissionState.Failed("ble:A"), radioInterfaceService.linkAdmission.value)

        switchesToFail = 1
        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("ble:A") }
        advanceUntilIdle()
        assertEquals(LinkAdmissionState.Failed("ble:A"), radioInterfaceService.linkAdmission.value)

        controller.setDeviceAddress("ble:A")
        advanceUntilIdle()

        assertEquals(LinkAdmissionState.Ready("ble:A"), radioInterfaceService.linkAdmission.value)
        assertEquals("ble:A", databaseManager.readyAddress.value)
    }

    @Test
    fun persistentActivationFailureOnReselectRetainsSelectionAndStaysNonAdmitted() = runTest {
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = "ble:A",
                activeSession = null,
                linkAdmissionAddress = null,
            )
        radioInterfaceService.failLinkAdmission("ble:A")
        radioInterfaceService.setDeviceAddressResult = { it == "ble:A" }
        databaseManager.onSwitchActiveDatabase = { throw IllegalStateException("activation failed") }

        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("ble:A") }
        advanceUntilIdle()

        // The rerun is the only activation attempt: rollback never re-runs the same database switch.
        assertEquals(listOf<String?>("ble:A"), databaseManager.switchedAddresses)
        // The selection survives in the preference stores and on the transport, and no link was opened.
        assertEquals("ble:A", meshPrefs.deviceAddress.value)
        assertTrue(meshPrefs.deviceAddressWrites.isEmpty())
        assertEquals("ble:A", radioInterfaceService.getDeviceAddress())
        assertTrue(radioInterfaceService.deviceAddressRequests.isEmpty())
        assertEquals(LinkAdmissionState.Failed("ble:A"), radioInterfaceService.linkAdmission.value)
        assertEquals(1, radioInterfaceService.disconnectCount)
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)

        databaseManager.onSwitchActiveDatabase = {}
        controller.setDeviceAddress("ble:A")
        advanceUntilIdle()

        assertEquals(LinkAdmissionState.Ready("ble:A"), radioInterfaceService.linkAdmission.value)
        assertEquals("ble:A", databaseManager.readyAddress.value)
    }

    @Test
    fun persistentActivationFailureWithRevokedReadinessRetainsSelectionAndStaysNonAdmitted() = runTest {
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = "ble:A",
                activeSession = null,
                readyDatabaseAddress = null,
            )
        radioInterfaceService.setDeviceAddressResult = { it == "ble:A" }
        databaseManager.onSwitchActiveDatabase = { throw IllegalStateException("activation failed") }

        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("ble:A") }
        advanceUntilIdle()

        assertEquals(listOf<String?>("ble:A"), databaseManager.switchedAddresses)
        assertNull(databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Failed("ble:A"), radioInterfaceService.linkAdmission.value)
        assertEquals("ble:A", meshPrefs.deviceAddress.value)
        assertTrue(meshPrefs.deviceAddressWrites.isEmpty())
        assertEquals("ble:A", radioInterfaceService.getDeviceAddress())
        assertTrue(radioInterfaceService.deviceAddressRequests.isEmpty())
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)

        databaseManager.onSwitchActiveDatabase = {}
        controller.setDeviceAddress("ble:A")
        advanceUntilIdle()

        assertEquals(LinkAdmissionState.Ready("ble:A"), radioInterfaceService.linkAdmission.value)
        assertEquals("ble:A", databaseManager.readyAddress.value)
    }

    @Test
    fun sameSelectionFailureDoesNotOverwriteAdmissionOwnedByAnotherOperation() = runTest {
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = "ble:A",
                activeSession = null,
                readyDatabaseAddress = null,
            )
        radioInterfaceService.setDeviceAddressResult = { it == "ble:A" }
        databaseManager.onSwitchActiveDatabase = {
            radioInterfaceService.beginLinkAdmission("ble:A")
            throw IllegalStateException("activation failed")
        }

        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("ble:A") }
        advanceUntilIdle()

        assertEquals(LinkAdmissionState.Pending("ble:A"), radioInterfaceService.linkAdmission.value)
        assertEquals("ble:A", meshPrefs.deviceAddress.value)
        assertTrue(meshPrefs.deviceAddressWrites.isEmpty())
        assertEquals("ble:A", radioInterfaceService.getDeviceAddress())
        assertTrue(radioInterfaceService.deviceAddressRequests.isEmpty())
        assertEquals(0, radioInterfaceService.connectCount)
        assertNull(radioInterfaceService.activeSession.value)
    }

    @Test
    fun reselectingReadyRadioWithRevokedReadinessRerunsActivation() = runTest {
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = "ble:A",
                activeSession = null,
                readyDatabaseAddress = null,
            )
        radioInterfaceService.setDeviceAddressResult = { it == "ble:A" }

        controller.setDeviceAddress("ble:A")
        advanceUntilIdle()

        assertEquals(listOf<String?>("ble:A"), databaseManager.switchedAddresses)
        assertEquals("ble:A", databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Ready("ble:A"), radioInterfaceService.linkAdmission.value)
    }

    @Test
    fun reselectWhileStoppedOrPendingKeepsTheTransportOnlyFastPath() = runTest {
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = "ble:A",
                activeSession = null,
                linkAdmissionAddress = null,
            )
        radioInterfaceService.stopLinkAdmission()

        controller.setDeviceAddress("ble:A")
        advanceUntilIdle()

        assertTrue(databaseManager.switchedAddresses.isEmpty())
        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)

        radioInterfaceService.beginLinkAdmission("ble:A")

        controller.setDeviceAddress("ble:A")
        advanceUntilIdle()

        assertTrue(databaseManager.switchedAddresses.isEmpty())
        assertEquals(LinkAdmissionState.Pending("ble:A"), radioInterfaceService.linkAdmission.value)
    }

    @Test
    fun setDeviceAddressDoesNotPersistOrReportSuccessWhenPreferenceMatchesButTransportRejects() = runTest {
        val selectedAddress = meshPrefs.deviceAddress
        var successCallbacks = 0
        val controller =
            createController(
                scope = backgroundScope,
                deviceAddress = "tcp:192.168.1.1",
                onDeviceAddressChanged = { successCallbacks += 1 },
            )
        // The persisted selection matches, but the transport has no matching active selection and rejects the request.
        selectTransportAddress(null)

        assertFailsWith<IllegalStateException> { controller.setDeviceAddress("tcp:192.168.1.1") }

        assertEquals("tcp:192.168.1.1", selectedAddress.value)
        assertEquals(0, successCallbacks)
        assertEquals(0, meshPrefs.deviceAddressWrites.count { it == "tcp:192.168.1.1" })
        assertTrue(databaseManager.switchedAddresses.isEmpty())
    }

    @Test
    fun sendReactionPersistsToDatabase() = runTest {
        val controller = createController(scope = backgroundScope)
        nodeManager.setNodes(listOf(destinationNode()))

        controller.sendReaction(
            emoji = "👍",
            replyId = 42,
            contactKey = "0!dest5678",
            source = packetRepository.activeSource(),
        )

        // Reaction must be persisted (not fire-and-forget) with the queue-admission QUEUED status.
        assertEquals(1, packetHandler.sentPackets.size)
        assertEquals(MessageStatus.QUEUED, packetRepository.insertedReactions.single().first.status)
    }

    @Test
    fun sendReactionWithoutASourceSendsAndPersistsNothing() = runTest {
        val controller = createController(scope = backgroundScope)
        nodeManager.setNodes(listOf(destinationNode()))

        controller.sendReaction(emoji = "👍", replyId = 42, contactKey = "0!dest5678", source = null)

        // A deliberate reaction always carries its row's database token; without one, neither the radio nor the
        // store may act.
        assertEquals(0, packetHandler.sentPackets.size)
        assertTrue(packetRepository.insertedReactions.isEmpty())
    }

    @Test
    fun sendReactionOnASupersededSourceSendsAndPersistsNothing() = runTest {
        val controller = createController(scope = backgroundScope)
        nodeManager.setNodes(listOf(destinationNode()))
        val captured = packetRepository.activeSource()
        packetRepository.publishMessageSource(DatabaseSource())

        controller.sendReaction(emoji = "👍", replyId = 42, contactKey = "0!dest5678", source = captured)

        // A switch that completed before the send refuses the captured token outright: the replacement database's
        // colliding packet id is never reached, and nothing transmits either.
        assertEquals(0, packetHandler.sentPackets.size)
        assertTrue(packetRepository.insertedReactions.isEmpty())
    }

    @Test
    fun sendReactionCarriesTheRowTokenToTheRadioSubmit() = runTest {
        val controller = createController(scope = backgroundScope)
        nodeManager.setNodes(listOf(destinationNode()))
        val source = packetRepository.activeSource()

        controller.sendReaction(emoji = "👍", replyId = 42, contactKey = "0!dest5678", source = source)

        // The token rides into the send itself, where the submit re-checks it against the database current at that
        // instant; a switch landing after the pre-send refusal is caught at the radio boundary instead.
        assertEquals(1, packetHandler.sentPackets.size)
        assertEquals(listOf(source), packetHandler.sentAdmittedSources)
    }

    @Test
    fun sendReactionInARetiredConversationSendsAndPersistsNothing() = runTest {
        val controller = createController(scope = backgroundScope)
        nodeManager.setNodes(listOf(destinationNode()))

        controller.sendReaction(
            emoji = "👍",
            replyId = 42,
            contactKey = "~retired^all",
            source = packetRepository.activeSource(),
        )

        // A retired key refuses even under the token that is current right now: a frozen conversation has no live
        // channel to transmit on and no row to attach to.
        assertEquals(0, packetHandler.sentPackets.size)
        assertTrue(packetRepository.insertedReactions.isEmpty())
    }

    @Test
    fun sendReactionRefusesTheInsertWhenTheDatabaseSwitchesMidSend() = runTest {
        val controller = createController(scope = backgroundScope)
        nodeManager.setNodes(listOf(destinationNode()))
        val captured = packetRepository.activeSource()
        // The switch happens while the radio send is suspended: the reaction can neither attach to the replacement
        // database's row nor trigger a second send.
        packetHandler.onSendData = { packetRepository.publishMessageSource(DatabaseSource()) }

        controller.sendReaction(emoji = "👍", replyId = 42, contactKey = "0!dest5678", source = captured)

        assertEquals(1, packetHandler.sentPackets.size)
        assertTrue(packetRepository.insertedReactions.isEmpty())
    }

    @Test
    fun sendReactionDoesNotPersistWhenQueueRejects() = runTest {
        val controller = createController(scope = backgroundScope)
        nodeManager.setNodes(listOf(destinationNode()))
        val rejection = RadioRequestRejectedException("Reaction")
        packetHandler.sendDataFailure = rejection

        val failure =
            assertFailsWith<RadioRequestRejectedException> {
                controller.sendReaction(
                    emoji = "👍",
                    replyId = 42,
                    contactKey = "0!dest5678",
                    source = packetRepository.activeSource(),
                )
            }

        assertSame(rejection, failure)
        assertTrue(packetRepository.insertedReactions.isEmpty())
    }

    @Test
    fun sendReactionFallsBackToQueuedWhenSenderLeavesStatusNull() = runTest {
        val controller = createController(scope = backgroundScope)
        nodeManager.setNodes(listOf(destinationNode()))
        packetHandler.onSendData = { it.status = null }

        controller.sendReaction(
            emoji = "👍",
            replyId = 42,
            contactKey = "0!dest5678",
            source = packetRepository.activeSource(),
        )

        assertEquals(MessageStatus.QUEUED, packetRepository.insertedReactions.single().first.status)
    }

    @Test
    fun setFavoriteSendsTheSdkCommandAndUpdatesState() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val node = Node(num = 99, user = User.Builder().also { wb -> wb.id = "!node99" }.build(), isFavorite = false)
        nodeManager.setNodes(listOf(node))

        controller.setFavorite(99, favorite = true)

        assertEquals(listOf("favorite:99:true"), admin.commands)
        assertTrue(nodeManager.nodeUpdates.isNotEmpty())
    }

    @Test
    fun unfavoritingClearsTheNodesLowBatteryWarning() = runTest {
        val controller = editController(backgroundScope, recordingAdmin())
        val node = Node(num = 99, user = User.Builder().also { wb -> wb.id = "!node99" }.build(), isFavorite = true)
        nodeManager.setNodes(listOf(node))

        controller.setFavorite(99, favorite = false)

        assertTrue(99 in serviceNotifications.lowBatteryCancelled)
    }

    @Test
    fun setFavoriteIsNoOpWhenAlreadyInRequestedState() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val node = Node(num = 99, user = User.Builder().also { wb -> wb.id = "!node99" }.build(), isFavorite = true)
        nodeManager.setNodes(listOf(node))

        controller.setFavorite(99, favorite = true)

        assertTrue(admin.commands.isEmpty())
        assertTrue(nodeManager.nodeUpdates.isEmpty())
    }

    @Test
    fun setIgnoredSendsTheSdkCommandUpdatesStateAndFiltersPackets() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val node = Node(num = 99, user = User.Builder().also { wb -> wb.id = "!node99" }.build(), isIgnored = false)
        nodeManager.setNodes(listOf(node))

        controller.setIgnored(99, ignored = true)
        runCurrent()

        assertEquals(listOf("ignored:99:true"), admin.commands)
        assertTrue(nodeManager.nodeUpdates.isNotEmpty())
        assertTrue(("!node99" to true) in packetRepository.filteredBySenderUpdates)
    }

    @Test
    fun toggleMutedSendsTheSdkCommandAndUpdatesState() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val node = Node(num = 99, user = User.Builder().also { wb -> wb.id = "!node99" }.build(), isMuted = false)
        nodeManager.setNodes(listOf(node))

        controller.toggleMuted(99)

        assertEquals(listOf("muted:99"), admin.commands)
        assertTrue(nodeManager.nodeUpdates.isNotEmpty())
    }

    @Test
    fun nodeCommandsWithoutASessionAreRejectedBeforeTheLocalUpdate() = runTest {
        val controller = editController(backgroundScope, recordingAdmin(), activeSession = null)
        val node = Node(num = 99, user = User.Builder().also { wb -> wb.id = "!node99" }.build(), isFavorite = false)
        nodeManager.setNodes(listOf(node))

        assertFailsWith<RadioRequestRejectedException> { controller.setFavorite(99, favorite = true) }

        assertTrue(nodeManager.nodeUpdates.isEmpty())
    }

    @Test
    fun nodeManagementReturnsEarlyWhenMyNodeNumIsNull() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin, myNodeNum = null)

        controller.setFavorite(99, favorite = true)
        controller.setIgnored(99, ignored = true)
        controller.toggleMuted(99)

        assertTrue(admin.commands.isEmpty())
    }

    @Test
    fun removeByNodenumAlwaysRemovesLocallyAndSendsTheSdkCommandWhenConnected() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        controller.removeByNodenum(nodeNum = 55)
        advanceUntilIdle()

        assertTrue(55 in nodeManager.removedNodeNums)
        assertEquals(listOf("remove:55"), admin.commands)
        assertTrue(nodeManager.cancelledRemovals.isEmpty())
    }

    // Regression: a removal the radio refused left the node suppressed for the rest of the session.
    @Test
    fun removeByNodenumEndsThePendingRemovalWhenTheRadioRefuses() = runTest {
        val admin = recordingAdmin().apply { removeResult = AdminResult.Unauthorized }
        val controller = editController(backgroundScope, admin)

        controller.removeByNodenum(nodeNum = 55)
        advanceUntilIdle()

        assertTrue(55 in nodeManager.cancelledRemovals)
    }

    // Regression: a commit the SDK rethrew escaped as MeshtasticException instead of the transaction failure.
    @Test
    fun editSettingsReportsACommitTheSdkRethrowsAsATransactionFailure() = runTest {
        val admin = recordingAdmin().apply { beforeCommit = { throw MeshtasticException.NotConnected() } }
        val controller = editController(backgroundScope, admin)

        assertFailsWith<EditSettingsTransactionException> { controller.editLocalSettings { setConfig(deviceConfig) } }
    }

    @Test
    fun removeByNodenumRetainsLocalRemovalWithoutASession() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin, activeSession = null)

        controller.removeByNodenum(nodeNum = 55)

        assertTrue(55 in nodeManager.removedNodeNums)
        assertTrue(admin.commands.isEmpty())
    }

    @Test
    fun sendInputEventSendsTheSdkCommandAndIsDroppedWithoutASession() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        controller.sendInputEvent(eventCode = 7)
        radioInterfaceService.setActiveSession(null)
        controller.sendInputEvent(eventCode = 8)

        assertEquals(listOf("input:7"), admin.commands)
    }

    @Test
    fun removeByNodenumRemovesLocallyEvenWhenDisconnected() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin, myNodeNum = null)

        controller.removeByNodenum(nodeNum = 55)

        assertTrue(55 in nodeManager.removedNodeNums)
        assertTrue(admin.commands.isEmpty())
    }

    @Test
    fun postUpdateResetOnlyTargetsTheVerifiedLocalSession() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        controller.factoryResetOn(EDIT_SESSION, destNum = 1234)
        assertEquals(listOf("factoryReset:false"), admin.commands)
        assertTrue(admin.targets.isEmpty())

        assertEquals(AdminResult.NodeUnreachable, controller.factoryResetOn(EDIT_SESSION, destNum = 101))
        radioInterfaceService.setActiveSession(EDIT_SESSION.copy(generation = EDIT_SESSION.generation + 1))
        assertEquals(AdminResult.NodeUnreachable, controller.factoryResetOn(EDIT_SESSION, destNum = 1234))
        radioInterfaceService.setActiveSession(null)
        assertEquals(AdminResult.NodeUnreachable, controller.factoryResetOn(EDIT_SESSION, destNum = 1234))
        assertEquals(listOf("factoryReset:false"), admin.commands)
    }

    @Test
    fun postUpdateResetLinkLossAfterDispatchIsUnconfirmed() = runTest {
        val outcomes =
            listOf<suspend () -> AdminResult<Unit>>(
                { throw MeshtasticException.Transport("reset link dropped after write") },
                { AdminResult.NodeUnreachable },
            )
        for (outcome in outcomes) {
            val admin =
                recordingAdmin().apply {
                    factoryResetHandler = { preserve ->
                        commands += "factoryReset:$preserve"
                        outcome()
                    }
                }
            val controller = editController(backgroundScope, admin)

            assertEquals(AdminResult.Timeout, controller.factoryResetOn(EDIT_SESSION, destNum = 1234))
            assertEquals(
                listOf("factoryReset:false"),
                admin.commands,
                "a post-dispatch link loss is unconfirmed and never retried",
            )
            assertEquals(AdminResult.NodeUnreachable, controller.factoryResetOn(EDIT_SESSION, destNum = 101))
        }
    }

    @Test
    fun postUpdateResetDispatchesOnTheVerifiedSessionAndSessionLossIsUnconfirmed() = runTest {
        val (controller, transport) = resetSdkRadio()
        val reset = async { controller.factoryResetOn(EDIT_SESSION, destNum = 123) }
        runCurrent()

        assertEquals(1, factoryResetPackets(transport).size, "the reset reached the SDK transport once")
        assertFalse(reset.isCompleted, "the reset waits for its routing answer")

        radioInterfaceService.disconnect()
        val result = reset.await()

        assertEquals(
            AdminResult.Timeout,
            result,
            "a transmitted reset whose session closes is unconfirmed, not cancelled",
        )
        assertFalse(reset.isCancelled, "session closure must not cancel the caller")
        assertEquals(1, factoryResetPackets(transport).size, "the reset is never retried or dispatched twice")
    }

    @Test
    fun postUpdateResetCallerCancellationPropagatesWithoutRetry() = runTest {
        val (controller, transport) = resetSdkRadio()
        val reset = async { controller.factoryResetOn(EDIT_SESSION, destNum = 123) }
        runCurrent()
        assertEquals(1, factoryResetPackets(transport).size)

        reset.cancel()
        assertFailsWith<CancellationException> { reset.await() }
        runCurrent()

        assertEquals(1, factoryResetPackets(transport).size, "a cancelled caller never retries the reset")
        assertTrue(radioInterfaceService.isSessionActive(EDIT_SESSION), "cancelling the caller keeps the session")
    }

    @Test
    fun postUpdateResetRefusesAReconnectedClientWhoseLocalNodeChanged() = runTest {
        val transport =
            FakeRadioTransport(
                identity = TransportIdentity("fake:reset-reconnect"),
                autoHandshake = true,
                autoQueueStatus = true,
                nodeNum = 123,
            )
        val client =
            RadioClient.Builder()
                .transport(transport)
                .storage(InMemoryStorageProvider())
                .autoSyncTimeOnConnect(false)
                .coroutineContext(backgroundScope.coroutineContext)
                .rpcTimeout(60.seconds)
                .sendAckTimeout(60.seconds)
                .build()
        val controller =
            createController(
                scope = backgroundScope,
                myNodeNum = 123,
                deviceAddress = EDIT_SESSION.address,
                activeSession = null,
            )
        radioInterfaceService.client = client
        radioInterfaceService.adminApi = null
        radioInterfaceService.sessionActiveResolver = null
        radioInterfaceService.sessionScopeResolver = null
        radioInterfaceService.setActiveSession(EDIT_SESSION, backgroundScope)
        client.connect()
        runCurrent()
        assertEquals(123, client.ownNode.value?.num)

        transport.nodeNum = 456
        client.disconnect()
        runCurrent()
        client.connect()
        runCurrent()
        assertEquals(456, client.ownNode.value?.num)

        assertEquals(AdminResult.NodeUnreachable, controller.factoryResetOn(EDIT_SESSION, destNum = 123))
        assertTrue(factoryResetPackets(transport).isEmpty(), "the reconnected node must not receive the reset")
        assertTrue(radioInterfaceService.isSessionActive(EDIT_SESSION), "the refusal leaves the app session open")
    }

    @Test
    fun postUpdateResetIsRejectedWhenTheVerifiedSessionIsReplacedDuringDispatch() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val sessionScope =
            CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[Job]))
        radioInterfaceService.sessionActiveResolver = null
        radioInterfaceService.sessionScopeResolver = null
        radioInterfaceService.setActiveSession(EDIT_SESSION, sessionScope)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val attempts = mutableListOf<RadioSessionContext?>()
        val submissions = mutableListOf<RadioSessionContext?>()
        admin.factoryResetHandler = { preserve ->
            attempts += radioInterfaceService.activeSession.value
            entered.complete(Unit)
            release.await()
            admin.commands += "factoryReset:$preserve"
            submissions += radioInterfaceService.activeSession.value
            AdminResult.Success(Unit)
        }

        val reset = async { controller.factoryResetOn(EDIT_SESSION, destNum = 1234) }
        runCurrent()
        entered.await()
        // A closes and drains its session work; B is then admitted on the same link before the paused call resumes.
        radioInterfaceService.disconnect()
        val replacement = EDIT_SESSION.copy(generation = EDIT_SESSION.generation + 1)
        radioInterfaceService.setActiveSession(replacement, sessionScope)
        release.complete(Unit)
        val result = reset.await()

        assertEquals(listOf<RadioSessionContext?>(EDIT_SESSION), attempts, "the reset started on the verified session")
        assertEquals(AdminResult.Timeout, result, "a closed session leaves an attempted dispatch unconfirmed")
        assertTrue(submissions.isEmpty(), "the replacement session must never receive the reset")
        assertTrue(admin.commands.isEmpty(), "the paused dispatch was cancelled before submission")
        assertEquals(replacement, radioInterfaceService.activeSession.value)
        sessionScope.cancel()
    }

    @Test
    fun lifecycleCommandsReachTheTargetNodeWithTheirArguments() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        controller.reboot(destNum = 101)
        controller.shutdown(destNum = 101)
        controller.factoryReset(destNum = 101)
        controller.nodedbReset(destNum = 101, preserveFavorites = false)
        controller.setTime(destNum = 101)
        controller.rebootToDfu(nodeNum = 101)

        assertEquals(
            listOf("reboot:5s", "shutdown:5s", "factoryReset:false", "nodeDbReset:false", "time", "dfu"),
            admin.commands,
        )
        assertEquals(List(6) { NodeId(101) }, admin.targets)
    }

    @Test
    fun playRingtoneAsksTheTargetNodeToPlay() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        controller.playRingtone(destNum = 101)
        runCurrent()

        assertEquals(listOf("playRingtone"), admin.commands)
        assertEquals(listOf(NodeId(101)), admin.targets)
    }

    @Test
    fun esp32OtaRequestCarriesTheRebootModeAndFirmwareHash() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val hash = ByteArray(32) { it.toByte() }

        controller.requestRebootOta(destNum = 1234, mode = OTAMode.OTA_BLE.value, hash = hash)
        runCurrent()

        val event = admin.otaEvents.single()
        assertEquals(OTAMode.OTA_BLE, event.reboot_ota_mode)
        assertEquals(hash.toByteString(), event.ota_hash)
        assertTrue(admin.targets.isEmpty())
    }

    /** SDK admin double: records transaction writes and, like the SDK, commits even when the block throws. */
    private class RecordingSdkAdmin : FakeAdminApi() {
        val writes = mutableListOf<String>()
        val targets = mutableListOf<NodeId>()
        var transactions = 0
        var commits = 0
        var commitFailure: AdminResult<Nothing>? = null
        var beforeCommit: suspend () -> Unit = {}

        val commands = mutableListOf<String>()
        val rpcTimeouts = mutableListOf<Duration>()
        var contactResult: AdminResult<Unit> = AdminResult.Success(Unit)
        var factoryResetHandler: (suspend (Boolean) -> AdminResult<Unit>)? = null

        override fun forNode(dest: NodeId): AdminApi = also { targets += dest }

        override fun withRpcTimeout(timeout: Duration): AdminApi = also { rpcTimeouts += timeout }

        override suspend fun getOwner() = read("owner", User.Builder().build())

        override suspend fun getConfig(type: AdminMessage.ConfigType) =
            read("config:${type.value}", Config.Builder().build())

        override suspend fun getModuleConfig(type: AdminMessage.ModuleConfigType) =
            read("module:${type.value}", ModuleConfig.Builder().build())

        override suspend fun getChannel(index: ChannelIndex) = read("channel:${index.raw}", Channel.Builder().build())

        override suspend fun getRingtone() = read("ringtone", "")

        override suspend fun getCannedMessages() = read("canned", "")

        override suspend fun getDeviceConnectionStatus() =
            read("connection", org.meshtastic.proto.DeviceConnectionStatus.Builder().build())

        override suspend fun getDeviceMetadata() =
            read("metadata", org.meshtastic.proto.DeviceMetadata.Builder().build())

        override suspend fun setTime(at: kotlin.time.Instant?) = record("time")

        override suspend fun reboot(after: Duration) = record("reboot:$after")

        override suspend fun shutdown(after: Duration) = record("shutdown:$after")

        override suspend fun factoryReset(preserveBleBonds: Boolean): AdminResult<Unit> {
            val handler = factoryResetHandler
            return if (handler != null) handler(preserveBleBonds) else record("factoryReset:$preserveBleBonds")
        }

        override suspend fun nodeDbReset(preserveFavorites: Boolean) = record("nodeDbReset:$preserveFavorites")

        override suspend fun enterDfuMode() = record("dfu")

        override suspend fun playRingtone() = record("playRingtone")

        val otaEvents = mutableListOf<AdminMessage.OTAEvent>()

        override suspend fun otaRequest(event: AdminMessage.OTAEvent): AdminResult<Unit> {
            otaEvents += event
            return AdminResult.Success(Unit)
        }

        override suspend fun setFixedPosition(position: org.meshtastic.proto.Position) =
            record("fixed_position:${position.latitude_i}")

        override suspend fun removeFixedPosition() = record("remove_fixed_position")

        override suspend fun setRingtone(rtttl: String) = record("ringtone:$rtttl")

        override suspend fun setCannedMessages(messages: String) = record("canned:$messages")

        private fun <T> read(command: String, value: T): AdminResult<T> {
            commands += command
            return AdminResult.Success(value)
        }

        override suspend fun setFavorite(node: NodeId, favorite: Boolean) = record("favorite:${node.raw}:$favorite")

        override suspend fun setIgnored(node: NodeId, ignored: Boolean) = record("ignored:${node.raw}:$ignored")

        override suspend fun toggleMuted(node: NodeId) = record("muted:${node.raw}")

        var removeResult: AdminResult<Unit> = AdminResult.Success(Unit)

        override suspend fun removeNode(node: NodeId): AdminResult<Unit> {
            commands += "remove:${node.raw}"
            return removeResult
        }

        override suspend fun sendInputEvent(event: AdminMessage.InputEvent) = record("input:${event.event_code}")

        override suspend fun addContact(contact: SharedContact): AdminResult<Unit> {
            commands += "contact:${contact.node_num}:${contact.manually_verified}"
            return contactResult
        }

        private fun record(command: String): AdminResult<Unit> {
            commands += command
            return AdminResult.Success(Unit)
        }

        override suspend fun <T> editSettings(block: suspend AdminEdit.() -> T): AdminResult<T> {
            transactions++
            val payload =
                try {
                    recordingEdit.block()
                } catch (failure: Throwable) {
                    commit()
                    throw failure
                }
            commit()
            return commitFailure ?: AdminResult.Success(payload)
        }

        private suspend fun commit() = withContext(NonCancellable) {
            beforeCommit()
            commits++
        }

        private val recordingEdit =
            object : AdminEdit {
                override suspend fun setConfig(config: Config) {
                    writes += "config"
                }

                override suspend fun setModuleConfig(config: ModuleConfig) {
                    writes += "module_config"
                }

                override suspend fun setOwner(user: User) {
                    writes += "owner:${user.long_name}"
                }

                override suspend fun setChannel(channel: Channel) {
                    writes += "channel:${channel.index}"
                }

                override suspend fun setFavorite(node: NodeId, favorite: Boolean) {
                    writes += "favorite"
                }

                override suspend fun setIgnored(node: NodeId, ignored: Boolean) {
                    writes += "ignored"
                }

                override suspend fun setFixedPosition(position: org.meshtastic.proto.Position) {
                    writes += "fixed_position:${position.latitude_i}"
                }

                override suspend fun removeFixedPosition() {
                    writes += "remove_fixed_position"
                }
            }
    }

    private fun editController(
        scope: CoroutineScope,
        admin: RecordingSdkAdmin,
        myNodeNum: Int? = 1234,
        activeSession: RadioSessionContext? = EDIT_SESSION,
    ): RadioControllerImpl {
        val controller = createController(scope = scope, myNodeNum = myNodeNum, activeSession = activeSession)
        radioInterfaceService.adminApi = admin
        return controller
    }

    private fun recordingAdmin() = RecordingSdkAdmin()

    private fun TestScope.hamClient(lora: Config.LoRaConfig? = null): Pair<FakeRadioTransport, RadioClient> {
        val frames =
            listOfNotNull(
                lora?.let { l ->
                    FromRadio.Builder()
                        .also { fr -> fr.config = Config.Builder().also { c -> c.lora = l }.build() }
                        .build()
                        .toFrame()
                },
            )
        val transport =
            FakeRadioTransport(
                identity = TransportIdentity("fake:ham"),
                frames = frames,
                autoHandshake = true,
                autoQueueStatus = true,
                nodeNum = 123,
            )
        val client =
            RadioClient.Builder()
                .transport(transport)
                .storage(InMemoryStorageProvider())
                .autoSyncTimeOnConnect(false)
                .coroutineContext(backgroundScope.coroutineContext)
                .rpcTimeout(60.seconds)
                .sendAckTimeout(60.seconds)
                .build()
        return transport to client
    }

    /** The destination node the reaction tests address. */
    private fun destinationNode() = Node(
        num = 1234,
        user =
        User.Builder()
            .also { wb ->
                wb.id = "!dest5678"
                wb.long_name = "Test"
                wb.short_name = "T"
            }
            .build(),
    )

    private fun hamAdminOf(packet: MeshPacket): AdminMessage? =
        packet.decoded?.takeIf { it.portnum == PortNum.ADMIN_APP }?.let { AdminMessage.ADAPTER.decode(it.payload) }

    private suspend fun TestScope.setHamAcked(
        controller: RadioControllerImpl,
        transport: FakeRadioTransport,
        destNum: Int,
        params: HamParameters,
    ): AdminResult<Unit> {
        val result = async { controller.setHamMode(destNum, params) }
        runCurrent()
        transport
            .outboundPackets()
            .lastOrNull { hamAdminOf(it)?.set_ham_mode != null }
            ?.let { transport.injectRoutingAck(it.id) }
        runCurrent()
        return result.await()
    }

    private fun channel(index: Int, role: Channel.Role) = Channel.Builder()
        .also { wb ->
            wb.index = index
            wb.role = role
            wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "Ch$index" }.build()
        }
        .build()

    private val committedOwner =
        User.Builder()
            .also { wb ->
                wb.id = "!000004d2"
                wb.long_name = "Committed owner"
            }
            .build()

    private val deviceConfig = Config.Builder().also { wb -> wb.device = Config.DeviceConfig.Builder().build() }.build()

    private val statusModuleConfig =
        ModuleConfig.Builder()
            .also { wb ->
                wb.statusmessage =
                    ModuleConfig.StatusMessageConfig.Builder().also { wb -> wb.node_status = "Ready" }.build()
            }
            .build()

    @Test
    fun editLocalSettingsWritesChannelsInOrderWithoutMirroringThemLocally() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        controller.editLocalSettings {
            setChannel(channel(0, Channel.Role.PRIMARY))
            setChannel(channel(1, Channel.Role.SECONDARY))
        }
        advanceUntilIdle()

        assertEquals(listOf("channel:0", "channel:1"), admin.writes)
        assertEquals(1, admin.commits)
        assertTrue(admin.targets.isEmpty())
        // The batch operation owns the complete slot set and reconciles it after the transaction.
        assertTrue(radioConfigRepository.channelSettingsUpdates.isEmpty())
    }

    @Test
    fun editLocalSettingsLeavesConfigAndOwnerToTheSdkAndProjectsTheFixedPositionAfterTheCommit() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val fixedPosition = Position(latitude = 47.6, longitude = -122.3, altitude = 42)
        admin.beforeCommit = {
            assertTrue(nodeManager.receivedPositions.isEmpty())
        }

        controller.editLocalSettings {
            setOwner(committedOwner)
            setConfig(deviceConfig)
            setModuleConfig(statusModuleConfig)
            setFixedPosition(fixedPosition)
        }
        advanceUntilIdle()

        assertEquals(1, admin.commits)
        assertEquals(1, nodeManager.receivedPositions.count { it.fromNum == 1234 && it.myNodeNum == 1234 })
        // The SDK reports the committed local config, module config and owner as session events.
        assertTrue(nodeManager.receivedUsers.isEmpty())
        assertTrue(nodeManager.nodeStatusUpdates.isEmpty())
        assertNull(radioConfigRepository.lastSetLocalConfig)
        assertNull(radioConfigRepository.lastSetModuleConfig)
    }

    @Test
    fun editSettingsRetainsInterleavedStagedProjections() = runTest {
        val controller = editController(backgroundScope, recordingAdmin())

        controller.editSettings(destNum = 99) {
            coroutineScope {
                launch { setOwner(committedOwner) }
                launch { setFixedPosition(Position(latitude = 47.6, longitude = -122.3, altitude = 42)) }
            }
        }
        advanceUntilIdle()

        assertEquals(1, nodeManager.receivedUsers.count { it.fromNum == 99 && it.user == committedOwner })
        assertEquals(1, nodeManager.receivedPositions.count { it.fromNum == 99 && it.myNodeNum == 1234 })
    }

    @Test
    fun editSettingsRemovesFixedPositionWithoutProjectingZero() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        controller.editLocalSettings {
            setFixedPosition(Position(latitude = 0.0, longitude = 0.0, altitude = 0, time = 1, satellitesInView = 9))
        }
        advanceUntilIdle()

        assertEquals(listOf("remove_fixed_position"), admin.writes)
        assertTrue(nodeManager.receivedPositions.isEmpty())
    }

    @Test
    fun editSettingsRejectsFixedPositionBeforeWritingItWhenLocalNodeIsUnavailable() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin, myNodeNum = null)

        assertFailsWith<LocalNodeUnavailableException> {
            controller.editSettings(destNum = 99) {
                setFixedPosition(Position(latitude = 47.6, longitude = -122.3, altitude = 42))
            }
        }

        assertTrue(admin.writes.isEmpty())
        assertEquals(1, admin.commits)
        assertTrue(nodeManager.receivedPositions.isEmpty())
    }

    @Test
    fun editSettingsContinuesProjectionsAfterOneFails() = runTest {
        val controller = editController(backgroundScope, recordingAdmin())
        nodeManager.onHandleReceivedUser = { throw IllegalStateException("projection failed") }

        controller.editSettings(destNum = 99) {
            setOwner(committedOwner)
            setFixedPosition(Position(latitude = 47.6, longitude = -122.3, altitude = 42))
        }
        advanceUntilIdle()

        assertEquals(1, nodeManager.receivedPositions.count { it.fromNum == 99 && it.myNodeNum == 1234 })
    }

    @Test
    fun editSettingsDiscardsStagedLocalProjectionsWhenTheCommitFails() = runTest {
        val admin = recordingAdmin().apply { commitFailure = AdminResult.Timeout }
        val controller = editController(backgroundScope, admin)

        assertFailsWith<EditSettingsTransactionException> {
            controller.editLocalSettings {
                setOwner(committedOwner)
                setConfig(deviceConfig)
                setModuleConfig(statusModuleConfig)
                setFixedPosition(Position(latitude = 1.0, longitude = 2.0, altitude = 3))
            }
        }
        advanceUntilIdle()

        assertTrue(nodeManager.receivedUsers.isEmpty())
        assertTrue(nodeManager.nodeStatusUpdates.isEmpty())
        assertTrue(nodeManager.receivedPositions.isEmpty())
        assertNull(radioConfigRepository.lastSetLocalConfig)
        assertNull(radioConfigRepository.lastSetModuleConfig)
    }

    @Test
    fun editSettingsRethrowsABlockFailureAfterCommittingAndDiscardsProjections() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val blockFailure = IllegalArgumentException("transaction failed after writes")

        val failure =
            assertFailsWith<IllegalArgumentException> {
                controller.editLocalSettings {
                    setOwner(committedOwner)
                    setConfig(deviceConfig)
                    throw blockFailure
                }
            }
        advanceUntilIdle()

        assertSame(blockFailure, failure)
        assertEquals(1, admin.commits)
        assertTrue(nodeManager.receivedUsers.isEmpty())
        assertNull(radioConfigRepository.lastSetLocalConfig)
    }

    @Test
    fun editSettingsAddressesARemoteNodeAndProjectsOnlyItsOwner() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)

        controller.editSettings(destNum = 99) {
            setOwner(committedOwner)
            setConfig(deviceConfig)
        }
        advanceUntilIdle()

        assertEquals(listOf(NodeId(99)), admin.targets)
        assertEquals(1, nodeManager.receivedUsers.count { it.fromNum == 99 && it.user == committedOwner })
        assertNull(radioConfigRepository.lastSetLocalConfig)
    }

    @Test
    fun editSettingsSkipsProjectionsWhenTheSessionEndsDuringTheCommit() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        admin.beforeCommit = { radioInterfaceService.setActiveSession(null) }

        controller.editLocalSettings { setFixedPosition(Position(latitude = 47.6, longitude = -122.3, altitude = 42)) }
        advanceUntilIdle()

        assertEquals(1, admin.commits)
        assertTrue(nodeManager.receivedPositions.isEmpty())
    }

    @Test
    fun editSettingsFailsWithoutAnActiveSession() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin, activeSession = null)

        assertFailsWith<EditSettingsTransactionException> { controller.editLocalSettings { setConfig(deviceConfig) } }

        assertEquals(0, admin.transactions)
    }

    @Test
    fun editLocalSettingsFailsBeforeBeginWhenNodeIdentityIsUnknown() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin, myNodeNum = null)

        assertFailsWith<LocalNodeUnavailableException> { controller.editLocalSettings {} }

        assertEquals(0, admin.transactions)
    }

    @Test
    fun editSettingsCommitsWhenTheCallerIsCancelled() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val blockStarted = CompletableDeferred<Unit>()
        val keepBlockOpen = CompletableDeferred<Unit>()

        val job = launch {
            controller.editLocalSettings {
                setOwner(committedOwner)
                blockStarted.complete(Unit)
                keepBlockOpen.await()
            }
        }
        blockStarted.await()
        job.cancel(CancellationException("cancel settings transaction"))
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(1, admin.commits)
        assertTrue(nodeManager.receivedUsers.isEmpty())
    }

    @Test
    fun importContactSendsTheSdkCommandAndUpdatesNodeManager() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        // A QR-scanned contact arrives with manually_verified = false (proto default).
        val contact =
            SharedContact.Builder()
                .also { wb ->
                    wb.node_num = 42
                    wb.user =
                        User.Builder()
                            .also { wb ->
                                wb.id = "!0000002a"
                                wb.long_name = "Test"
                                wb.public_key = TEST_PUBLIC_KEY
                            }
                            .build()
                }
                .build()

        controller.importContact(contact)

        // The verification state encoded by the sharer is honored as-is, not forced to true.
        assertEquals(listOf("contact:42:false"), admin.commands)
        assertTrue(nodeManager.receivedUsers.any { it.fromNum == 42 && !it.manuallyVerified && it.session == null })
    }

    @Test
    fun importContactPreservesEncodedVerificationState() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        // A contact shared as already verified stays verified on import.
        val contact =
            SharedContact.Builder()
                .also { wb ->
                    wb.node_num = 42
                    wb.user =
                        User.Builder()
                            .also { wb ->
                                wb.id = "!0000002a"
                                wb.long_name = "Test"
                                wb.public_key = TEST_PUBLIC_KEY
                            }
                            .build()
                    wb.manually_verified = true
                }
                .build()

        controller.importContact(contact)

        assertEquals(listOf("contact:42:true"), admin.commands)
        assertTrue(nodeManager.receivedUsers.any { it.fromNum == 42 && it.manuallyVerified && it.session == null })
    }

    private fun hamParams(longName: String? = null) = HamParameters.Builder()
        .also { wb ->
            wb.call_sign = "KK7ABC"
            wb.short_name = "KK7A"
            if (longName != null) wb.long_name = longName
        }
        .build()

    private fun TestScope.connectedHam(
        lora: Config.LoRaConfig?,
        myNodeNum: Int = 123,
    ): Triple<RadioControllerImpl, FakeRadioTransport, RadioClient> {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin, myNodeNum = myNodeNum)
        val (transport, client) = hamClient(lora = lora)
        radioInterfaceService.client = client
        return Triple(controller, transport, client)
    }

    private suspend fun TestScope.resetSdkRadio(): Pair<RadioControllerImpl, FakeRadioTransport> {
        val (transport, client) = hamClient()
        val controller =
            createController(
                scope = backgroundScope,
                myNodeNum = 123,
                deviceAddress = EDIT_SESSION.address,
                activeSession = null,
            )
        radioInterfaceService.client = client
        radioInterfaceService.adminApi = null
        radioInterfaceService.sessionActiveResolver = null
        radioInterfaceService.sessionScopeResolver = null
        radioInterfaceService.setActiveSession(EDIT_SESSION, backgroundScope)
        client.connect()
        runCurrent()
        return controller to transport
    }

    private fun factoryResetPackets(transport: FakeRadioTransport): List<MeshPacket> =
        transport.outboundPackets().filter { hamAdminOf(it)?.factory_reset_device == 1 }

    // Regression: sending the caller's zero tx_power/frequency instead of the radio's LoRa values.
    // Oracle: firmware AdminModule.cpp:1942-1943 applies both verbatim.
    @Test
    fun setHamModeEchoesTheLiveSdkLoraValues() = runTest {
        val (controller, transport, client) =
            connectedHam(
                Config.LoRaConfig.Builder()
                    .also { wb ->
                        wb.tx_power = 20
                        wb.override_frequency = 915.5f
                    }
                    .build(),
            )
        client.connect()
        runCurrent()
        val existingUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!0000007b"
                    wb.long_name = "Old Name"
                    wb.short_name = "OLD"
                }
                .build()
        nodeManager.setNodes(listOf(Node(num = 123, user = existingUser)))

        setHamAcked(controller, transport, 123, hamParams(longName = "Attic Heltec"))

        val ham = assertNotNull(transport.outboundPackets().mapNotNull { hamAdminOf(it)?.set_ham_mode }.lastOrNull())
        assertEquals("KK7ABC", ham.call_sign)
        assertEquals("KK7A", ham.short_name)
        assertEquals("Attic Heltec", ham.long_name)
        assertEquals(20, ham.tx_power)
        assertEquals(915.5f, ham.frequency)
        // The optimistic name has to match what firmware composes, or the node reads as renamed until its NodeInfo
        // lands and silently corrects it.
        val projected =
            existingUser
                .newBuilder()
                .also { wb ->
                    wb.long_name = "KK7ABC//Attic Heltec"
                    wb.short_name = "KK7A"
                    wb.is_licensed = true
                }
                .build()
        assertTrue(
            nodeManager.receivedUsers.any {
                it.fromNum == 123 && it.user == projected && it.channel == 0 && !it.manuallyVerified
            },
        )
    }

    @Test
    fun setHamModeWithoutALongNameNamesTheNodeAfterTheCallSignAlone() = runTest {
        val (controller, transport, client) = connectedHam(Config.LoRaConfig.Builder().build())
        client.connect()
        runCurrent()
        val existingUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!0000007b"
                    wb.long_name = "Old Name"
                    wb.short_name = "OLD"
                }
                .build()
        nodeManager.setNodes(listOf(Node(num = 123, user = existingUser)))

        setHamAcked(controller, transport, 123, hamParams())

        // long_name is optional: firmware leaves the bare call sign rather than a dangling "//".
        val projected =
            existingUser
                .newBuilder()
                .also { wb ->
                    wb.long_name = "KK7ABC"
                    wb.short_name = "KK7A"
                    wb.is_licensed = true
                }
                .build()
        assertTrue(
            nodeManager.receivedUsers.any {
                it.fromNum == 123 && it.user == projected && it.channel == 0 && !it.manuallyVerified
            },
        )
    }

    // Regression: with no LoRa config in the SDK, zeros were sent and firmware applied them verbatim (AdminModule.cpp).
    @Test
    fun setHamModeWithNoLoraConfigInTheSdkFailsBadRequestAndWritesNothing() = runTest {
        val (controller, transport, client) = connectedHam(lora = null)
        client.connect()
        runCurrent()
        nodeManager.setNodes(emptyList())

        val result = controller.setHamMode(123, hamParams())

        assertEquals(AdminResult.Failed(Routing.Error.BAD_REQUEST), result)
        assertTrue(transport.outboundPackets().none { hamAdminOf(it)?.set_ham_mode != null })
        assertTrue(nodeManager.receivedUsers.isEmpty())
    }

    // Regression: a ham send to a node absent from the node DB must still seed a user from the proto defaults.
    @Test
    fun setHamModeForAnUnknownNodeSeedsTheUserFromTheHamParameters() = runTest {
        val (controller, transport, client) = connectedHam(Config.LoRaConfig.Builder().build())
        client.connect()
        runCurrent()
        nodeManager.setNodes(emptyList())

        setHamAcked(controller, transport, 123, hamParams())

        val projected =
            User.Builder()
                .also { wb ->
                    wb.long_name = "KK7ABC"
                    wb.short_name = "KK7A"
                    wb.is_licensed = true
                }
                .build()
        assertTrue(
            nodeManager.receivedUsers.any {
                it.fromNum == 123 && it.user == projected && it.channel == 0 && !it.manuallyVerified
            },
        )
    }

    // Regression: dropping the local-only guard sends ham mode to a remote node.
    @Test
    fun setHamModeIgnoresRemoteDestinations() = runTest {
        val (controller, transport, client) =
            connectedHam(
                Config.LoRaConfig.Builder()
                    .also { wb ->
                        wb.tx_power = 20
                        wb.override_frequency = 915.5f
                    }
                    .build(),
            )
        client.connect()
        runCurrent()

        controller.setHamMode(456, hamParams())
        runCurrent()

        assertTrue(transport.outboundPackets().none { hamAdminOf(it)?.set_ham_mode != null })
        assertTrue(nodeManager.receivedUsers.isEmpty())
    }

    // Regression: a null client treated as success would show the user as licensed on a radio that was never told.
    @Test
    fun setHamModeWithoutASessionIsUnreachableAndProjectsNothing() = runTest {
        nodeManager.setNodes(emptyList())
        val controller = editController(backgroundScope, recordingAdmin(), myNodeNum = 123, activeSession = null)

        val result = controller.setHamMode(123, hamParams())

        assertEquals(AdminResult.NodeUnreachable, result)
        assertTrue(nodeManager.receivedUsers.isEmpty())
    }

    @Test
    fun importContactReturnsEarlyWhenDisconnected() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin, myNodeNum = null)
        val contact =
            SharedContact.Builder()
                .also { wb ->
                    wb.node_num = 42
                    wb.user = User.Builder().also { wb -> wb.id = "!0000002a" }.build()
                }
                .build()

        controller.importContact(contact)

        assertTrue(admin.commands.isEmpty())
    }

    @Test
    fun sendSharedContactRejectsNodeWithNoPublicKey() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val nodeNum = 321
        val user =
            User.Builder()
                .also { wb ->
                    wb.id = NodeAddress.numToDefaultId(nodeNum)
                    wb.long_name = "Heard Only"
                    wb.short_name = "HO"
                }
                .build()
        nodeRepository.setNodes(listOf(Node(num = nodeNum, user = user)))

        val result = controller.sendSharedContact(nodeNum)

        assertFalse(result)
        assertTrue(admin.commands.isEmpty())
    }

    @Test
    fun importContactRejectsEmptyPublicKey() = runTest {
        val admin = recordingAdmin()
        val controller = editController(backgroundScope, admin)
        val contact =
            SharedContact.Builder()
                .also { wb ->
                    wb.node_num = 42
                    wb.user =
                        User.Builder()
                            .also { wb ->
                                wb.id = "!0000002a"
                                wb.long_name = "Test"
                            }
                            .build()
                }
                .build()

        controller.importContact(contact)

        assertTrue(admin.commands.isEmpty())
        assertTrue(nodeManager.receivedUsers.isEmpty())
    }
}
