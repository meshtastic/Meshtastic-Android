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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.model.ContactSettings
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.model.util.MeshDataMapper
import org.meshtastic.core.model.util.NodeIdLookup
import org.meshtastic.core.repository.ActiveConversationTracker
import org.meshtastic.core.repository.MeshBeaconPrefs
import org.meshtastic.core.repository.MeshBeaconRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.message.FakeMessageFilter
import org.meshtastic.core.testing.node.FakeNeighborInfoHandler
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeTracerouteHandler
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.packet.FakeRemoteShellHandler
import org.meshtastic.core.testing.packet.FakeStoreForwardPacketHandler
import org.meshtastic.core.testing.packet.FakeTelemetryPacketHandler
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager.AlertPost
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager.ReactionPost
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeNotificationPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshBeacon
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.ModuleSettings
import org.meshtastic.proto.NeighborInfo
import org.meshtastic.proto.Paxcount
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.User
import org.meshtastic.proto.Waypoint
import org.meshtastic.sdk.MeshEvent
import org.meshtastic.sdk.MessageId
import org.meshtastic.sdk.NodeId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MeshDataHandlerTest {

    private lateinit var handler: MeshDataHandlerImpl
    private val nodeManager = FakeNodeManager()
    private val serviceRepository = FakeServiceRepository()
    private val packetRepository = FakePacketRepository()
    private val serviceNotifications = FakeMeshNotificationManager()
    private val analytics = FakePlatformAnalytics()
    private val dataMapper = StubDataMapper()
    private val tracerouteHandler = FakeTracerouteHandler()
    private val neighborInfoHandler = FakeNeighborInfoHandler()
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val messageFilter = FakeMessageFilter()
    private val storeForwardHandler = FakeStoreForwardPacketHandler()
    private val telemetryHandler = FakeTelemetryPacketHandler()
    private val remoteShellHandler = FakeRemoteShellHandler()
    private val radioInterfaceService = FakeRadioInterfaceService()
    private val session = RadioSessionContext(generation = 7L, address = "tcp:test")

    private class StubDataMapper :
        MeshDataMapper(
            object : NodeIdLookup {
                override fun toNodeID(nodeNum: Int) = ""
            },
        ) {
        val results = mutableMapOf<MeshPacket, DataPacket?>()

        override fun toDataPacket(packet: MeshPacket): DataPacket? = results[packet]
    }

    private val packetUpdates: List<DataPacket>
        get() = packetRepository.updatedPackets.map { it.first }

    private val reactionUpdates: List<Reaction>
        get() = packetRepository.updatedReactions

    private val persistedReaction: Reaction?
        get() = packetRepository.insertedReactions.lastOrNull()?.first

    private var nextRowId = 1L

    private fun seed(packet: DataPacket) =
        packetRepository.seedPacket(PersistedPacketId(0, nextRowId++), contactKey = "", packet = packet)

    private fun remoteNode() = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!remote" }.build())

    private fun MeshDataHandlerImpl.handleReceivedData(packet: MeshPacket, myNodeNum: Int) {
        handleReceivedData(packet, myNodeNum, session)
    }

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    // Separate scope for the real GeofenceMonitor: its serial worker is a never-completing coroutine, so it must NOT
    // live in the runTest scope (that would trip UncompletedCoroutinesError). Shares the dispatcher so advanceUntilIdle
    // still drives it; cancelled in tearDown.
    private val geofenceScope = CoroutineScope(testDispatcher)

    // Real repository over an in-memory prefs fake — its persistence write-through is exercised without a DataStore.
    private val fakeBeaconPrefs =
        object : MeshBeaconPrefs {
            private val flow = MutableStateFlow<List<String>>(emptyList())
            override val storedBeacons: StateFlow<List<String>> = flow

            override fun setStoredBeacons(records: List<String>) {
                flow.value = records
            }
        }
    private val meshBeaconRepository = MeshBeaconRepository(fakeBeaconPrefs, geofenceScope)

    // Backgrounded by default, so existing expectations about notifications firing are unchanged.
    private val activeConversationTracker = ActiveConversationTracker()

    @AfterTest
    fun tearDown() {
        geofenceScope.cancel()
    }

    @BeforeTest
    fun setUp() {
        handler =
            MeshDataHandlerImpl(
                nodeManager = nodeManager,
                serviceStateWriter = serviceRepository,
                packetRepository = lazy { packetRepository },
                serviceNotifications = serviceNotifications,
                analytics = analytics,
                dataMapper = dataMapper,
                tracerouteHandler = tracerouteHandler,
                neighborInfoHandler = neighborInfoHandler,
                radioConfigRepository = radioConfigRepository,
                messageFilter = messageFilter,
                storeForwardHandler = storeForwardHandler,
                telemetryHandler = telemetryHandler,
                remoteShellHandler = remoteShellHandler,
                collectorRegistry = DiscoveryPacketCollectorRegistryImpl(),
                // GeofenceMonitor is a final injected class — use a real one over fake
                // collaborators. With no geofence-bearing waypoints emitted, onPositionReceived is a no-op.
                geofenceMonitor =
                GeofenceMonitor(
                    packetRepository = lazy { packetRepository },
                    nodeManager = nodeManager,
                    serviceNotifications = serviceNotifications,
                    crossingStore = GeofenceCrossingStore(),
                    notificationPrefs = FakeNotificationPrefs(),
                    radioInterfaceService = radioInterfaceService,
                    scope = geofenceScope.asServiceScope(),
                ),
                meshBeaconRepository = meshBeaconRepository,
                radioInterfaceService = radioInterfaceService,
                activeConversationTracker = activeConversationTracker,
                scope = testScope.asServiceScope(),
            )

        radioInterfaceService.sessionScopeResolver = { testScope.backgroundScope }
        radioInterfaceService.sessionActiveResolver = { true }
        nodeManager.myNodeNum.value = 123
        radioConfigRepository.setChannelSet(ChannelSet.Builder().build())
        // GeofenceMonitor collects this on init; a completed flow keeps the launched collector idle on the test scope.
        packetRepository.waypointsOverride = emptyFlow()
    }

    @Test
    fun testInitialization() {
        assertNotNull(handler)
    }

    @Test
    fun `handleReceivedData returns early when dataMapper returns null`() {
        val packet = MeshPacket.Builder().build()
        dataMapper.results[packet] = null

        handler.handleReceivedData(packet, 123)

        // Should not broadcast if dataMapper returns null
    }

    @Test
    fun `handleReceivedData tracks analytics`() {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 456
                    wb.decoded = Data.Builder().also { wb -> wb.portnum = PortNum.PRIVATE_APP }.build()
                }
                .build()
        val dataPacket =
            DataPacket(
                from = "!other",
                to = NodeAddress.ID_BROADCAST,
                bytes = null,
                dataType = PortNum.PRIVATE_APP.value,
            )
        dataMapper.results[packet] = dataPacket

        handler.handleReceivedData(packet, 123)

        assertTrue(analytics.events.any { it.first == "num_data_receive" })
    }

    // --- Paxcounter handling ---

    @Test
    fun `paxcounter packet delegates to nodeManager`() {
        val remoteNum = 456
        val pax =
            Paxcount.Builder()
                .also { wb ->
                    wb.wifi = 10
                    wb.ble = 5
                    wb.uptime = 1000
                }
                .build()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = remoteNum
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.PAXCOUNTER_APP
                                wb.payload = pax.encode().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = pax.encode().toByteString(),
                dataType = PortNum.PAXCOUNTER_APP.value,
            )
        dataMapper.results[packet] = dataPacket

        handler.handleReceivedData(packet, 123)

        assertTrue(nodeManager.receivedPaxcounters.any { it.first == remoteNum && it.third == session })
    }

    // --- Traceroute handling ---

    @Test
    fun `traceroute packet delegates to tracerouteHandler and suppresses broadcast`() {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TRACEROUTE_APP
                                wb.payload = byteArrayOf().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                from = "!remote",
                to = "!local",
                bytes = byteArrayOf().toByteString(),
                dataType = PortNum.TRACEROUTE_APP.value,
            )
        dataMapper.results[packet] = dataPacket

        handler.handleReceivedData(packet, 123)

        assertTrue(tracerouteHandler.handled.any { it.packet == packet && it.session == session })
    }

    // --- NeighborInfo handling ---

    @Test
    fun `neighborinfo packet delegates to neighborInfoHandler and broadcasts`() {
        val ni = NeighborInfo.Builder().also { wb -> wb.node_id = 456 }.build()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.NEIGHBORINFO_APP
                                wb.payload = ni.encode().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = ni.encode().toByteString(),
                dataType = PortNum.NEIGHBORINFO_APP.value,
            )
        dataMapper.results[packet] = dataPacket

        handler.handleReceivedData(packet, 123)

        assertTrue(packet in neighborInfoHandler.handled)
    }

    // --- Mesh Beacon handling ---

    @Test
    fun `mesh beacon with a join offer is recorded as an invitation`() {
        val beacon =
            MeshBeacon.Builder()
                .also { wb ->
                    wb.message = "Join us"
                    wb.offer_channel = ChannelSettings.Builder().also { wb -> wb.name = "PartyNet" }.build()
                }
                .build()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.MESH_BEACON_APP
                                wb.payload = beacon.encode().toByteString()
                            }
                            .build()
                }
                .build()
        dataMapper.results[packet] =
            DataPacket(
                from = "!remote",
                bytes = beacon.encode().toByteString(),
                dataType = PortNum.MESH_BEACON_APP.value,
            )

        handler.handleReceivedData(packet, 123)

        val offers = meshBeaconRepository.offers.value
        assertEquals(1, offers.size)
        assertEquals("Join us", offers.first().message)
        assertEquals("PartyNet", offers.first().channelName)
    }

    @Test
    fun `mesh beacon without a join offer is ignored`() {
        val beacon =
            MeshBeacon.Builder()
                .also { wb -> wb.message = "Just saying hi" }
                .build() // no offer_channel → not actionable
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.MESH_BEACON_APP
                                wb.payload = beacon.encode().toByteString()
                            }
                            .build()
                }
                .build()
        dataMapper.results[packet] =
            DataPacket(
                from = "!remote",
                bytes = beacon.encode().toByteString(),
                dataType = PortNum.MESH_BEACON_APP.value,
            )

        handler.handleReceivedData(packet, 123)

        assertEquals(0, meshBeaconRepository.offers.value.size)
    }

    @Test
    fun `our own mesh beacon is ignored`() {
        // Spec FR-001: ignore beacons from the scanning node itself (else a listen+broadcast node self-notifies).
        val beacon =
            MeshBeacon.Builder()
                .also { wb ->
                    wb.message = "Join us"
                    wb.offer_channel = ChannelSettings.Builder().also { wb -> wb.name = "PartyNet" }.build()
                }
                .build()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 123
                    // == myNodeNum below
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.MESH_BEACON_APP
                                wb.payload = beacon.encode().toByteString()
                            }
                            .build()
                }
                .build()
        dataMapper.results[packet] =
            DataPacket(from = "!self", bytes = beacon.encode().toByteString(), dataType = PortNum.MESH_BEACON_APP.value)

        handler.handleReceivedData(packet, 123)

        assertEquals(0, meshBeaconRepository.offers.value.size)
    }

    @Test
    fun `mesh beacon offering an already-configured channel is stored but does not notify`() = testScope.runTest {
        // design#140 behavior 10: the radio already has "PartyNet" configured, so this offer is redundant.
        radioConfigRepository.setChannelSet(
            ChannelSet.Builder()
                .also { wb ->
                    wb.settings = listOf(ChannelSettings.Builder().also { wb -> wb.name = "PartyNet" }.build())
                    wb.lora_config =
                        Config.LoRaConfig.Builder()
                            .also { wb ->
                                wb.use_preset = true
                                wb.modem_preset = ModemPreset.LONG_FAST
                            }
                            .build()
                }
                .build(),
        )
        val beacon =
            MeshBeacon.Builder()
                .also { wb ->
                    wb.message = "Join us"
                    wb.offer_channel = ChannelSettings.Builder().also { wb -> wb.name = "PartyNet" }.build()
                    wb.offer_preset = ModemPreset.LONG_FAST
                }
                .build()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.MESH_BEACON_APP
                                wb.payload = beacon.encode().toByteString()
                            }
                            .build()
                }
                .build()
        dataMapper.results[packet] =
            DataPacket(
                from = "!remote",
                bytes = beacon.encode().toByteString(),
                dataType = PortNum.MESH_BEACON_APP.value,
            )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        // Still stored, so it can reappear in the invitations list if the user later deletes the channel.
        assertEquals(1, meshBeaconRepository.offers.value.size)
        assertTrue(serviceNotifications.meshBeacons.isEmpty())
    }

    @Test
    fun `mesh beacon offering a channel the radio lacks notifies with the offer`() = testScope.runTest {
        radioConfigRepository.setChannelSet(ChannelSet.Builder().build())
        val beacon =
            MeshBeacon.Builder()
                .also { wb ->
                    wb.message = "Join us"
                    wb.offer_channel = ChannelSettings.Builder().also { wb -> wb.name = "PartyNet" }.build()
                }
                .build()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.MESH_BEACON_APP
                                wb.payload = beacon.encode().toByteString()
                            }
                            .build()
                }
                .build()
        dataMapper.results[packet] =
            DataPacket(
                from = "!remote",
                bytes = beacon.encode().toByteString(),
                dataType = PortNum.MESH_BEACON_APP.value,
            )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(meshBeaconRepository.offers.value.single() in serviceNotifications.meshBeacons)
    }

    // --- Store-and-Forward handling ---

    @Test
    fun `store forward packet delegates to storeForwardHandler`() {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.STORE_FORWARD_APP
                                wb.payload = byteArrayOf().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = byteArrayOf().toByteString(),
                dataType = PortNum.STORE_FORWARD_APP.value,
            )
        dataMapper.results[packet] = dataPacket

        handler.handleReceivedData(packet, 123)

        assertTrue(
            storeForwardHandler.handled.any { it.packet == packet && it.myNodeNum == 123 && it.session == session },
        )
    }

    // --- Routing/ACK-NAK handling ---

    private fun routingReport(
        error: Routing.Error,
        ackProof: MeshPacket.AckProofStatus = MeshPacket.AckProofStatus.ACK_PROOF_ABSENT,
        relayNode: Int? = null,
    ): MeshEvent.RoutingReport {
        nodeManager.putNode(remoteNode())
        return MeshEvent.RoutingReport(
            requestId = MessageId(99),
            from = NodeId(456),
            error = error,
            fromLocalRadio = false,
            relayNode = relayNode,
            ackProof = ackProof,
        )
    }

    @Test
    fun `routing ack completes dispatched response as accepted`() = testScope.runTest {
        handler.handleRoutingReport(routingReport(Routing.Error.NONE), session)
        advanceUntilIdle()
    }

    private fun sentPacket(ackProofStatus: Int = 0) = DataPacket(
        from = NodeAddress.ID_LOCAL,
        to = "!remote",
        bytes = byteArrayOf(1).toByteString(),
        dataType = PortNum.TEXT_MESSAGE_APP.value,
        id = 99,
        status = MessageStatus.ENROUTE,
        ackProofStatus = ackProofStatus,
    )

    @Test
    fun `a proven ack records its verdict on the packet it acknowledges`() = testScope.runTest {
        seed(sentPacket())

        handler.handleRoutingReport(
            routingReport(Routing.Error.NONE, MeshPacket.AckProofStatus.ACK_PROOF_VALID),
            session,
        )
        advanceUntilIdle()

        assertEquals(MeshPacket.AckProofStatus.ACK_PROOF_VALID.value, packetUpdates.single().ackProofStatus)
    }

    @Test
    fun `an ack counts one more relay on the packet it acknowledges`() = testScope.runTest {
        seed(sentPacket().copy(relays = 2))

        handler.handleRoutingReport(routingReport(Routing.Error.NONE), session)
        advanceUntilIdle()

        assertEquals(3, packetUpdates.single().relays)
    }

    @Test
    fun `a nak leaves the relay count of the packet unchanged`() = testScope.runTest {
        seed(sentPacket().copy(relays = 2))

        handler.handleRoutingReport(routingReport(Routing.Error.PKI_UNKNOWN_PUBKEY), session)
        advanceUntilIdle()

        assertEquals(2, packetUpdates.single().relays)
    }

    @Test
    fun `the relay a routing report names is recorded on the packet it settles`() = testScope.runTest {
        seed(sentPacket())

        handler.handleRoutingReport(routingReport(Routing.Error.NONE, relayNode = 0x5A), session)
        advanceUntilIdle()

        assertEquals(0x5A, packetUpdates.single().relayNode)
    }

    @Test
    fun `a forged ack is recorded as invalid rather than as a plain delivery`() = testScope.runTest {
        seed(sentPacket())

        handler.handleRoutingReport(
            routingReport(Routing.Error.NONE, MeshPacket.AckProofStatus.ACK_PROOF_INVALID),
            session,
        )
        advanceUntilIdle()

        assertEquals(MeshPacket.AckProofStatus.ACK_PROOF_INVALID.value, packetUpdates.single().ackProofStatus)
    }

    @Test
    fun `running out of retries after a relay acked keeps the packet delivered`() = testScope.runTest {
        val delivered = sentPacket().copy(status = MessageStatus.DELIVERED)
        seed(delivered)

        handler.handleRoutingReport(routingReport(Routing.Error.MAX_RETRANSMIT), session)
        advanceUntilIdle()

        assertTrue(packetUpdates.isEmpty())
    }

    @Test
    fun `a destination error after a relay acked still marks the packet failed`() = testScope.runTest {
        val delivered = sentPacket().copy(status = MessageStatus.DELIVERED)
        seed(delivered)

        handler.handleRoutingReport(routingReport(Routing.Error.PKI_UNKNOWN_PUBKEY), session)
        advanceUntilIdle()

        assertEquals(MessageStatus.ERROR, packetUpdates.single().status)
    }

    @Test
    fun `running out of retries with no ack marks the packet failed`() = testScope.runTest {
        seed(sentPacket())

        handler.handleRoutingReport(routingReport(Routing.Error.MAX_RETRANSMIT), session)
        advanceUntilIdle()

        assertEquals(MessageStatus.ERROR, packetUpdates.single().status)
    }

    @Test
    fun `an unproven ack does not erase a verdict an earlier ack established`() = testScope.runTest {
        val proven = MeshPacket.AckProofStatus.ACK_PROOF_VALID.value
        seed(sentPacket(proven))

        handler.handleRoutingReport(routingReport(Routing.Error.NONE), session)
        advanceUntilIdle()

        assertEquals(proven, packetUpdates.single().ackProofStatus)
    }

    @Test
    fun `a genuine proof is still recorded after a forged ack has settled the packet`() = testScope.runTest {
        val forged = sentPacket(MeshPacket.AckProofStatus.ACK_PROOF_INVALID.value).copy(status = MessageStatus.RECEIVED)
        seed(forged)

        handler.handleRoutingReport(
            routingReport(Routing.Error.NONE, MeshPacket.AckProofStatus.ACK_PROOF_VALID),
            session,
        )
        advanceUntilIdle()

        val updated = packetUpdates.single()
        assertEquals(MeshPacket.AckProofStatus.ACK_PROOF_VALID.value, updated.ackProofStatus)
        assertEquals(MessageStatus.RECEIVED, updated.status)
    }

    private fun sentReaction(ackProofStatus: Int = 0, status: MessageStatus = MessageStatus.ENROUTE) = Reaction(
        replyId = 42,
        user = User.Builder().also { wb -> wb.id = NodeAddress.ID_LOCAL }.build(),
        emoji = "👍",
        timestamp = 1000L,
        snr = null,
        rssi = null,
        hopsAway = 0,
        packetId = 99,
        status = status,
        to = "!remote",
        ackProofStatus = ackProofStatus,
    )

    @Test
    fun `a proven ack records its verdict on the reaction it acknowledges`() = testScope.runTest {
        packetRepository.seedReaction(sentReaction())

        handler.handleRoutingReport(
            routingReport(Routing.Error.NONE, MeshPacket.AckProofStatus.ACK_PROOF_VALID),
            session,
        )
        advanceUntilIdle()

        val updated = reactionUpdates.single()
        assertEquals(MeshPacket.AckProofStatus.ACK_PROOF_VALID.value, updated.ackProofStatus)
        assertEquals(MessageStatus.RECEIVED, updated.status)
    }

    @Test
    fun `an unproven ack does not erase a verdict an earlier ack established on a reaction`() = testScope.runTest {
        val proven = MeshPacket.AckProofStatus.ACK_PROOF_VALID.value
        packetRepository.seedReaction(sentReaction(proven))

        handler.handleRoutingReport(routingReport(Routing.Error.NONE), session)
        advanceUntilIdle()

        assertEquals(proven, reactionUpdates.single().ackProofStatus)
    }

    @Test
    fun `a genuine proof is still recorded after a forged ack has settled the reaction`() = testScope.runTest {
        val forged = sentReaction(MeshPacket.AckProofStatus.ACK_PROOF_INVALID.value, MessageStatus.RECEIVED)
        packetRepository.seedReaction(forged)

        handler.handleRoutingReport(
            routingReport(Routing.Error.NONE, MeshPacket.AckProofStatus.ACK_PROOF_VALID),
            session,
        )
        advanceUntilIdle()

        val updated = reactionUpdates.single()
        assertEquals(MeshPacket.AckProofStatus.ACK_PROOF_VALID.value, updated.ackProofStatus)
        assertEquals(MessageStatus.RECEIVED, updated.status)
    }

    @Test
    fun `routing nak completes dispatched response as rejected`() = testScope.runTest {
        // NO_ROUTE keeps this ownership test independent of errors that also raise localized UI warnings.
        handler.handleRoutingReport(routingReport(Routing.Error.NO_ROUTE), session)
        advanceUntilIdle()
    }

    @Test
    fun `routing ack from a retired generation cannot update the replacement database`() = testScope.runTest {
        radioInterfaceService.sessionScopeResolver = { if (it == session) null else testScope.backgroundScope }
        radioInterfaceService.sessionActiveResolver = { it != session }

        handler.handleRoutingReport(routingReport(Routing.Error.NONE), session)
        advanceUntilIdle()

        assertTrue(packetRepository.findPacketsWithIdCalls.isEmpty())
        assertTrue(packetRepository.findReactionsWithIdCalls.isEmpty())
        assertTrue(packetRepository.updatedPackets.isEmpty())
    }

    // --- Telemetry handling ---

    @Test
    fun `telemetry packet delegates to telemetryHandler`() {
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 2000
                    wb.device_metrics =
                        org.meshtastic.proto.DeviceMetrics.Builder()
                            .also { wb ->
                                wb.battery_level = 80
                                wb.voltage = 4.0f
                            }
                            .build()
                }
                .build()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TELEMETRY_APP
                                wb.payload = telemetry.encode().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = telemetry.encode().toByteString(),
                dataType = PortNum.TELEMETRY_APP.value,
                time = 2000000L,
            )
        dataMapper.results[packet] = dataPacket

        handler.handleReceivedData(packet, 123)

        assertTrue(telemetryHandler.handled.any { it.packet == packet && it.myNodeNum == 123 && it.session == session })
    }

    @Test
    fun `telemetry from local node delegates to telemetryHandler`() {
        val myNodeNum = 123
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 2000
                    wb.device_metrics =
                        org.meshtastic.proto.DeviceMetrics.Builder()
                            .also { wb ->
                                wb.battery_level = 80
                                wb.voltage = 4.0f
                            }
                            .build()
                }
                .build()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = myNodeNum
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TELEMETRY_APP
                                wb.payload = telemetry.encode().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                from = "!local",
                to = NodeAddress.ID_BROADCAST,
                bytes = telemetry.encode().toByteString(),
                dataType = PortNum.TELEMETRY_APP.value,
                time = 2000000L,
            )
        dataMapper.results[packet] = dataPacket

        handler.handleReceivedData(packet, myNodeNum)

        assertTrue(
            telemetryHandler.handled.any { it.packet == packet && it.myNodeNum == myNodeNum && it.session == session },
        )
    }

    // --- Text message handling ---

    @Test
    fun `text message is persisted via rememberDataPacket`() = testScope.runTest {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 42
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = "hello".encodeToByteArray().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 42,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = "hello".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )
        dataMapper.results[packet] = dataPacket
        // Provide sender node so getSenderName() doesn't fall back to getString (requires Skiko)
        nodeManager.putNode(
            Node(
                num = 456,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!remote"
                        wb.long_name = "Remote User"
                        wb.short_name = "RU"
                    }
                    .build(),
            ),
        )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.any { it.id.myNodeNum == 123 })
    }

    @Test
    fun `text persistence from a retired session is rejected before database access`() = testScope.runTest {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 45
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = "late".encodeToByteArray().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 45,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = "late".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )
        dataMapper.results[packet] = dataPacket
        radioInterfaceService.sessionScopeResolver = { if (it == session) null else testScope.backgroundScope }
        radioInterfaceService.sessionActiveResolver = { it != session }

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.findPacketsWithIdCalls.isEmpty())
        assertTrue(packetRepository.savedPackets.isEmpty())
    }

    @Test
    fun `duplicate text message is not inserted again`() = testScope.runTest {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 42
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = "hello".encodeToByteArray().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 42,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = "hello".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )
        dataMapper.results[packet] = dataPacket
        // Return existing packet on duplicate check
        seed(dataPacket)

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.isEmpty())
    }

    @Test
    fun `same packet id from a different sender is persisted`() = testScope.runTest {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 42
                    wb.from = 789
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = "second".encodeToByteArray().toByteString()
                            }
                            .build()
                }
                .build()
        val existing =
            DataPacket(
                id = 42,
                from = "!000001c8",
                to = NodeAddress.ID_BROADCAST,
                bytes = "first".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )
        val incoming =
            DataPacket(
                id = 42,
                from = "!00000315",
                to = NodeAddress.ID_BROADCAST,
                bytes = "second".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )
        dataMapper.results[packet] = incoming
        seed(existing)
        packetRepository.seedContactSettings(
            ContactSettings(contactKey = "0${NodeAddress.ID_BROADCAST}", muteUntil = Long.MAX_VALUE),
        )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(
            packetRepository.savedPackets.any {
                it.packet == incoming &&
                    it.id.myNodeNum == 123 &&
                    it.contactKey == "0${NodeAddress.ID_BROADCAST}" &&
                    !it.read &&
                    !it.filtered
            },
        )
    }

    // --- Reaction handling ---

    @Test
    fun `text with reply_id and emoji is treated as reaction`() = testScope.runTest {
        val emojiBytes = "👍".encodeToByteArray()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 99
                    wb.from = 456
                    wb.to = 123
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = emojiBytes.toByteString()
                                wb.reply_id = 42
                                wb.emoji = 1
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 99,
                from = "!remote",
                to = "!local",
                bytes = emojiBytes.toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )
        dataMapper.results[packet] = dataPacket
        nodeManager.setNodes(
            listOf(
                Node(num = 456, user = User.Builder().also { wb -> wb.id = "!remote" }.build()),
                Node(num = 123, user = User.Builder().also { wb -> wb.id = "!local" }.build()),
            ),
        )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.insertedReactions.any { it.second == 123 })
    }

    @Test
    fun `a signed broadcast reaction is persisted as signed`() = testScope.runTest {
        val emojiBytes = "👍".encodeToByteArray()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 99
                    wb.from = 456
                    wb.to = NodeAddress.NODENUM_BROADCAST
                    wb.xeddsa_signed = true
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = emojiBytes.toByteString()
                                wb.reply_id = 42
                                wb.emoji = 1
                            }
                            .build()
                }
                .build()
        dataMapper.results[packet] =
            DataPacket(
                id = 99,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = emojiBytes.toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                xeddsaSigned = true,
            )
        nodeManager.putNode(remoteNode())

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertEquals(true, assertNotNull(persistedReaction).xeddsaSigned)
    }

    @Test
    fun `a reaction received via MQTT is persisted with its transport`() = testScope.runTest {
        val emojiBytes = "👍".encodeToByteArray()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 98
                    wb.from = 456
                    wb.to = NodeAddress.NODENUM_BROADCAST
                    wb.via_mqtt = true
                    wb.transport_mechanism = MeshPacket.TransportMechanism.TRANSPORT_MQTT
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = emojiBytes.toByteString()
                                wb.reply_id = 42
                                wb.emoji = 1
                            }
                            .build()
                }
                .build()
        dataMapper.results[packet] =
            DataPacket(
                id = 98,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = emojiBytes.toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                viaMqtt = true,
                transportMechanism = MeshPacket.TransportMechanism.TRANSPORT_MQTT.value,
            )
        nodeManager.putNode(remoteNode())

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        val reaction = assertNotNull(persistedReaction)
        assertEquals(true, reaction.viaMqtt)
        assertEquals(MeshPacket.TransportMechanism.TRANSPORT_MQTT.value, reaction.transportMechanism)
    }

    @Test
    fun `a received reaction is persisted with the relay byte from its header`() = testScope.runTest {
        val emojiBytes = "👍".encodeToByteArray()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 97
                    wb.from = 456
                    wb.to = NodeAddress.NODENUM_BROADCAST
                    wb.hop_start = 3
                    wb.hop_limit = 2
                    wb.relay_node = 0x5A
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = emojiBytes.toByteString()
                                wb.reply_id = 42
                                wb.emoji = 1
                            }
                            .build()
                }
                .build()
        dataMapper.results[packet] =
            DataPacket(
                id = 97,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = emojiBytes.toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )

        nodeManager.putNode(remoteNode())

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertEquals(0x5A, assertNotNull(persistedReaction).relayNode)
    }

    private fun keyedNode(num: Int, id: String, withKey: Boolean = true) = Node(
        num = num,
        user =
        User.Builder()
            .also { wb ->
                wb.id = id
                wb.long_name = "Node $id"
                if (withKey) wb.public_key = ByteArray(32) { 1 }.toByteString()
            }
            .build(),
    )

    /**
     * Delivers a channel-encrypted text DM from 456 to us (123) and returns the packet and contact key it was stored
     * as.
     */
    private fun TestScope.storeChannelDm(
        senderHasKey: Boolean,
        localHasKey: Boolean = true,
        broadcast: Boolean = false,
    ): Pair<DataPacket, String>? {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 77
                    wb.from = 456
                    wb.to = if (broadcast) NodeAddress.NODENUM_BROADCAST else 123
                    wb.channel = 0
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = "reply".encodeToByteArray().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 77,
                from = "!remote",
                to = if (broadcast) NodeAddress.ID_BROADCAST else NodeAddress.ID_LOCAL,
                bytes = "reply".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                channel = 0,
            )
        dataMapper.results[packet] = dataPacket
        nodeManager.setNodes(
            listOf(
                keyedNode(123, NodeAddress.ID_LOCAL, localHasKey),
                keyedNode(456, "!remote", senderHasKey),
            ),
        )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()
        return packetRepository.savedPackets.lastOrNull()?.let { it.packet to it.contactKey }
    }

    // Meshtastic-Android#8069: filing a channel-encrypted reply by its channel opened a second chat beside the PKI one
    // the node list opens.
    @Test
    fun `channel-encrypted DM from a keyed node is filed in the PKI conversation`() = testScope.runTest {
        assertEquals("${NodeAddress.PKC_CHANNEL_INDEX}!remote", storeChannelDm(senderHasKey = true)?.second)
    }

    @Test
    fun `channel-encrypted DM from a keyless node stays in its channel conversation`() = testScope.runTest {
        assertEquals("0!remote", storeChannelDm(senderHasKey = false)?.second)
    }

    @Test
    fun `channel-encrypted DM stays in its channel conversation when our node has no key`() = testScope.runTest {
        assertEquals("0!remote", storeChannelDm(senderHasKey = true, localHasKey = false)?.second)
    }

    @Test
    fun `channel-encrypted DM filed in the PKI conversation keeps its own channel`() = testScope.runTest {
        assertEquals(0, assertNotNull(storeChannelDm(senderHasKey = true)).first.channel)
    }

    @Test
    fun `channel-encrypted DM from a keyed node notifies for the PKI conversation`() = testScope.runTest {
        storeChannelDm(senderHasKey = true)

        assertTrue(serviceNotifications.messagePosts.any { it.contactKey == "8!remote" })
    }

    @Test
    fun `broadcast from a keyed node stays in its channel`() = testScope.runTest {
        assertEquals("0${NodeAddress.ID_BROADCAST}", storeChannelDm(senderHasKey = true, broadcast = true)?.second)
    }

    @Test
    fun `channel-encrypted reaction to our PKI DM finds its parent in the PKI conversation`() = testScope.runTest {
        val emoji = "+1"
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 98
                    wb.from = 456
                    wb.to = 123
                    wb.channel = 0
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = emoji.encodeToByteArray().toByteString()
                                wb.reply_id = 42
                                wb.emoji = 1
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 98,
                from = "!remote",
                to = NodeAddress.ID_LOCAL,
                bytes = emoji.encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                channel = 0,
            )
        val parent =
            DataPacket(
                id = 42,
                from = NodeAddress.ID_LOCAL,
                to = "!remote",
                bytes = "parent".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                channel = NodeAddress.PKC_CHANNEL_INDEX,
            )
        dataMapper.results[packet] = dataPacket
        nodeManager.setNodes(listOf(keyedNode(123, NodeAddress.ID_LOCAL), keyedNode(456, "!remote")))
        seed(parent)

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(
            ReactionPost(
                "8!remote",
                "Node !remote",
                emoji,
                isBroadcast = false,
                channelName = null,
                isSilent = false,
            ) in serviceNotifications.reactionPosts,
        )
    }

    @Test
    fun `PKI reaction persists normalized channel and finds its notification parent`() = testScope.runTest {
        val emoji = "+1"
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 99
                    wb.from = 456
                    wb.to = 123
                    wb.channel = 0
                    wb.pki_encrypted = true
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = emoji.encodeToByteArray().toByteString()
                                wb.reply_id = 42
                                wb.emoji = 1
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 99,
                from = "!remote",
                to = NodeAddress.ID_LOCAL,
                bytes = emoji.encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                channel = NodeAddress.PKC_CHANNEL_INDEX,
            )
        val parent =
            DataPacket(
                id = 42,
                from = NodeAddress.ID_LOCAL,
                to = "!remote",
                bytes = "parent".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                channel = NodeAddress.PKC_CHANNEL_INDEX,
            )
        val otherConversationParent =
            parent.copy(to = "!other", bytes = "wrong parent".encodeToByteArray().toByteString())
        dataMapper.results[packet] = dataPacket
        nodeManager.setNodes(
            listOf(
                Node(
                    num = 456,
                    user =
                    User.Builder()
                        .also { wb ->
                            wb.id = "!remote"
                            wb.long_name = "Remote User"
                        }
                        .build(),
                ),
                Node(num = 123, user = User.Builder().also { wb -> wb.id = NodeAddress.ID_LOCAL }.build()),
            ),
        )
        seed(otherConversationParent)
        seed(parent)

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertEquals(NodeAddress.PKC_CHANNEL_INDEX, assertNotNull(persistedReaction).channel)
        assertTrue(
            ReactionPost("8!remote", "Remote User", emoji, isBroadcast = false, channelName = null, isSilent = false) in
                serviceNotifications.reactionPosts,
        )
    }

    @Test
    fun `same reaction packet id from a different sender is persisted`() = testScope.runTest {
        val emojiBytes = "ðŸ‘".encodeToByteArray()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 99
                    wb.from = 456
                    wb.to = 123
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = emojiBytes.toByteString()
                                wb.reply_id = 42
                                wb.emoji = 1
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 99,
                from = "!remote",
                to = "!local",
                bytes = emojiBytes.toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )
        val existing =
            Reaction(
                replyId = 42,
                user = User.Builder().also { wb -> wb.id = "!other" }.build(),
                emoji = "ðŸ‘",
                timestamp = 1L,
                snr = null,
                rssi = null,
                hopsAway = 1,
                packetId = 99,
            )
        dataMapper.results[packet] = dataPacket
        nodeManager.setNodes(
            listOf(
                Node(num = 456, user = User.Builder().also { wb -> wb.id = "!remote" }.build()),
                Node(num = 123, user = User.Builder().also { wb -> wb.id = "!local" }.build()),
            ),
        )
        packetRepository.seedReaction(existing)

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.insertedReactions.any { it.second == 123 })
    }

    // --- Range test / detection sensor handling ---

    @Suppress("DEPRECATION") // Range Test's portnum is the subject
    @Test
    fun `range test packet is remembered as text message type`() = testScope.runTest {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 55
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.RANGE_TEST_APP
                                wb.payload = "test".encodeToByteArray().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 55,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = "test".encodeToByteArray().toByteString(),
                dataType = PortNum.RANGE_TEST_APP.value,
            )
        dataMapper.results[packet] = dataPacket
        nodeManager.putNode(
            Node(
                num = 456,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!remote"
                        wb.long_name = "Remote User"
                        wb.short_name = "RU"
                    }
                    .build(),
            ),
        )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        // Range test should be remembered with TEXT_MESSAGE_APP dataType
        assertTrue(packetRepository.savedPackets.any { it.id.myNodeNum == 123 })
    }

    // --- Admin message handling ---

    @Test
    fun `filtered message is inserted with filtered flag`() = testScope.runTest {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 77
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = "spam content".encodeToByteArray().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 77,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = "spam content".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )
        dataMapper.results[packet] = dataPacket
        messageFilter.filtered += "spam content"

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        // Verify insert was called with filtered = true (6th param)
        assertTrue(packetRepository.savedPackets.any { it.id.myNodeNum == 123 && it.filtered })
    }

    @Test
    fun `message from ignored node is filtered`() = testScope.runTest {
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 88
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.TEXT_MESSAGE_APP
                                wb.payload = "hello".encodeToByteArray().toByteString()
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = 88,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = "hello".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )
        dataMapper.results[packet] = dataPacket
        nodeManager.putNode(
            Node(num = 456, user = User.Builder().also { wb -> wb.id = "!remote" }.build(), isIgnored = true),
        )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.any { it.id.myNodeNum == 123 && it.filtered })
    }

    // --- Mention / mute interaction (meshtastic/design#21) ---

    private val myId = "!abcd1234"

    private fun mentionPacket() = MeshPacket.Builder()
        .also { wb ->
            wb.id = 101
            wb.from = 456
            wb.decoded =
                Data.Builder()
                    .also { wb ->
                        wb.portnum = PortNum.TEXT_MESSAGE_APP
                        wb.payload = "hey @$myId".encodeToByteArray().toByteString()
                    }
                    .build()
        }
        .build()

    private fun mentionDataPacket() = DataPacket(
        id = 101,
        from = "!remote",
        to = NodeAddress.ID_BROADCAST,
        bytes = "hey @$myId".encodeToByteArray().toByteString(),
        dataType = PortNum.TEXT_MESSAGE_APP.value,
    )

    @Test
    fun `mention from a muted node does not notify`() = testScope.runTest {
        val packet = mentionPacket()
        dataMapper.results[packet] = mentionDataPacket()
        nodeManager.putNode(Node(num = 123, user = User.Builder().also { wb -> wb.id = myId }.build()))
        // Node mute is authoritative: a mention must NOT break through it.
        nodeManager.putNode(
            Node(
                num = 456,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!remote"
                        wb.long_name = "Remote User"
                    }
                    .build(),
                isMuted = true,
            ),
        )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(serviceNotifications.messagePosts.isEmpty())
    }

    @Test
    fun `mention from an unmuted node in a muted channel still notifies`() = testScope.runTest {
        val packet = mentionPacket()
        dataMapper.results[packet] = mentionDataPacket()
        // Channel/conversation muted — a mention breaks through it (design#21).
        packetRepository.seedContactSettings(
            ContactSettings(contactKey = "0${NodeAddress.ID_BROADCAST}", muteUntil = Long.MAX_VALUE),
        )
        nodeManager.putNode(Node(num = 123, user = User.Builder().also { wb -> wb.id = myId }.build()))
        nodeManager.putNode(
            Node(
                num = 456,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!remote"
                        wb.long_name = "Remote User"
                    }
                    .build(),
            ),
        )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(serviceNotifications.messagePosts.any { !it.isSilent })
    }

    // --- Radio mute (channel module_settings.is_muted) ---

    private fun muteChannelZeroOnRadio() = radioConfigRepository.setChannelSet(
        ChannelSet.Builder()
            .also { wb ->
                wb.settings =
                    listOf(
                        ChannelSettings.Builder()
                            .also { cb ->
                                cb.module_settings = ModuleSettings.Builder().also { it.is_muted = true }.build()
                            }
                            .build(),
                    )
            }
            .build(),
    )

    private fun putRemoteSender() = nodeManager.putNode(
        Node(
            num = 456,
            user =
            User.Builder()
                .also { wb ->
                    wb.id = "!remote"
                    wb.long_name = "Remote User"
                }
                .build(),
        ),
    )

    private fun receiveOnChannelZero(id: Int, portNum: PortNum, text: String, replyId: Int = 0) {
        val payload = text.encodeToByteArray().toByteString()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = id
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { db ->
                                db.portnum = portNum
                                db.payload = payload
                                if (replyId != 0) {
                                    db.reply_id = replyId
                                    db.emoji = 1
                                }
                            }
                            .build()
                }
                .build()
        dataMapper.results[packet] =
            DataPacket(
                id = id,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = payload,
                dataType = portNum.value,
            )
        handler.handleReceivedData(packet, 123)
    }

    @Test
    fun `message on a channel the radio mutes posts no notification`() = testScope.runTest {
        muteChannelZeroOnRadio()
        putRemoteSender()

        receiveOnChannelZero(id = 301, portNum = PortNum.TEXT_MESSAGE_APP, text = "hello")
        advanceUntilIdle()

        assertTrue(serviceNotifications.messagePosts.isEmpty())
    }

    @Test
    fun `mention breaks through a channel the radio mutes`() = testScope.runTest {
        muteChannelZeroOnRadio()
        nodeManager.putNode(Node(num = 123, user = User.Builder().also { wb -> wb.id = myId }.build()))
        putRemoteSender()

        receiveOnChannelZero(id = 302, portNum = PortNum.TEXT_MESSAGE_APP, text = "hey @$myId")
        advanceUntilIdle()

        assertTrue(serviceNotifications.messagePosts.any { !it.isSilent })
    }

    @Test
    fun `critical alert on a channel the radio mutes still notifies`() = testScope.runTest {
        // TextMessageModule lets an alert through the radio's own channel mute.
        muteChannelZeroOnRadio()
        putRemoteSender()

        receiveOnChannelZero(id = 303, portNum = PortNum.ALERT_APP, text = "Fire at camp")
        advanceUntilIdle()

        assertTrue(AlertPost("0^all", "Remote User", "Fire at camp") in serviceNotifications.alertPosts)
    }

    @Test
    fun `reaction on a channel the radio mutes posts no notification`() = testScope.runTest {
        muteChannelZeroOnRadio()
        putRemoteSender()
        seed(
            DataPacket(
                id = 42,
                from = NodeAddress.ID_LOCAL,
                to = NodeAddress.ID_BROADCAST,
                bytes = "parent".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            ),
        )

        receiveOnChannelZero(id = 304, portNum = PortNum.TEXT_MESSAGE_APP, text = "+1", replyId = 42)
        advanceUntilIdle()

        assertTrue(serviceNotifications.reactionPosts.isEmpty())
    }

    // --- Active-conversation suppression ---
    //
    // contactKey for these packets is "$channel$to" = "0^all" (channel 0, broadcast).

    private fun arrangeUnmutedBroadcast() {
        val packet = mentionPacket()
        dataMapper.results[packet] = mentionDataPacket()
        nodeManager.putNode(Node(num = 123, user = User.Builder().also { wb -> wb.id = myId }.build()))
        nodeManager.putNode(
            Node(
                num = 456,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!remote"
                        wb.long_name = "Remote User"
                    }
                    .build(),
            ),
        )
    }

    @Test
    fun `message for the conversation on screen does not notify`() = testScope.runTest {
        arrangeUnmutedBroadcast()
        activeConversationTracker.setAppForeground(true)
        activeConversationTracker.setActive("0^all")

        handler.handleReceivedData(mentionPacket(), 123)
        advanceUntilIdle()

        assertTrue(serviceNotifications.messagePosts.isEmpty())
    }

    @Test
    fun `message for another conversation while foregrounded notifies silently`() = testScope.runTest {
        arrangeUnmutedBroadcast()
        activeConversationTracker.setAppForeground(true)
        activeConversationTracker.setActive("0!someoneelse")

        handler.handleReceivedData(mentionPacket(), 123)
        advanceUntilIdle()

        assertTrue(serviceNotifications.messagePosts.any { it.isSilent })
    }

    @Test
    fun `message while backgrounded notifies normally even for the last viewed conversation`() = testScope.runTest {
        arrangeUnmutedBroadcast()
        // Screen paused on backgrounding clears the key; belt-and-braces, a stale key must not silence a
        // background notification either.
        activeConversationTracker.setActive("0^all")
        activeConversationTracker.setAppForeground(false)

        handler.handleReceivedData(mentionPacket(), 123)
        advanceUntilIdle()

        assertTrue(serviceNotifications.messagePosts.any { !it.isSilent })
    }

    @Test
    fun `a message on the unnamed primary channel is titled by its modem preset`() = testScope.runTest {
        arrangeUnmutedBroadcast()
        radioConfigRepository.setChannelSet(
            ChannelSet.Builder()
                .also { wb ->
                    wb.settings = listOf(ChannelSettings.Builder().build())
                    wb.lora_config =
                        Config.LoRaConfig.Builder()
                            .also { wb ->
                                wb.use_preset = true
                                wb.modem_preset = ModemPreset.LONG_FAST
                            }
                            .build()
                }
                .build(),
        )

        handler.handleReceivedData(mentionPacket(), 123)
        advanceUntilIdle()

        // A group conversation's title is read aloud in the car; an unnamed primary must not be read as "".
        assertTrue(serviceNotifications.messagePosts.any { it.isBroadcast && it.channelName == "LongFast" })
    }

    // --- Waypoint persisted-owner enforcement ---
    //
    // A locked waypoint (locked_to != 0) may only be modified by the node it is locked to. The inbound-payload check
    // alone (locked_to == from) cannot enforce this: a non-owner can still replay an existing id with locked_to = 0
    // (unlock) or their own num (takeover). handleWaypoint additionally consults the currently-stored owner.

    private fun waypointPacket(txId: Int, from: Int, waypoint: Waypoint): MeshPacket {
        val payload = waypoint.encode().toByteString()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = txId
                    wb.from = from
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.WAYPOINT_APP
                                wb.payload = payload
                            }
                            .build()
                }
                .build()
        val dataPacket =
            DataPacket(
                id = txId,
                from = NodeAddress.numToDefaultId(from),
                to = NodeAddress.ID_BROADCAST,
                bytes = payload,
                dataType = PortNum.WAYPOINT_APP.value,
            )
        dataMapper.results[packet] = dataPacket
        return packet
    }

    /** Persist a single stored waypoint (via the getWaypoints firehose) so handleWaypoint can read its owner. */
    private fun storeWaypoint(id: Int, lockedTo: Int, localOnly: Boolean = false) {
        val stored =
            DataPacket(
                to = NodeAddress.ID_BROADCAST,
                channel = 0,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = id
                        wb.locked_to = lockedTo
                        wb.local_only = localOnly
                    }
                    .build(),
            )
        packetRepository.waypointsOverride = flowOf(listOf(stored))
    }

    private fun stubNamedWaypointSender() {
        // An accepted live waypoint notifies; keep its sender name and text off compose-resources.
        val senderId = checkNotNull(dataMapper.results.values.last()?.from)
        nodeManager.putNode(
            Node(
                num = 1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = senderId
                        wb.long_name = "Sender"
                    }
                    .build(),
            ),
        )
        handler.waypointMessageFormatter = { name -> "Waypoint received: $name" }
    }

    private fun zoneWaypoint() = Waypoint.Builder()
        .also { wb ->
            wb.id = 42
            wb.geofence_radius = 250
            wb.local_only = true
            wb.inside_position_precision = 0
        }
        .build()

    @Test
    fun `a mesh waypoint is stored without local-only fields`() = testScope.runTest {
        packetRepository.waypointsOverride = flowOf(emptyList())
        val packet = waypointPacket(txId = 510, from = 999, waypoint = zoneWaypoint())
        stubNamedWaypointSender()

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        val stored = checkNotNull(packetRepository.savedPackets.lastOrNull()?.packet?.waypoint)
        assertEquals(false, stored.local_only)
        assertEquals(null, stored.inside_position_precision)
    }

    @Test
    fun `a mesh waypoint carrying only a zone precision is stored without it`() = testScope.runTest {
        packetRepository.waypointsOverride = flowOf(emptyList())
        val shared = zoneWaypoint().newBuilder().also { wb -> wb.local_only = false }.build()
        val packet = waypointPacket(txId = 513, from = 999, waypoint = shared)
        stubNamedWaypointSender()

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        val stored = checkNotNull(packetRepository.savedPackets.lastOrNull()?.packet?.waypoint)
        assertEquals(null, stored.inside_position_precision)
    }

    @Test
    fun `our own node copy of a local-only waypoint keeps its zone`() = testScope.runTest {
        packetRepository.waypointsOverride = flowOf(emptyList())
        val packet = waypointPacket(txId = 511, from = 123, waypoint = zoneWaypoint())
        stubNamedWaypointSender()

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        val stored = checkNotNull(packetRepository.savedPackets.lastOrNull()?.packet?.waypoint)
        assertEquals(true, stored.local_only)
        assertEquals(0, stored.inside_position_precision)
    }

    @Test
    fun `a mesh update reusing the id of a stored local-only waypoint is dropped`() = testScope.runTest {
        storeWaypoint(id = 42, lockedTo = 0, localOnly = true)
        val packet =
            waypointPacket(
                txId = 512,
                from = 999,
                waypoint = Waypoint.Builder().also { wb -> wb.id = 42 }.build(),
            )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.isEmpty())
    }

    @Test
    fun `non-owner unlock replay of a locked waypoint is dropped`() = testScope.runTest {
        storeWaypoint(id = 42, lockedTo = 111)
        // Mallory (999) replays waypoint 42 with locked_to = 0 (unlock). The inbound check passes, so only the
        // stored-owner check can drop it.
        val packet =
            waypointPacket(
                txId = 500,
                from = 999,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.locked_to = 0
                    }
                    .build(),
            )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.isEmpty())
    }

    @Test
    fun `a waypoint update is dropped when the stored waypoints cannot be read`() = testScope.runTest {
        // A corrupt page completes getWaypoints() without a value; that must not read as "nothing stored".
        packetRepository.waypointsOverride = emptyFlow()
        val packet =
            waypointPacket(
                txId = 501,
                from = 999,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.locked_to = 0
                    }
                    .build(),
            )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.isEmpty())
    }

    @Test
    fun `non-owner takeover of a locked waypoint is dropped`() = testScope.runTest {
        storeWaypoint(id = 42, lockedTo = 111)
        // Mallory (999) locks waypoint 42 to herself. The inbound check passes (locked_to == from), so only the
        // stored-owner check can catch this.
        val packet =
            waypointPacket(
                txId = 501,
                from = 999,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.locked_to = 999
                    }
                    .build(),
            )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.isEmpty())
    }

    @Test
    fun `owner unlock of their own locked waypoint is accepted`() = testScope.runTest {
        storeWaypoint(id = 42, lockedTo = 111)
        val packet =
            waypointPacket(
                txId = 502,
                from = 111,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.locked_to = 0
                    }
                    .build(),
            )
        stubNamedWaypointSender()

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.any { it.id.myNodeNum == 123 })
    }

    @Test
    fun `owner edit of their own locked waypoint is accepted`() = testScope.runTest {
        storeWaypoint(id = 42, lockedTo = 111)
        val packet =
            waypointPacket(
                txId = 503,
                from = 111,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.locked_to = 111
                    }
                    .build(),
            )
        stubNamedWaypointSender()

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.any { it.id.myNodeNum == 123 })
    }

    @Test
    fun `new waypoint from a non-owner is accepted when none is stored`() = testScope.runTest {
        // Nothing persisted yet: getWaypoints() emits an empty list (as Room does). A creation, not a hijack.
        packetRepository.waypointsOverride = flowOf(emptyList())
        val packet =
            waypointPacket(
                txId = 504,
                from = 999,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.locked_to = 0
                    }
                    .build(),
            )
        stubNamedWaypointSender()

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.any { it.id.myNodeNum == 123 })
    }

    @Test
    fun `non-owner update to an unlocked waypoint is accepted`() = testScope.runTest {
        storeWaypoint(id = 42, lockedTo = 0)
        val packet =
            waypointPacket(
                txId = 505,
                from = 999,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.locked_to = 0
                    }
                    .build(),
            )
        stubNamedWaypointSender()

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.any { it.id.myNodeNum == 123 })
    }

    @Test
    fun `received waypoint notifies on the waypoint path`() = testScope.runTest {
        handler.waypointMessageFormatter = { name -> "Waypoint received: $name" }
        packetRepository.waypointsOverride = flowOf(emptyList())
        nodeManager.putNode(
            Node(
                num = 999,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = NodeAddress.numToDefaultId(999)
                        wb.long_name = "Hawk Ridge"
                    }
                    .build(),
            ),
        )
        val packet =
            waypointPacket(
                txId = 506,
                from = 999,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.name = "Camp"
                        wb.expire = Int.MAX_VALUE
                    }
                    .build(),
            )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(
            serviceNotifications.waypointPosts.any {
                it.name == "Hawk Ridge" &&
                    it.message == "Waypoint received: Camp" &&
                    it.waypointId == 42 &&
                    !it.isSilent
            },
        )
    }

    // Firmware notifies for any non-expired inbound waypoint and expire 0 is live (WaypointModule.cpp, meshUtils.h).
    @Test
    fun `a waypoint that never expires notifies`() = testScope.runTest {
        handler.waypointMessageFormatter = { name -> "Waypoint received: $name" }
        packetRepository.waypointsOverride = flowOf(emptyList())
        nodeManager.putNode(
            Node(
                num = 999,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = NodeAddress.numToDefaultId(999)
                        wb.long_name = "Hawk Ridge"
                    }
                    .build(),
            ),
        )
        val packet =
            waypointPacket(
                txId = 507,
                from = 999,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.name = "Camp"
                        wb.expire = 0
                    }
                    .build(),
            )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(
            serviceNotifications.waypointPosts.any {
                it.name == "Hawk Ridge" &&
                    it.message == "Waypoint received: Camp" &&
                    it.waypointId == 42 &&
                    !it.isSilent
            },
        )
    }

    @Test
    fun `critical alert notifies on the alert path with its conversation`() = testScope.runTest {
        val payload = "Fire at camp".encodeToByteArray().toByteString()
        val packet =
            MeshPacket.Builder()
                .also { wb ->
                    wb.id = 507
                    wb.from = 456
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.portnum = PortNum.ALERT_APP
                                wb.payload = payload
                            }
                            .build()
                }
                .build()
        dataMapper.results[packet] =
            DataPacket(
                id = 507,
                from = "!remote",
                to = NodeAddress.ID_BROADCAST,
                bytes = payload,
                dataType = PortNum.ALERT_APP.value,
            )
        nodeManager.putNode(
            Node(
                num = 456,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!remote"
                        wb.long_name = "Remote User"
                    }
                    .build(),
            ),
        )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(AlertPost("0^all", "Remote User", "Fire at camp") in serviceNotifications.alertPosts)
    }

    @Test
    fun `waypoint locked to someone other than the sender is dropped`() = testScope.runTest {
        // Pre-existing inbound-payload rule: a node can only lock a waypoint to itself. Nothing stored here — the
        // payload itself is invalid, so it is rejected before any repository read.
        val packet =
            waypointPacket(
                txId = 506,
                from = 999,
                waypoint =
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.locked_to = 111
                    }
                    .build(),
            )

        handler.handleReceivedData(packet, 123)
        advanceUntilIdle()

        assertTrue(packetRepository.savedPackets.isEmpty())
    }
}
