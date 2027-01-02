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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.domain.usecase.session.EnsureRemoteAdminSessionUseCase
import org.meshtastic.core.domain.usecase.session.EnsureSessionResult
import org.meshtastic.core.domain.usecase.session.ObserveRemoteAdminSessionStatusUseCase
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.directMessageContactKey
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.getMessageRoutingErrorDetailResFrom
import org.meshtastic.core.model.getStringResFrom
import org.meshtastic.core.navigation.NodeDetailRoute
import org.meshtastic.core.navigation.Route
import org.meshtastic.core.navigation.SettingsRoute
import org.meshtastic.core.repository.LocalNodeUnavailableException
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.connect_radio_for_remote_admin
import org.meshtastic.core.resources.remote_admin_unreachable
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.core.ui.viewmodel.safeLaunch
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.feature.node.component.NodeMenuAction
import org.meshtastic.feature.node.domain.usecase.GetNodeDetailsUseCase
import org.meshtastic.feature.node.metrics.EnvironmentMetricsState
import org.meshtastic.feature.node.model.LogsType
import org.meshtastic.feature.node.model.MetricsState
import org.meshtastic.feature.node.model.SecondaryChannel
import org.meshtastic.proto.Routing
import org.meshtastic.sdk.AdminSessionStatus

private const val RADIO_REJECTION_LOG_MESSAGE = "Node-detail request rejected by the radio session"
private const val LOCAL_NODE_UNAVAILABLE_LOG_MESSAGE =
    "Node-detail request deferred until local node identity is available"

internal fun remoteAdminRefusalText(error: Int): StringResource =
    if (error == Routing.Error.MAX_RETRANSMIT.value || error == Routing.Error.NO_ROUTE.value) {
        Res.string.remote_admin_unreachable
    } else {
        getMessageRoutingErrorDetailResFrom(error) ?: getStringResFrom(error)
    }

/** UI state for the Node Details screen. */
@androidx.compose.runtime.Stable
data class NodeDetailUiState(
    val node: Node? = null,
    val nodeName: UiText = UiText.DynamicString(""),
    val ourNode: Node? = null,
    val metricsState: MetricsState = MetricsState.Empty,
    val environmentState: EnvironmentMetricsState = EnvironmentMetricsState(),
    val availableLogs: Set<LogsType> = emptySet(),
    val lastTracerouteTime: Long? = null,
    val lastRequestNeighborsTime: Long? = null,
    val sessionStatus: AdminSessionStatus = AdminSessionStatus.NoSession,
    val isEnsuringSession: Boolean = false,
    /**
     * Contact key of an existing direct-message thread with this node, or null. Held as the key rather than a flag: the
     * computed route uses [Node.channel] when the node has no public key, which would open a different, empty
     * conversation instead of the thread the message action was kept visible for.
     */
    val existingContactKey: String? = null,
    /** Enabled secondary channels (index 1..7) available for channel-encrypted node requests. */
    val secondaryChannels: List<SecondaryChannel> = emptyList(),
) {
    /** True when a direct-message thread with this node already exists, keyed either legacy or PKI. */
    val hasConversation: Boolean
        get() = existingContactKey != null
}

/**
 * ViewModel for the Node Details screen, coordinating data from the node database, mesh logs, and radio configuration.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@AssistedInject
@Suppress("LongParameterList")
class NodeDetailViewModel(
    @Assisted savedStateHandle: SavedStateHandle,
    private val nodeManagementActions: NodeManagementActions,
    private val nodeRequestActions: NodeRequestActions,
    getNodeDetailsUseCase: GetNodeDetailsUseCase,
    private val packetRepository: PacketRepository,
    private val ensureRemoteAdminSession: EnsureRemoteAdminSessionUseCase,
    observeRemoteAdminSessionStatus: ObserveRemoteAdminSessionStatusUseCase,
    private val snackbarManager: SnackbarManager,
    private val resolveUiText: suspend (UiText) -> String = { it.resolve() },
) : ViewModel() {
    @AssistedFactory
    @ViewModelAssistedFactoryKey(NodeDetailViewModel::class)
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ViewModelAssistedFactory {
        override fun create(extras: CreationExtras): NodeDetailViewModel = create(extras.createSavedStateHandle())

        fun create(savedStateHandle: SavedStateHandle): NodeDetailViewModel
    }

    private val nodeIdFromRoute: Int? = savedStateHandle.get<Int>("destNum")

    private val manualNodeId = MutableStateFlow<Int?>(null)
    private val activeNodeId =
        combine(MutableStateFlow(nodeIdFromRoute), manualNodeId) { fromRoute, manual -> manual ?: fromRoute }
            .distinctUntilChanged()

    private val isEnsuringSession = MutableStateFlow(false)

    private val sessionStatusFlow = activeNodeId.flatMapLatest { nodeId ->
        if (nodeId == null) flowOf(AdminSessionStatus.NoSession) else observeRemoteAdminSessionStatus(nodeId)
    }

    /** One-shot navigation events from session-bearing actions (e.g. successful remote-admin opens). */
    private val _navigationEvents = Channel<Route>(capacity = Channel.BUFFERED)
    val navigationEvents: Flow<Route> = _navigationEvents.receiveAsFlow()

    /**
     * Contact key of an existing DM thread with [nodeId], or null. A conversation can be keyed the legacy way (bare
     * node id) or with the PKI channel prefix, so match on the address rather than a single key spelling, and take the
     * most recently used key when a node has both.
     */
    private fun existingContactKeyFlow(nodeId: Int): Flow<String?> {
        val nodeIdString = NodeAddress.numToDefaultId(nodeId)
        return packetRepository.getContacts().map { contacts ->
            contacts.entries
                .filter { ContactKey(it.key).addressString == nodeIdString }
                .maxByOrNull { it.value.time }
                ?.key
        }
    }

    /** Primary UI state stream, combining identity, metrics, and global device metadata. */
    val uiState: StateFlow<NodeDetailUiState> =
        activeNodeId
            .flatMapLatest { nodeId ->
                if (nodeId == null) {
                    flowOf(NodeDetailUiState())
                } else {
                    combine(
                        getNodeDetailsUseCase(nodeId),
                        sessionStatusFlow,
                        isEnsuringSession,
                        existingContactKeyFlow(nodeId),
                    ) { base, sessionStatus, ensuring, existingContactKey ->
                        base.copy(
                            sessionStatus = sessionStatus,
                            isEnsuringSession = ensuring,
                            existingContactKey = existingContactKey,
                        )
                    }
                }
            }
            .stateInWhileSubscribed(initialValue = NodeDetailUiState())

    fun start(nodeId: Int) {
        if (manualNodeId.value != nodeId) {
            manualNodeId.value = nodeId
        }
    }

    /** Dispatches high-level node management actions like removal, muting, or favoriting. */
    fun handleNodeMenuAction(action: NodeMenuAction, onAfterRemove: () -> Unit = {}) {
        when (action) {
            is NodeMenuAction.Remove ->
                nodeManagementActions.requestRemoveNode(viewModelScope, action.node, onAfterRemove)

            is NodeMenuAction.Ignore -> nodeManagementActions.requestIgnoreNode(viewModelScope, action.node)

            is NodeMenuAction.Mute -> nodeManagementActions.requestMuteNode(viewModelScope, action.node)

            is NodeMenuAction.Favorite -> nodeManagementActions.requestFavoriteNode(viewModelScope, action.node)

            is NodeMenuAction.VerifyKey -> nodeManagementActions.requestVerifyKey(viewModelScope, action.node)

            is NodeMenuAction.RequestUserInfo ->
                safeLaunch(tag = "requestUserInfo") {
                    nodeRequestActions.requestUserInfo(
                        action.node.num,
                        action.node.effectiveLongName,
                        action.channelIndex,
                    )
                }

            is NodeMenuAction.RequestNeighborInfo ->
                safeLaunch(tag = "requestNeighborInfo") {
                    nodeRequestActions.requestNeighborInfo(action.node.num, action.node.effectiveLongName)
                }

            is NodeMenuAction.RequestPosition ->
                safeLaunch(tag = "requestPosition") {
                    nodeRequestActions.requestPosition(
                        action.node.num,
                        action.node.effectiveLongName,
                        channelIndex = action.channelIndex,
                    )
                }

            is NodeMenuAction.RequestTelemetry ->
                safeLaunch(tag = "requestTelemetry") {
                    nodeRequestActions.requestTelemetry(action.node.num, action.node.effectiveLongName, action.type)
                }

            is NodeMenuAction.TraceRoute ->
                safeLaunch(tag = "requestTraceroute") {
                    nodeRequestActions.requestTraceroute(
                        action.node.num,
                        action.node.effectiveLongName,
                        action.channelIndex,
                    )
                }

            else -> {}
        }
    }

    /**
     * Re-fetch device metadata (firmware/edition/role) for [destNum]. Refreshes the session passkey as a side effect.
     */
    fun refreshMetadata(destNum: Int, longName: String) = safeLaunch(tag = "refreshMetadata") {
        nodeRequestActions.refreshMetadata(destNum, longName)
    }

    /**
     * Ensure a remote-admin session passkey is fresh, then request navigation to the remote-admin screen. Surfaces a
     * snackbar with the appropriate guidance on [EnsureSessionResult.Disconnected], [EnsureSessionResult.Timeout] or
     * [EnsureSessionResult.Rejected].
     */
    fun openRemoteAdmin(destNum: Int) =
        ensureSessionThenNavigate(destNum, "openRemoteAdmin") { SettingsRoute.Settings(destNum) }

    /**
     * The shell is gated by the node's `security.admin_key` list, the same list the admin passkey exchange goes
     * through, so it needs the identical session check - just a different destination.
     */
    fun openRemoteShell(destNum: Int) =
        ensureSessionThenNavigate(destNum, "openRemoteShell") { NodeDetailRoute.RemoteShell(destNum) }

    private fun ensureSessionThenNavigate(destNum: Int, tag: String, destination: () -> Route) {
        // Atomic check-and-flip prevents a double-tap from queuing two passkey exchanges + two navigation events.
        if (!isEnsuringSession.compareAndSet(expect = false, update = true)) return
        safeLaunch(tag = tag) {
            try {
                when (val result = ensureRemoteAdminSession(destNum)) {
                    EnsureSessionResult.AlreadyActive,
                    EnsureSessionResult.Refreshed,
                    -> _navigationEvents.trySend(destination())

                    EnsureSessionResult.Disconnected -> {
                        val text = Res.string.connect_radio_for_remote_admin
                        snackbarManager.showSnackbar(resolveUiText(UiText.Resource(text)))
                    }

                    EnsureSessionResult.Timeout ->
                        snackbarManager.showSnackbar(
                            resolveUiText(UiText.Resource(Res.string.remote_admin_unreachable)),
                        )

                    is EnsureSessionResult.Rejected ->
                        snackbarManager.showSnackbar(
                            resolveUiText(UiText.Resource(remoteAdminRefusalText(result.routingError))),
                        )
                }
            } catch (e: RadioRequestRejectedException) {
                showNodeRequestFailure(e, RADIO_REJECTION_LOG_MESSAGE, snackbarManager, resolveUiText)
            } catch (e: LocalNodeUnavailableException) {
                showNodeRequestFailure(e, LOCAL_NODE_UNAVAILABLE_LOG_MESSAGE, snackbarManager, resolveUiText)
            } finally {
                isEnsuringSession.value = false
            }
        }
    }

    fun setNodeNotes(nodeNum: Int, notes: String) {
        safeLaunch(tag = "setNodeNotes") { nodeManagementActions.setNodeNotes(nodeNum, notes) }
    }

    fun setNodeDisplayName(nodeNum: Int, displayName: String) {
        safeLaunch(tag = "setNodeDisplayName") { nodeManagementActions.setNodeDisplayName(nodeNum, displayName) }
    }

    /** Returns the type-safe navigation route for a direct message to this node. */
    fun getDirectMessageRoute(node: Node, ourNode: Node?): String = node.directMessageContactKey(ourNode).value
}
