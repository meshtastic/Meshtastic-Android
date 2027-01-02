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
package org.meshtastic.core.data.manager

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.repository.NodeRestartTracker
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.location.FakeMeshLocationManager
import org.meshtastic.core.testing.mqtt.FakeMqttManager
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakePacketHandler
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakeAppWidgetUpdater
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.platform.FakeMeshWorkerManager
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.radio.FakeHistoryManager
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.core.testing.support.CapturingLogWriter
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.LocalStats
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.Telemetry
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.RadioClient
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class MeshConnectionManagerImplTest {
    private lateinit var radioInterfaceService: FakeRadioInterfaceService
    private lateinit var serviceRepository: FakeServiceRepository

    private lateinit var serviceNotifications: FakeMeshNotificationManager
    private lateinit var uiPrefs: FakeUiPrefs
    private lateinit var packetHandler: FakePacketHandler
    private lateinit var nodeRepository: FakeNodeRepository
    private lateinit var locationManager: FakeMeshLocationManager
    private lateinit var mqttManager: FakeMqttManager
    private lateinit var historyManager: FakeHistoryManager
    private lateinit var radioConfigRepository: FakeRadioConfigRepository

    /** Each call to the radio's session client, in order; [sessionClient] answers it. */
    private var clientRequests = 0
    private var sessionClient: (attempt: Int) -> RadioClient? = { null }
    private lateinit var nodeManager: FakeNodeManager
    private lateinit var analytics: FakePlatformAnalytics
    private lateinit var packetRepository: FakePacketRepository
    private lateinit var workerManager: FakeMeshWorkerManager
    private lateinit var appWidgetUpdater: FakeAppWidgetUpdater

    private val dataPacket =
        DataPacket(id = 456, time = 0L, to = "0", from = "0", bytes = null, dataType = 0).apply {
            status = MessageStatus.QUEUED
        }

    private val activeSession = RadioSessionContext(1, "tnode")

    private lateinit var testDispatcher: TestDispatcher

    private lateinit var manager: MeshConnectionManagerImpl

    @BeforeTest
    fun setUp() {
        radioInterfaceService = FakeRadioInterfaceService()
        serviceRepository = FakeServiceRepository()
        serviceNotifications = FakeMeshNotificationManager()
        uiPrefs = FakeUiPrefs()
        packetHandler = FakePacketHandler()
        nodeRepository = FakeNodeRepository()
        locationManager = FakeMeshLocationManager()
        mqttManager = FakeMqttManager()
        historyManager = FakeHistoryManager()
        radioConfigRepository = FakeRadioConfigRepository()
        clientRequests = 0
        sessionClient = { null }
        nodeManager = FakeNodeManager()
        analytics = FakePlatformAnalytics()
        packetRepository = FakePacketRepository()
        workerManager = FakeMeshWorkerManager()
        appWidgetUpdater = FakeAppWidgetUpdater()

        testDispatcher = UnconfinedTestDispatcher()
        radioInterfaceService.setActiveSession(activeSession)
        radioInterfaceService.sessionActiveResolver = { session ->
            radioInterfaceService.activeSession.value == session
        }
        radioInterfaceService.clientForSessionOverride = { sessionClient(++clientRequests) }
    }

    private fun createManager(scope: CoroutineScope): MeshConnectionManagerImpl = MeshConnectionManagerImpl(
        radioInterfaceService,
        serviceRepository,
        serviceNotifications,
        uiPrefs,
        packetHandler,
        nodeRepository,
        locationManager,
        mqttManager,
        historyManager,
        radioConfigRepository,
        nodeManager,
        analytics,
        packetRepository,
        workerManager,
        appWidgetUpdater,
        scope.asServiceScope(),
        NodeRestartTracker(scope),
    )

    @AfterTest
    fun tearDown() {
        CapturingLogWriter.uninstall()
    }

    @Test
    fun `Disconnected state stops services`() = runTest(testDispatcher) {
        manager = createManager(backgroundScope)
        serviceRepository.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()
        val locationStops = locationManager.stopCount
        val mqttStops = mqttManager.stopCount

        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        advanceUntilIdle()

        assertTrue(locationManager.stopCount > locationStops, "location stopped on disconnect")
        assertTrue(mqttManager.stopCount > mqttStops, "mqtt stopped on disconnect")
    }

    @Test
    fun `a link that drops into a reconnect stops services`() = runTest(testDispatcher) {
        manager = createManager(backgroundScope)
        serviceRepository.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()
        val locationStops = locationManager.stopCount
        val mqttStops = mqttManager.stopCount

        serviceRepository.setConnectionState(
            ConnectionState.Reconnecting(MeshtasticException.Transport("link lost"), attempt = 1),
        )
        advanceUntilIdle()

        assertTrue(locationManager.stopCount > locationStops, "location stopped on reconnect")
        assertTrue(mqttManager.stopCount > mqttStops, "mqtt stopped on reconnect")
    }

    @Test
    fun `Disconnected state clears the stale noise floor`() = runTest(testDispatcher) {
        // localStats only overwrites on a fresh local_stats telemetry packet, so a stale reading from the previous
        // radio would otherwise silently blend into the next radio's signal-quality rating until it reports its
        // own.
        manager = createManager(backgroundScope)
        serviceRepository.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()
        nodeRepository.updateLocalStats(LocalStats.Builder().also { wb -> wb.noise_floor = -70 }.build())

        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        advanceUntilIdle()

        assertEquals(
            LocalStats.Builder().build(),
            nodeRepository.localStats.value,
            "Disconnect should reset to \"no reading yet\"",
        )
    }

    @Test
    fun `onRadioConfigLoaded enqueues queued packets`() = runTest(testDispatcher) {
        manager = createManager(backgroundScope)
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 456L)
        packetRepository.seedPacket(packetId, contactKey = "0", packet = dataPacket)

        manager.onRadioConfigLoaded()
        advanceUntilIdle()

        // The reconnect handoff must carry exactly the row the repository enumerated: its identity and its
        // persisted
        // owner token, not merely some nonempty binding.
        val expected = packetRepository.getQueuedPackets().single()
        assertEquals(listOf(expected.id), workerManager.enqueuedSendMessages)
        assertEquals(listOf<String?>(expected.ownerToken), workerManager.enqueuedSendOwners)
    }

    @Test
    fun `onNodeDbReady starts MQTT and requests history`() = runTest(testDispatcher) {
        val moduleConfig =
            LocalModuleConfig.Builder()
                .also { wb ->
                    wb.mqtt =
                        ModuleConfig.MQTTConfig.Builder()
                            .also { wb ->
                                wb.enabled = true
                                wb.proxy_to_client_enabled = true
                            }
                            .build()
                    wb.store_forward =
                        ModuleConfig.StoreForwardConfig.Builder().also { wb -> wb.enabled = true }.build()
                }
                .build()
        radioConfigRepository.setLocalModuleConfigDirect(moduleConfig)
        nodeManager.setMyNodeNum(123)

        manager = createManager(backgroundScope)
        serviceRepository.setConnectionState(ConnectionState.Connected)
        manager.onNodeDbReady()
        advanceUntilIdle()

        assertTrue(FakeMqttManager.ProxyStart(true, true) in mqttManager.proxyStarts, "MQTT proxy started enabled")
        assertTrue(historyManager.replayRequests.isNotEmpty(), "history replay was requested")
    }

    @Test
    fun `onNodeDbReady passes the MQTT enabled and proxy flags in order`() = runTest(testDispatcher) {
        val moduleConfig =
            LocalModuleConfig.Builder()
                .also { wb ->
                    wb.mqtt =
                        ModuleConfig.MQTTConfig.Builder()
                            .also { mb ->
                                mb.enabled = true
                                mb.proxy_to_client_enabled = false
                            }
                            .build()
                }
                .build()
        radioConfigRepository.setLocalModuleConfigDirect(moduleConfig)
        nodeManager.setMyNodeNum(123)

        manager = createManager(backgroundScope)
        serviceRepository.setConnectionState(ConnectionState.Connected)
        manager.onNodeDbReady()
        advanceUntilIdle()

        assertEquals(
            listOf(FakeMqttManager.ProxyStart(enabled = true, proxyToClientEnabled = false)),
            mqttManager.proxyStarts,
        )
    }

    @Test
    fun `onNodeDbReady skips history when its session closes while config loads`() = runTest(testDispatcher) {
        val delayedModuleConfig = MutableSharedFlow<LocalModuleConfig>()
        radioConfigRepository.moduleConfigFlowOverride = delayedModuleConfig
        nodeManager.setMyNodeNum(123)

        manager = createManager(backgroundScope)
        serviceRepository.setConnectionState(ConnectionState.Connected)
        manager.onNodeDbReady()
        runCurrent()
        assertTrue(
            delayedModuleConfig.subscriptionCount.value >= 2,
            "MQTT and history collectors must be active; additional collectors are allowed",
        )
        radioInterfaceService.setActiveSession(null)
        delayedModuleConfig.emit(
            LocalModuleConfig.Builder()
                .also { wb ->
                    wb.store_forward =
                        ModuleConfig.StoreForwardConfig.Builder().also { wb -> wb.enabled = true }.build()
                }
                .build(),
        )
        runCurrent()

        assertTrue(historyManager.replayRequests.isEmpty(), "no history replay once its session closed")
    }

    @Test
    fun `onNodeDbReady retains owned requests until queue admission opens`() = runTest(testDispatcher) {
        var historyAttempts = 0
        val admittedSessions = mutableListOf<RadioSessionContext>()
        radioConfigRepository.setLocalModuleConfigDirect(
            LocalModuleConfig.Builder()
                .also { wb ->
                    wb.store_forward =
                        ModuleConfig.StoreForwardConfig.Builder().also { wb -> wb.enabled = true }.build()
                }
                .build(),
        )
        // Both telemetry requests find no session client on their first attempt and one on their retry.
        var sdk: SdkClientFixture? = null
        sessionClient = { attempt -> if (attempt <= 2) null else sdk?.client }
        historyManager.onReplayRequested = { request ->
            admittedSessions += request.session
            historyAttempts++
            if (historyAttempts == 1) throw RadioRequestRejectedException("test history replay")
        }
        nodeManager.setMyNodeNum(123)

        manager = createManager(backgroundScope)
        serviceRepository.setConnectionState(ConnectionState.Connected)
        manager.onNodeDbReady()
        runCurrent()
        sdk = sdkClientFixture(123)
        advanceTimeBy(
            (
                MeshConnectionManagerImpl.postHandshakeAdmissionRetryDelay(1) +
                    MeshConnectionManagerImpl.postHandshakeAdmissionRetryDelay(2)
                )
                .inWholeMilliseconds,
        )
        runCurrent()

        assertEquals(2, historyAttempts)
        assertEquals(4, clientRequests)
        assertEquals(setOf(RadioSessionContext(1, "tnode")), admittedSessions.toSet())
        checkNotNull(sdk).client.disconnect()
    }

    @Test
    fun `our phone fix goes to our own node at background priority with its time and precision`() = runTest {
        nodeManager.setMyNodeNum(123)
        manager = createManager(backgroundScope)
        nodeRepository.setMyNodeInfo(MyNodeInfo(123, true, null, null, 0, false, null))
        runCurrent()
        val sdk = sdkClientFixture(123)
        sessionClient = { sdk.client }
        val fix =
            Position.Builder()
                .also { wb ->
                    wb.latitude_i = 515_000_000
                    wb.longitude_i = -1_250_000
                    wb.time = 1_700_000_000
                    wb.precision_bits = 13
                }
                .build()

        assertTrue(checkNotNull(locationManager.sendPosition)(fix))
        runCurrent()

        val sent = sdk.transport.outboundPackets().single { it.decoded?.portnum == PortNum.POSITION_APP }
        assertEquals(123, sent.to)
        assertEquals(MeshPacket.Priority.BACKGROUND, sent.priority)
        assertEquals(fix, Position.ADAPTER.decode(checkNotNull(sent.decoded).payload))
        val received = nodeManager.receivedPositions.single()
        assertEquals(123, received.fromNum)
        assertEquals(123, received.myNodeNum)
        assertEquals(fix, received.position)
        sdk.client.disconnect()
    }

    @Test
    fun `an unanswered post-handshake telemetry request is sent again`() = runTest {
        nodeManager.setMyNodeNum(123)
        val sdk = sdkClientFixture(123)
        sessionClient = { sdk.client }
        manager = createManager(backgroundScope)
        // Let the manager's transport-state bridge publish its initial Disconnected first.
        runCurrent()
        serviceRepository.setConnectionState(ConnectionState.Connected)

        manager.onNodeDbReady()
        runCurrent()
        // Past the SDK's 30 s RPC timeout and the first admission retry delay.
        advanceTimeBy(31_000 + MeshConnectionManagerImpl.postHandshakeAdmissionRetryDelay(1).inWholeMilliseconds)
        runCurrent()

        val localStatsRequests =
            sdk.transport.outboundPackets().count { packet ->
                packet.decoded?.portnum == PortNum.TELEMETRY_APP &&
                    Telemetry.ADAPTER.decode(checkNotNull(packet.decoded).payload).local_stats != null
            }
        assertEquals(2, localStatsRequests)
        sdk.client.disconnect()
    }

    @Test
    fun `post-handshake admission retries stop when the session closes`() = runTest(testDispatcher) {
        // No session client: both telemetry requests are refused on every attempt.
        nodeManager.setMyNodeNum(123)

        manager = createManager(backgroundScope)
        serviceRepository.setConnectionState(ConnectionState.Connected)
        manager.onNodeDbReady()
        runCurrent()
        assertEquals(2, clientRequests)

        radioInterfaceService.setActiveSession(null)
        advanceTimeBy(
            (1 until MeshConnectionManagerImpl.MAX_POST_HANDSHAKE_ADMISSION_ATTEMPTS).sumOf { rejectionCount ->
                MeshConnectionManagerImpl.postHandshakeAdmissionRetryDelay(rejectionCount).inWholeMilliseconds
            },
        )
        runCurrent()

        assertEquals(2, clientRequests, "a closed session must not keep retrying admission")
    }

    @Test
    fun `post-handshake admission retries stop at the attempt cap`() = runTest(testDispatcher) {
        // No session client: both telemetry requests are refused on every attempt.
        nodeManager.setMyNodeNum(123)

        manager = createManager(backgroundScope)
        serviceRepository.setConnectionState(ConnectionState.Connected)
        manager.onNodeDbReady()
        runCurrent()

        val retryWindowMillis =
            (1 until MeshConnectionManagerImpl.MAX_POST_HANDSHAKE_ADMISSION_ATTEMPTS).sumOf { rejectionCount ->
                MeshConnectionManagerImpl.postHandshakeAdmissionRetryDelay(rejectionCount).inWholeMilliseconds
            }
        advanceTimeBy(retryWindowMillis)
        runCurrent()

        assertEquals(2 * MeshConnectionManagerImpl.MAX_POST_HANDSHAKE_ADMISSION_ATTEMPTS, clientRequests)

        advanceTimeBy(
            MeshConnectionManagerImpl.postHandshakeAdmissionRetryDelay(
                MeshConnectionManagerImpl.MAX_POST_HANDSHAKE_ADMISSION_ATTEMPTS,
            )
                .inWholeMilliseconds,
        )
        runCurrent()

        assertEquals(
            2 * MeshConnectionManagerImpl.MAX_POST_HANDSHAKE_ADMISSION_ATTEMPTS,
            clientRequests,
            "no attempt past the cap",
        )
    }
}
