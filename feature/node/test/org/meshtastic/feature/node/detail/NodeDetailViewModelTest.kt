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
package org.meshtastic.feature.node.detail

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.domain.usecase.session.EnsureSessionResult
import org.meshtastic.core.domain.usecase.session.ObserveRemoteAdminSessionStatusUseCase
import org.meshtastic.core.model.Node
import org.meshtastic.core.navigation.SettingsRoute
import org.meshtastic.core.repository.LocalNodeUnavailableException
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.testing.admin.FakeEnsureRemoteAdminSession
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.feature.node.component.NodeMenuAction
import org.meshtastic.feature.node.domain.usecase.FakeGetNodeDetailsUseCase
import org.meshtastic.proto.Routing
import org.meshtastic.proto.User
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalCoroutinesApi::class)
class NodeDetailViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var viewModel: NodeDetailViewModel
    private val nodeManagementActions = FakeNodeManagementActions()
    private val nodeRequestActions = FakeNodeRequestActions()
    private val getNodeDetailsUseCase = FakeGetNodeDetailsUseCase()
    private val packetRepository = FakePacketRepository()
    private val ensureRemoteAdminSession = FakeEnsureRemoteAdminSession()
    private val observeRemoteAdminSessionStatus = ObserveRemoteAdminSessionStatusUseCase(FakeRadioInterfaceService())
    private val snackbarManager = RecordingSnackbarManager()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        snackbarManager.messages.clear()
        viewModel = createViewModel(1234)
    }

    private fun createViewModel(nodeId: Int?) = NodeDetailViewModel(
        savedStateHandle = SavedStateHandle(if (nodeId != null) mapOf("destNum" to nodeId) else emptyMap()),
        nodeManagementActions = nodeManagementActions,
        nodeRequestActions = nodeRequestActions,
        getNodeDetailsUseCase = getNodeDetailsUseCase,
        packetRepository = packetRepository,
        ensureRemoteAdminSession = ensureRemoteAdminSession,
        observeRemoteAdminSessionStatus = observeRemoteAdminSessionStatus,
        snackbarManager = snackbarManager,
        resolveUiText = resolveNodeDetailUiTextForTest,
    )

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testInitialization() {
        assertNotNull(viewModel)
    }

    @Test
    fun `uiState emits updates from useCase`() = runTest(testDispatcher) {
        val node = Node(num = 1234, user = User.Builder().also { wb -> wb.id = "!1234" }.build())
        val stateFlow = MutableStateFlow(NodeDetailUiState(node = node))
        getNodeDetailsUseCase.flows[1234] = stateFlow

        val vm = createViewModel(1234)

        vm.uiState.test {
            // State from useCase (delivered immediately due to UnconfinedTestDispatcher)
            val state = awaitItem()
            assertEquals(1234, state.node?.num)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `handleNodeMenuAction delegates to nodeManagementActions for Mute`() = runTest(testDispatcher) {
        val node = Node(num = 1234, user = User.Builder().also { wb -> wb.id = "!1234" }.build())

        viewModel.handleNodeMenuAction(NodeMenuAction.Mute(node))

        assertEquals(listOf(node), nodeManagementActions.muteRequests)
    }

    @Test
    fun `handleNodeMenuAction delegates to nodeRequestActions for Traceroute`() = runTest(testDispatcher) {
        val node =
            Node(
                num = 1234,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!1234"
                        wb.long_name = "Test Node"
                    }
                    .build(),
            )

        viewModel.handleNodeMenuAction(NodeMenuAction.TraceRoute(node))

        assertEquals(
            listOf(FakeNodeRequestActions.Request(1234, "Test Node")),
            nodeRequestActions.tracerouteRequests,
        )
    }

    @Test
    fun `handleNodeMenuAction forwards secondary channelIndex for channel-encrypted requests`() =
        runTest(testDispatcher) {
            val node =
                Node(
                    num = 1234,
                    user =
                    User.Builder()
                        .also { wb ->
                            wb.id = "!1234"
                            wb.long_name = "Test Node"
                        }
                        .build(),
                )

            viewModel.handleNodeMenuAction(NodeMenuAction.RequestUserInfo(node, channelIndex = 2))
            viewModel.handleNodeMenuAction(NodeMenuAction.RequestPosition(node, channelIndex = 3))
            viewModel.handleNodeMenuAction(NodeMenuAction.TraceRoute(node, channelIndex = 1))

            assertEquals(
                listOf(FakeNodeRequestActions.Request(1234, "Test Node", channelIndex = 2)),
                nodeRequestActions.userInfoRequests,
            )
            assertEquals(
                listOf(3),
                nodeRequestActions.positionRequests.map { it.channelIndex },
            )
            assertEquals(
                listOf(FakeNodeRequestActions.Request(1234, "Test Node", channelIndex = 1)),
                nodeRequestActions.tracerouteRequests,
            )
        }

    @Test
    fun `openRemoteAdmin navigates to settings when session is already active`() = runTest(testDispatcher) {
        ensureRemoteAdminSession.answer = { EnsureSessionResult.AlreadyActive }

        viewModel.navigationEvents.test {
            viewModel.openRemoteAdmin(1234)

            assertEquals(SettingsRoute.Settings(1234), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }

        assertEquals(listOf(1234), ensureRemoteAdminSession.requests)
    }

    @Test
    fun `openRemoteAdmin shows disconnected snackbar when radio is disconnected`() = runTest(testDispatcher) {
        ensureRemoteAdminSession.answer = { EnsureSessionResult.Disconnected }
        val expectedMessage = "Connect to a radio to administer remote nodes."

        viewModel.openRemoteAdmin(1234)
        runCurrent()

        assertEquals(listOf(expectedMessage), snackbarManager.messages)
        assertEquals(listOf(1234), ensureRemoteAdminSession.requests)
    }

    @Test
    fun `openRemoteAdmin shows timeout snackbar when node is unreachable`() = runTest(testDispatcher) {
        ensureRemoteAdminSession.answer = { EnsureSessionResult.Timeout }
        val expectedMessage = "Could not reach node — try again or move closer."

        viewModel.openRemoteAdmin(1234)
        runCurrent()

        assertEquals(listOf(expectedMessage), snackbarManager.messages)
        assertEquals(listOf(1234), ensureRemoteAdminSession.requests)
    }

    @Test
    fun `openRemoteAdmin shows the refusal when the node rejects our admin key`() = runTest(testDispatcher) {
        ensureRemoteAdminSession.answer = {
            EnsureSessionResult.Rejected(Routing.Error.ADMIN_PUBLIC_KEY_UNAUTHORIZED.value)
        }

        viewModel.openRemoteAdmin(1234)
        runCurrent()

        assertEquals(listOf(ADMIN_KEY_UNAUTHORIZED_TEXT), snackbarManager.messages)
    }

    @Test
    fun `openRemoteAdmin treats a nak from another node as unreachable`() = runTest(testDispatcher) {
        ensureRemoteAdminSession.answer = { EnsureSessionResult.Rejected(Routing.Error.MAX_RETRANSMIT.value) }

        viewModel.openRemoteAdmin(1234)
        runCurrent()

        assertEquals(listOf("Could not reach node — try again or move closer."), snackbarManager.messages)
    }

    @Test
    fun `openRemoteAdmin surfaces rejection and releases the in-flight guard`() = runTest(testDispatcher) {
        ensureRemoteAdminSession.answer = { throw RadioRequestRejectedException("Metadata request") }

        viewModel.openRemoteAdmin(1234)
        runCurrent()
        viewModel.openRemoteAdmin(1234)
        runCurrent()

        assertEquals(listOf(NODE_REQUEST_SEND_FAILED_TEXT, NODE_REQUEST_SEND_FAILED_TEXT), snackbarManager.messages)
        assertEquals(listOf(1234, 1234), ensureRemoteAdminSession.requests)
    }

    @Test
    fun `openRemoteAdmin surfaces local node loss and releases the in-flight guard`() = runTest(testDispatcher) {
        ensureRemoteAdminSession.answer = { throw LocalNodeUnavailableException("Remote admin") }

        viewModel.openRemoteAdmin(1234)
        runCurrent()
        viewModel.openRemoteAdmin(1234)
        runCurrent()

        assertEquals(listOf(NODE_REQUEST_SEND_FAILED_TEXT, NODE_REQUEST_SEND_FAILED_TEXT), snackbarManager.messages)
        assertEquals(listOf(1234, 1234), ensureRemoteAdminSession.requests)
    }
}
