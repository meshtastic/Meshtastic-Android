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
package org.meshtastic.feature.node.list

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.TemperatureUnit
import org.meshtastic.core.model.Node
import org.meshtastic.core.testing.device.FakeDeviceHardwareRepository
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakeLocaleUnitsProvider
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.feature.node.detail.FakeNodeManagementActions
import org.meshtastic.feature.node.detail.FakeNodeRequestActions
import org.meshtastic.feature.node.domain.usecase.FakeGetFilteredNodesUseCase
import org.meshtastic.sdk.ConnectionState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalCoroutinesApi::class)
class NodeListViewModelTest {

    private lateinit var viewModel: NodeListViewModel
    private lateinit var nodeRepository: FakeNodeRepository
    private lateinit var radioController: FakeRadioController
    private lateinit var radioInterfaceService: FakeRadioInterfaceService
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val connectionStateProvider = FakeServiceRepository()
    private val nodeFilterPreferences = NodeFilterPreferences(FakeUiPrefs())
    private val nodeManager = FakeNodeManager()
    private val localeUnitsProvider = FakeLocaleUnitsProvider()
    private val nodeManagementActions = FakeNodeManagementActions()
    private val nodeRequestActions = FakeNodeRequestActions()
    private val getFilteredNodesUseCase = FakeGetFilteredNodesUseCase()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        nodeRepository = FakeNodeRepository()
        radioController = FakeRadioController()
        radioInterfaceService = FakeRadioInterfaceService()

        nodeManager.reportsHeardOnCurrentLora.value = true
        nodeManager.isNodeDbReady.value = true

        viewModel = createViewModel()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(prefs: NodeFilterPreferences = nodeFilterPreferences) = NodeListViewModel(
        savedStateHandle = SavedStateHandle(),
        nodeRepository = nodeRepository,
        radioConfigRepository = radioConfigRepository,
        connectionStateProvider = connectionStateProvider,
        adminController = radioController,
        radioInterfaceService = radioInterfaceService,
        deviceHardwareRepository = FakeDeviceHardwareRepository(),
        nodeManagementActions = nodeManagementActions,
        nodeRequestActions = nodeRequestActions,
        getFilteredNodesUseCase = getFilteredNodesUseCase,
        nodeFilterPreferences = prefs,
        nodeManager = nodeManager,
        localeUnitsProvider = localeUnitsProvider,
    )

    @Test
    fun testInitialization() {
        assertNotNull(viewModel)
    }

    @Test
    fun `nodeList emits updates when repository changes`() = runTest {
        val nodesFlow = MutableStateFlow<List<Node>>(emptyList())
        getFilteredNodesUseCase.nodes = nodesFlow

        val vm = createViewModel()
        vm.nodeList.test {
            // Initial value from stateIn
            assertEquals(emptyList(), awaitItem())

            // Trigger update
            val testNodes = TestDataFactory.createTestNodes(3)
            nodesFlow.value = testNodes

            assertEquals(3, awaitItem().size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * The regression this guards: units used to be snapshotted at construction, so a user changing their regional
     * preferences kept seeing the old ones until the screen was rebuilt.
     */
    @Test
    fun `nodesUiState follows a mid-session units change`() = runTest {
        val vm = createViewModel()
        vm.nodesUiState.test {
            val initial = awaitItem()
            assertEquals(MeasurementSystem.METRIC, initial.distanceUnits)
            assertEquals(false, initial.tempInFahrenheit)

            // The provider exposes these as independent flows, so verify each transition without assuming atomicity.
            localeUnitsProvider.set(system = MeasurementSystem.IMPERIAL)

            val distanceUpdated = awaitItem()
            assertEquals(MeasurementSystem.IMPERIAL, distanceUpdated.distanceUnits)
            assertEquals(false, distanceUpdated.tempInFahrenheit)

            localeUnitsProvider.set(temperature = TemperatureUnit.FAHRENHEIT)

            val temperatureUpdated = awaitItem()
            assertEquals(MeasurementSystem.IMPERIAL, temperatureUpdated.distanceUnits)
            assertEquals(true, temperatureUpdated.tempInFahrenheit)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `isActive is false for the default filter`() {
        assertEquals(false, NodeFilterState().isActive)
    }

    @Test
    fun `isActive is true when unknown nodes are opted out`() {
        // includeUnknown defaults to true, so a persisted false is a user-applied narrowing filter.
        assertEquals(true, NodeFilterState(includeUnknown = false).isActive)
    }

    @Test
    fun `connectionState reflects serviceRepository state`() = runTest {
        val vm = createViewModel()
        vm.connectionState.test {
            assertEquals(ConnectionState.Disconnected, awaitItem())
            connectionStateProvider.setConnectionState(ConnectionState.Connected)
            assertEquals(ConnectionState.Connected, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun unheardNode(num: Int) =
        TestDataFactory.createTestNode(num = num, userId = "!0000000$num").copy(heardOnCurrentLora = false)

    private fun seedUnheardNodes(vararg nums: Int) {
        val ourNode = TestDataFactory.createTestNode(num = 99, userId = "!00000099")
        nodeRepository.setOurNode(ourNode)
        nodeRepository.setNodes(listOf(ourNode) + nums.map(::unheardNode))
    }

    @Test
    fun `a kept node is no longer offered by the unheard banner`() = runTest {
        val uiPrefs = FakeUiPrefs()
        seedUnheardNodes(1, 2)
        val vm = createViewModel(NodeFilterPreferences(uiPrefs))

        vm.unheardBannerNodes.test {
            assertEquals(listOf(1, 2), expectMostRecentItem().map { it.num })

            vm.keepUnheardNodes(listOf(unheardNode(1)))
            assertEquals(listOf(2), awaitItem().map { it.num })
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(setOf(1), uiPrefs.keptUnheardNodes.value)
    }

    @Test
    fun `a kept node heard again leaves the kept set`() = runTest {
        val uiPrefs = FakeUiPrefs()
        seedUnheardNodes(1, 2)
        createViewModel(NodeFilterPreferences(uiPrefs))
        uiPrefs.keepUnheardNodes(setOf(1, 2))

        nodeRepository.upsert(unheardNode(1).copy(heardOnCurrentLora = true))

        assertEquals(setOf(2), uiPrefs.keptUnheardNodes.value)
    }

    @Test
    fun `kept nodes are not pruned before the heard flags are authoritative`() = runTest {
        val uiPrefs = FakeUiPrefs()
        nodeManager.isNodeDbReady.value = false
        seedUnheardNodes(1)
        createViewModel(NodeFilterPreferences(uiPrefs))
        uiPrefs.keepUnheardNodes(setOf(1))

        // A row left heard by an earlier session, before this session's NodeInfo install lands.
        nodeRepository.upsert(unheardNode(1).copy(heardOnCurrentLora = true))
        assertEquals(setOf(1), uiPrefs.keptUnheardNodes.value)

        nodeManager.reportsHeardOnCurrentLora.value = false
        nodeManager.isNodeDbReady.value = true
        assertEquals(setOf(1), uiPrefs.keptUnheardNodes.value)
    }
}
