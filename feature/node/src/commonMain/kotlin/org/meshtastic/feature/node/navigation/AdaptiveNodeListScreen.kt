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

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.flow.Flow
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import org.meshtastic.core.navigation.ContactsRoute
import org.meshtastic.core.navigation.MapRoute
import org.meshtastic.core.navigation.NodesRoute
import org.meshtastic.core.navigation.SettingsRoute
import org.meshtastic.core.ui.component.ScrollToTopEvent
import org.meshtastic.feature.node.list.NodeListScreen
import org.meshtastic.feature.node.list.NodeListViewModel

@Composable
fun AdaptiveNodeListScreen(
    backStack: NavBackStack<NavKey>,
    scrollToTopEvents: Flow<ScrollToTopEvent>,
    onHandleDeepLink: (org.meshtastic.core.common.util.CommonUri, onInvalid: () -> Unit) -> Unit = { _, _ -> },
    onNavigateToConnections: () -> Unit = {},
) {
    val nodeListViewModel: NodeListViewModel = assistedMetroViewModel()

    NodeListScreen(
        viewModel = nodeListViewModel,
        navigateToNodeDetails = { nodeId -> backStack.add(NodesRoute.NodeDetail(nodeId)) },
        navigateToMessages = { key -> backStack.add(ContactsRoute.Messages(key)) },
        scrollToTopEvents = scrollToTopEvents,
        activeNodeId = null,
        onHandleDeepLink = onHandleDeepLink,
        onNavigateToConnections = onNavigateToConnections,
        // A bare radio-config route on this tab's stack resolves to the local session, the same as Connections -> LoRa.
        onEditStatusMessage = { backStack.add(SettingsRoute.UserStatusMessage) },
        navigateToMeshView = { num -> backStack.add(MapRoute.MeshHud(focusNodeNum = num)) },
        onEditName = { backStack.add(SettingsRoute.User) },
        navigateToCompass = { num -> backStack.add(NodesRoute.NodeDetail(num, openCompass = true)) },
    )
}
