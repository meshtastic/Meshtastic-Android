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

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.SavedStateHandle
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.Node
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.open_compass
import org.meshtastic.core.testing.FakeDeviceHardwareRepository
import org.meshtastic.core.testing.FakeLocaleUnitsProvider
import org.meshtastic.core.testing.FakeNodeRepository
import org.meshtastic.core.testing.FakeRadioController
import org.meshtastic.core.testing.FakeRadioInterfaceService
import org.meshtastic.core.testing.FakeUiPrefs
import org.meshtastic.core.ui.component.SEARCH_BAR_EXPANDED_TAG_SUFFIX
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.node.component.NODE_FILTER_SEARCH_BAR_INPUT_FIELD_TAG
import org.meshtastic.feature.node.detail.NodeManagementActions
import org.meshtastic.feature.node.detail.NodeRequestActions
import org.meshtastic.feature.node.domain.usecase.GetFilteredNodesUseCase
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.Position
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class NodeListSearchCollapseTest {

    private lateinit var nodeRepository: FakeNodeRepository
    private lateinit var viewModel: NodeListViewModel

    private val localNode =
        Node(
            num = 1,
            user =
            User.Builder()
                .also { wb ->
                    wb.id = "!00000001"
                    wb.long_name = "Local"
                    wb.short_name = "LOC"
                }
                .build(),
        )

    private val remoteNode =
        Node(
            num = 42,
            user =
            User.Builder()
                .also { wb ->
                    wb.id = "!0000002a"
                    wb.long_name = "Satan"
                    wb.short_name = "SATN"
                }
                .build(),
            position =
            Position.Builder()
                .also { wb ->
                    wb.latitude_i = 450_000_000
                    wb.longitude_i = -1_220_000_000
                }
                .build(),
        )

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        nodeRepository =
            FakeNodeRepository().apply {
                setOurNode(localNode)
                setNodes(listOf(localNode, remoteNode))
            }

        val radioConfigRepository: org.meshtastic.core.repository.RadioConfigRepository = mock(MockMode.autofill)
        every { radioConfigRepository.localConfigFlow } returns MutableStateFlow(LocalConfig.Builder().build())

        val connectionStateProvider: org.meshtastic.core.repository.ConnectionStateProvider = mock(MockMode.autofill)
        every { connectionStateProvider.connectionState } returns MutableStateFlow(ConnectionState.Connected)

        val nodeManager: org.meshtastic.core.repository.NodeManager = mock(MockMode.autofill)
        every { nodeManager.reportsHeardOnCurrentLora } returns MutableStateFlow(true)
        every { nodeManager.isNodeDbReady } returns MutableStateFlow(true)

        val nodeManagementActions: NodeManagementActions = mock(MockMode.autofill)
        val nodeRequestActions: NodeRequestActions = mock(MockMode.autofill)
        every { nodeRequestActions.lastTracerouteTime } returns MutableStateFlow(null)

        val getFilteredNodesUseCase: GetFilteredNodesUseCase = mock(MockMode.autofill)
        every { getFilteredNodesUseCase.invoke(any(), any()) } returns MutableStateFlow(listOf(remoteNode))

        viewModel =
            NodeListViewModel(
                savedStateHandle = SavedStateHandle(),
                nodeRepository = nodeRepository,
                radioConfigRepository = radioConfigRepository,
                connectionStateProvider = connectionStateProvider,
                adminController = FakeRadioController(),
                radioInterfaceService = FakeRadioInterfaceService(),
                deviceHardwareRepository = FakeDeviceHardwareRepository(),
                nodeManagementActions = nodeManagementActions,
                nodeRequestActions = nodeRequestActions,
                getFilteredNodesUseCase = getFilteredNodesUseCase,
                nodeFilterPreferences = NodeFilterPreferences(FakeUiPrefs()),
                nodeManager = nodeManager,
                localeUnitsProvider = FakeLocaleUnitsProvider(),
            )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun selectingNodeFromExpandedSearchCollapsesOverlayAndNavigates() = runComposeUiTest {
        val expandedTag = NODE_FILTER_SEARCH_BAR_INPUT_FIELD_TAG + SEARCH_BAR_EXPANDED_TAG_SUFFIX
        var navigatedNodeId: Int? = null

        setContent {
            AppTheme {
                NodeListScreen(
                    navigateToNodeDetails = { navigatedNodeId = it },
                    viewModel = viewModel,
                )
            }
        }

        onNodeWithTag(NODE_FILTER_SEARCH_BAR_INPUT_FIELD_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag(expandedTag).assertIsDisplayed() }.isSuccess &&
                onAllNodesWithText("Satan").fetchSemanticsNodes().size >= 2
        }

        onAllNodesWithText("Satan").onLast().performClick()
        waitForIdle()

        assertEquals(42, navigatedNodeId)
        onNodeWithTag(expandedTag).assertDoesNotExist()
    }

    @Test
    fun compassMenuActionFromExpandedSearchCollapsesOverlayAndNavigates() = runComposeUiTest {
        val expandedTag = NODE_FILTER_SEARCH_BAR_INPUT_FIELD_TAG + SEARCH_BAR_EXPANDED_TAG_SUFFIX
        val compassLabel = getString(Res.string.open_compass)
        var navigatedCompassNodeId: Int? = null

        setContent {
            AppTheme {
                NodeListScreen(
                    navigateToNodeDetails = {},
                    viewModel = viewModel,
                    navigateToCompass = { navigatedCompassNodeId = it },
                )
            }
        }

        onNodeWithTag(NODE_FILTER_SEARCH_BAR_INPUT_FIELD_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag(expandedTag).assertIsDisplayed() }.isSuccess &&
                onAllNodesWithText("Satan").fetchSemanticsNodes().size >= 2
        }

        onAllNodesWithText("Satan").onLast().performTouchInput { longClick() }
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithText(compassLabel).assertIsDisplayed() }.isSuccess
        }
        onNodeWithText(compassLabel).performClick()
        waitForIdle()

        assertEquals(42, navigatedCompassNodeId)
        onNodeWithTag(expandedTag).assertDoesNotExist()
    }
}
