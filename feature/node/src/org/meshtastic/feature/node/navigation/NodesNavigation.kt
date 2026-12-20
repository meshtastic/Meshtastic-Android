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
package org.meshtastic.feature.node.navigation

import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.navigation.ContactsRoute
import org.meshtastic.core.navigation.MapRoute
import org.meshtastic.core.navigation.NodeDetailRoute
import org.meshtastic.core.navigation.NodesRoute
import org.meshtastic.core.navigation.PanelOpener
import org.meshtastic.core.navigation.PanelTarget
import org.meshtastic.core.navigation.Route
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.air_quality
import org.meshtastic.core.resources.device
import org.meshtastic.core.resources.environment
import org.meshtastic.core.resources.host
import org.meshtastic.core.resources.ic_air
import org.meshtastic.core.resources.ic_cell_tower
import org.meshtastic.core.resources.ic_group
import org.meshtastic.core.resources.ic_groups
import org.meshtastic.core.resources.ic_light_mode
import org.meshtastic.core.resources.ic_location_on
import org.meshtastic.core.resources.ic_memory
import org.meshtastic.core.resources.ic_perm_scan_wifi
import org.meshtastic.core.resources.ic_power
import org.meshtastic.core.resources.ic_router
import org.meshtastic.core.resources.ic_terminal
import org.meshtastic.core.resources.neighbor_info
import org.meshtastic.core.resources.pax
import org.meshtastic.core.resources.position_log
import org.meshtastic.core.resources.power
import org.meshtastic.core.resources.remote_shell
import org.meshtastic.core.resources.signal
import org.meshtastic.core.resources.traceroute
import org.meshtastic.core.ui.component.ScrollToTopEvent
import org.meshtastic.core.ui.component.openAction
import org.meshtastic.core.ui.util.rememberMeshHudSupported
import org.meshtastic.feature.node.compass.CompassViewModel
import org.meshtastic.feature.node.detail.NodeDetailScreen
import org.meshtastic.feature.node.detail.NodeDetailViewModel
import org.meshtastic.feature.node.detail.NodeLiveUpdateViewModel
import org.meshtastic.feature.node.metrics.AirQualityMetricsScreen
import org.meshtastic.feature.node.metrics.DeviceMetricsScreen
import org.meshtastic.feature.node.metrics.EnvironmentMetricsScreen
import org.meshtastic.feature.node.metrics.HostMetricsLogScreen
import org.meshtastic.feature.node.metrics.MetricsViewModel
import org.meshtastic.feature.node.metrics.NeighborInfoLogScreen
import org.meshtastic.feature.node.metrics.PaxMetricsScreen
import org.meshtastic.feature.node.metrics.PositionLogScreen
import org.meshtastic.feature.node.metrics.PowerMetricsScreen
import org.meshtastic.feature.node.metrics.SignalMetricsScreen
import org.meshtastic.feature.node.metrics.TracerouteLogScreen
import org.meshtastic.feature.node.metrics.TracerouteMapScreen
import org.meshtastic.feature.node.metrics.terminal.RemoteShellScreen
import org.meshtastic.feature.node.metrics.terminal.RemoteShellViewModel
import kotlin.reflect.KClass

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Suppress("LongMethod")
fun EntryProviderScope<NavKey>.nodesGraph(
    backStack: NavBackStack<NavKey>,
    scrollToTopEvents: Flow<ScrollToTopEvent> = MutableSharedFlow(),
    onHandleDeepLink: (org.meshtastic.core.common.util.CommonUri, onInvalid: () -> Unit) -> Unit = { _, _ -> },
    onNavigateToConnections: () -> Unit = {},
    panelOpener: PanelOpener? = null,
) {
    entry<NodesRoute.Nodes>(metadata = { ListDetailSceneStrategy.listPane() }) {
        AdaptiveNodeListScreen(
            backStack = backStack,
            scrollToTopEvents = scrollToTopEvents,
            onHandleDeepLink = onHandleDeepLink,
            onNavigateToConnections = onNavigateToConnections,
        )
    }

    nodeDetailGraph(backStack, panelOpener)
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Suppress("LongMethod")
fun EntryProviderScope<NavKey>.nodeDetailGraph(backStack: NavBackStack<NavKey>, panelOpener: PanelOpener? = null) {
    entry<NodesRoute.NodeDetail>(metadata = { ListDetailSceneStrategy.detailPane() }) { args ->
        val nodeDetailViewModel: NodeDetailViewModel = assistedMetroViewModel()
        val compassViewModel: CompassViewModel = metroViewModel()
        val destNum = args.destNum ?: 0
        NodeDetailScreen(
            nodeId = destNum,
            viewModel = nodeDetailViewModel,
            compassViewModel = compassViewModel,
            openCompass = args.openCompass,
            liveUpdateViewModel = metroViewModel<NodeLiveUpdateViewModel>(),
            navigateToMessages = { key -> backStack.add(ContactsRoute.Messages(key)) },
            onNavigate = { route -> backStack.navigateFromNodeDetail(route) },
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
            onOpenInPanel = panelOpener.openAction(PanelTarget.Node(destNum)),
        )
    }

    entry<NodeDetailRoute.TracerouteLog>(metadata = { ListDetailSceneStrategy.extraPane() }) { args ->
        val metricsViewModel =
            assistedMetroViewModel<MetricsViewModel, MetricsViewModel.Factory> { create(args.destNum) }
        metricsViewModel.setNodeId(args.destNum)

        TracerouteLogScreen(
            viewModel = metricsViewModel,
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
            onViewOnMap = { requestId, responseLogUuid ->
                backStack.add(
                    NodeDetailRoute.TracerouteMap(
                        destNum = args.destNum,
                        requestId = requestId,
                        logUuid = responseLogUuid,
                    ),
                )
            },
        )
    }

    entry<NodeDetailRoute.TracerouteMap>(metadata = { ListDetailSceneStrategy.extraPane() }) { args ->
        val metricsViewModel =
            assistedMetroViewModel<MetricsViewModel, MetricsViewModel.Factory> { create(args.destNum) }
        metricsViewModel.setNodeId(args.destNum)

        TracerouteMapScreen(
            metricsViewModel = metricsViewModel,
            requestId = args.requestId,
            logUuid = args.logUuid,
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
            onOpenMeshHud =
            if (rememberMeshHudSupported()) {
                {
                    backStack.navigateFromNodeDetail(
                        MapRoute.MeshHud(
                            focusNodeNum = args.destNum,
                            tracerouteDestNum = args.destNum,
                            tracerouteRequestId = args.requestId,
                            tracerouteLogUuid = args.logUuid,
                        ),
                    )
                }
            } else {
                null
            },
        )
    }

    // RemoteShell uses its own ViewModel and is wired up separately from the MetricsViewModel-based screens. No pane
    // metadata: a terminal wants the whole window, so it takes the single-pane fallback instead of the extra pane.
    entry<NodeDetailRoute.RemoteShell> { args ->
        val remoteShellViewModel =
            assistedMetroViewModel<RemoteShellViewModel, RemoteShellViewModel.Factory> { create(args.destNum) }
        RemoteShellScreen(
            viewModel = remoteShellViewModel,
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
        )
    }

    entry<NodeDetailRoute.PositionLog>(metadata = { ListDetailSceneStrategy.extraPane() }) { args ->
        val metricsViewModel =
            assistedMetroViewModel<MetricsViewModel, MetricsViewModel.Factory> { create(args.destNum) }
        metricsViewModel.setNodeId(args.destNum)
        PositionLogScreen(
            viewModel = metricsViewModel,
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
            onOpenMeshHud =
            if (rememberMeshHudSupported()) {
                {
                    backStack.navigateFromNodeDetail(
                        MapRoute.MeshHud(focusNodeNum = args.destNum, trackNodeNum = args.destNum),
                    )
                }
            } else {
                null
            },
        )
    }

    NodeDetailScreen.entries.forEach { routeInfo ->
        when (routeInfo.routeClass) {
            NodeDetailRoute.DeviceMetrics::class ->
                addNodeDetailScreenComposable<NodeDetailRoute.DeviceMetrics>(backStack, routeInfo) { it.destNum }

            // NodeDetailRoute.PositionLog has its own entry above, for its mesh view action.

            NodeDetailRoute.EnvironmentMetrics::class ->
                addNodeDetailScreenComposable<NodeDetailRoute.EnvironmentMetrics>(backStack, routeInfo) { it.destNum }

            NodeDetailRoute.SignalMetrics::class ->
                addNodeDetailScreenComposable<NodeDetailRoute.SignalMetrics>(backStack, routeInfo) { it.destNum }

            NodeDetailRoute.PowerMetrics::class ->
                addNodeDetailScreenComposable<NodeDetailRoute.PowerMetrics>(backStack, routeInfo) { it.destNum }

            NodeDetailRoute.HostMetricsLog::class ->
                addNodeDetailScreenComposable<NodeDetailRoute.HostMetricsLog>(backStack, routeInfo) { it.destNum }

            NodeDetailRoute.PaxMetrics::class ->
                addNodeDetailScreenComposable<NodeDetailRoute.PaxMetrics>(backStack, routeInfo) { it.destNum }

            NodeDetailRoute.AirQualityMetrics::class ->
                addNodeDetailScreenComposable<NodeDetailRoute.AirQualityMetrics>(backStack, routeInfo) { it.destNum }

            NodeDetailRoute.NeighborInfoLog::class ->
                addNodeDetailScreenComposable<NodeDetailRoute.NeighborInfoLog>(backStack, routeInfo) { it.destNum }

            // NodeDetailRoute.RemoteShell is handled by the dedicated entry above.
            else -> Unit
        }
    }
}

fun NavKey.isNodeDetailRoute(): Boolean = NodeDetailScreen.entries.any { this::class == it.routeClass }

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
private inline fun <reified R : Route> EntryProviderScope<NavKey>.addNodeDetailScreenComposable(
    backStack: NavBackStack<NavKey>,
    routeInfo: NodeDetailScreen,
    crossinline getDestNum: (R) -> Int,
) {
    entry<R>(metadata = { ListDetailSceneStrategy.extraPane() }) { args ->
        val destNum = getDestNum(args)
        val metricsViewModel = assistedMetroViewModel<MetricsViewModel, MetricsViewModel.Factory> { create(destNum) }
        metricsViewModel.setNodeId(destNum)

        routeInfo.screenComposable(metricsViewModel, dropUnlessResumed { backStack.removeLastOrNull() })
    }
}

enum class NodeDetailScreen(
    val title: StringResource,
    val routeClass: KClass<out Route>,
    val icon: DrawableResource? = null,
    val screenComposable: @Composable (metricsViewModel: MetricsViewModel, onNavigateUp: () -> Unit) -> Unit,
) {
    DEVICE(
        Res.string.device,
        NodeDetailRoute.DeviceMetrics::class,
        Res.drawable.ic_router,
        { metricsVM, onNavigateUp -> DeviceMetricsScreen(metricsVM, onNavigateUp) },
    ),
    POSITION_LOG(
        Res.string.position_log,
        NodeDetailRoute.PositionLog::class,
        Res.drawable.ic_location_on,
        // Built by its own entry in nodeDetailGraph, which wires the mesh view; never called.
        { _, _ -> },
    ),
    ENVIRONMENT(
        Res.string.environment,
        NodeDetailRoute.EnvironmentMetrics::class,
        Res.drawable.ic_light_mode,
        { metricsVM, onNavigateUp -> EnvironmentMetricsScreen(metricsVM, onNavigateUp) },
    ),
    SIGNAL(
        Res.string.signal,
        NodeDetailRoute.SignalMetrics::class,
        Res.drawable.ic_cell_tower,
        { metricsVM, onNavigateUp -> SignalMetricsScreen(metricsVM, onNavigateUp) },
    ),
    TRACEROUTE(
        Res.string.traceroute,
        NodeDetailRoute.TracerouteLog::class,
        Res.drawable.ic_perm_scan_wifi,
        { metricsVM, onNavigateUp -> TracerouteLogScreen(viewModel = metricsVM, onNavigateUp = onNavigateUp) },
    ),
    NEIGHBOR_INFO(
        Res.string.neighbor_info,
        NodeDetailRoute.NeighborInfoLog::class,
        Res.drawable.ic_groups,
        { metricsVM, onNavigateUp -> NeighborInfoLogScreen(viewModel = metricsVM, onNavigateUp = onNavigateUp) },
    ),
    POWER(
        Res.string.power,
        NodeDetailRoute.PowerMetrics::class,
        Res.drawable.ic_power,
        { metricsVM, onNavigateUp -> PowerMetricsScreen(metricsVM, onNavigateUp) },
    ),
    HOST(
        Res.string.host,
        NodeDetailRoute.HostMetricsLog::class,
        Res.drawable.ic_memory,
        { metricsVM, onNavigateUp -> HostMetricsLogScreen(viewModel = metricsVM, onNavigateUp = onNavigateUp) },
    ),
    PAX(
        Res.string.pax,
        NodeDetailRoute.PaxMetrics::class,
        Res.drawable.ic_group,
        { metricsVM, onNavigateUp -> PaxMetricsScreen(metricsVM, onNavigateUp) },
    ),
    AIR_QUALITY(
        Res.string.air_quality,
        NodeDetailRoute.AirQualityMetrics::class,
        Res.drawable.ic_air,
        { metricsVM, onNavigateUp -> AirQualityMetricsScreen(metricsVM, onNavigateUp) },
    ),
    REMOTE_SHELL(
        Res.string.remote_shell,
        NodeDetailRoute.RemoteShell::class,
        Res.drawable.ic_terminal,
        // Navigation for RemoteShell is handled by a dedicated entry<NodeDetailRoute.RemoteShell>
        // block in nodeDetailGraph() that resolves RemoteShellViewModel instead of MetricsViewModel.
        { _, _ -> },
    ),
}
