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
package org.meshtastic.feature.map

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.MapFilterPrefs
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.testing.network.FakeNetworkRepository
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakeLocaleUnitsProvider
import org.meshtastic.core.testing.prefs.FakeMapPrefs
import org.meshtastic.core.testing.prefs.FakeNotificationPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.proto.Config
import org.meshtastic.proto.Position
import org.meshtastic.proto.Waypoint
import org.meshtastic.sdk.ConnectionState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalCoroutinesApi::class)
class BaseMapViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var viewModel: BaseMapViewModel
    private lateinit var nodeRepository: FakeNodeRepository
    private lateinit var radioController: FakeRadioController
    private lateinit var radioConfigRepository: FakeRadioConfigRepository
    private val mapPrefs = FakeMapPrefs()
    private val storedFilters = mapPrefs.mapFilters
    private val packetRepository = FakePacketRepository()
    private val localeUnitsProvider = FakeLocaleUnitsProvider()
    private val networkRepository = FakeNetworkRepository()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        nodeRepository = FakeNodeRepository()
        radioController = FakeRadioController()
        radioConfigRepository = FakeRadioConfigRepository()
        radioController.setConnectionState(ConnectionState.Disconnected)

        storedFilters.value = MapFilterPrefs(showWaypoints = false, showPrecisionCircle = false)

        viewModel =
            BaseMapViewModel(
                mapPrefs = mapPrefs,
                nodeRepository = nodeRepository,
                packetRepository = packetRepository,
                radioController = radioController,
                radioConfigRepository = radioConfigRepository,
                notificationPrefs = FakeNotificationPrefs(),
                localeUnitsProvider = localeUnitsProvider,
                networkRepository = networkRepository,
            )
    }

    private fun seedWaypoints(vararg waypoints: DataPacket) {
        packetRepository.seedPackets(
            waypoints.mapIndexed { i, wp -> Triple(PersistedPacketId(myNodeNum = 1, uuid = i + 1L), wp.to ?: "", wp) },
        )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun seedLocalOnlyZone(): DataPacket {
        nodeRepository.setMyNodeInfo(
            MyNodeInfo(
                myNodeNum = MY_NODE_NUM,
                hasGPS = false,
                model = null,
                firmwareVersion = null,
                minAppVersion = 0,
                hasWifi = false,
                deviceId = null,
            ),
        )
        val zone =
            Waypoint.Builder()
                .also { wb ->
                    wb.id = 7
                    wb.geofence_radius = 250
                    wb.local_only = true
                    wb.inside_position_precision = 0
                }
                .build()
        return DataPacket(NodeAddress.numToDefaultId(MY_NODE_NUM), 0, zone).also { seedWaypoints(it) }
    }

    @Test
    fun `deleting a local-only waypoint expires it on our node`() = runTest(testDispatcher) {
        seedLocalOnlyZone()
        radioController.setConnectionState(ConnectionState.Connected)

        viewModel.deleteWaypoint(7).join()

        val sent = radioController.sentPackets.single()
        assertEquals(NodeAddress.numToDefaultId(MY_NODE_NUM), sent.to)
        assertEquals(1, sent.waypoint?.expire)
        assertEquals(emptyList(), packetRepository.getWaypoints().first())
    }

    @Test
    fun `a local-only waypoint stays while no node is connected to expire it`() = runTest(testDispatcher) {
        val zone = seedLocalOnlyZone()

        viewModel.deleteWaypoint(7).join()

        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(listOf(zone.waypoint), packetRepository.getWaypoints().first().map { it.waypoint })
    }

    @Test
    fun testInitialization() {
        assertNotNull(viewModel)
    }

    /** The map renders distance, altitude and speed, so it has to follow a mid-session units change too. */
    @Test
    fun `displayUnits follows a mid-session units change`() = runTest(testDispatcher) {
        viewModel.displayUnits.test {
            assertEquals(MeasurementSystem.METRIC, awaitItem())

            localeUnitsProvider.set(system = MeasurementSystem.IMPERIAL)

            assertEquals(MeasurementSystem.IMPERIAL, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testMyNodeInfoFlow() = runTest(testDispatcher) {
        viewModel.myNodeInfo.test {
            assertEquals(null, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testNodesWithPositionStartsEmpty() = runTest(testDispatcher) {
        viewModel.nodesWithPosition.test {
            assertEquals(emptyList(), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the map's node set hides ignored nodes by default`() = runTest(testDispatcher) {
        nodeRepository.setNodes(listOf(positioned(1), positioned(2, isIgnored = true)))

        viewModel.nodesWithPosition.test {
            assertEquals(listOf(1), awaitItem().map { it.num })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the map's node set carries ignored nodes once the filter asks for them`() = runTest(testDispatcher) {
        // The filter rule lives in MapNodePolicy, but the node list reaching it is built here — and it used to
        // discard every ignored node unconditionally, so the toggle had nothing to add back.
        // Set on the prefs flow, after the view model was built: that is the DataStore-arrives-late case, which
        // used to be lost because the view model snapshotted `.value` into a mirror nothing updated.
        nodeRepository.setNodes(listOf(positioned(1), positioned(2, isIgnored = true)))
        storedFilters.value = storedFilters.value.copy(showIgnored = true)

        viewModel.nodesWithPosition.test {
            assertEquals(listOf(1, 2), awaitItem().map { it.num }.sorted())
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun positioned(num: Int, isIgnored: Boolean = false) = Node(
        num = num,
        position =
        Position.Builder()
            .also { wb ->
                wb.latitude_i = 450_000_000
                wb.longitude_i = -1_220_000_000
            }
            .build(),
        isIgnored = isIgnored,
    )

    @Test
    fun testConnectionStateFlow() = runTest(testDispatcher) {
        viewModel.isConnected.test {
            // Initially reflects radioController state (which is Disconnected in FakeRadioController default)
            assertEquals(false, awaitItem())

            radioController.setConnectionState(ConnectionState.Connected)
            assertEquals(true, awaitItem())

            radioController.setConnectionState(ConnectionState.Disconnected)
            assertEquals(false, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testNodeRepositoryIntegration() = runTest(testDispatcher) {
        val testNodes = TestDataFactory.createTestNodes(3)
        nodeRepository.setNodes(testNodes)

        assertEquals(3, nodeRepository.nodeDBbyNum.value.size)
    }

    @Test
    fun testWaypointsIncludeFutureExpirations() = runTest(testDispatcher) {
        val now = nowSeconds.toInt()
        val futureWaypoint = waypointPacket(id = 1, expire = now + 60)

        viewModel.waypoints.test {
            assertEquals(emptyMap(), awaitItem())

            seedWaypoints(futureWaypoint)

            assertEquals(mapOf(1 to futureWaypoint), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testWaypointsExcludeBoundaryExpirations() = runTest(testDispatcher) {
        val now = nowSeconds.toInt()
        val expiredAtNowWaypoint = waypointPacket(id = 2, expire = now)

        viewModel.waypoints.test {
            assertEquals(emptyMap(), awaitItem())

            seedWaypoints(expiredAtNowWaypoint)

            expectNoEvents()
            assertEquals(emptyMap(), viewModel.waypoints.value)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testWaypointsIncludeNeverExpiringWaypoints() = runTest(testDispatcher) {
        val neverExpiresWaypoint = waypointPacket(id = 3, expire = 0)

        viewModel.waypoints.test {
            assertEquals(emptyMap(), awaitItem())

            seedWaypoints(neverExpiresWaypoint)

            assertEquals(mapOf(3 to neverExpiresWaypoint), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testWaypointsFilterMixedExpiredAndActiveWaypoints() = runTest(testDispatcher) {
        val now = nowSeconds.toInt()
        val expiredWaypoint = waypointPacket(id = 4, expire = now - 1)
        val activeWaypoint = waypointPacket(id = 5, expire = now + 60)
        val neverExpiresWaypoint = waypointPacket(id = 6, expire = 0)

        viewModel.waypoints.test {
            assertEquals(emptyMap(), awaitItem())

            seedWaypoints(expiredWaypoint, activeWaypoint, neverExpiresWaypoint)

            assertEquals(
                mapOf(
                    activeWaypoint.waypoint!!.id to activeWaypoint,
                    neverExpiresWaypoint.waypoint!!.id to neverExpiresWaypoint,
                ),
                awaitItem(),
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `toggling a role keeps role names this build does not know`() {
        // decodeExcludedRoles drops names the current protobufs do not define, so decoding and re-encoding on every
        // toggle would silently discard a role a newer build excluded.
        storedFilters.value = storedFilters.value.copy(excludedRoles = setOf("ROLE_FROM_A_NEWER_BUILD"))

        viewModel.toggleRoleExcluded(Config.DeviceConfig.Role.ROUTER)

        assertEquals(setOf("ROLE_FROM_A_NEWER_BUILD", "ROUTER"), storedFilters.value.excludedRoles)

        viewModel.toggleRoleExcluded(Config.DeviceConfig.Role.ROUTER)

        assertEquals(setOf("ROLE_FROM_A_NEWER_BUILD"), storedFilters.value.excludedRoles)
    }

    private fun waypointPacket(id: Int, expire: Int): DataPacket = DataPacket(
        to = NodeAddress.ID_BROADCAST,
        channel = 0,
        waypoint =
        Waypoint.Builder()
            .also { wb ->
                wb.id = id
                wb.name = "Waypoint $id"
                wb.expire = expire
            }
            .build(),
    )
}

private const val MY_NODE_NUM = 0x1234abcd
