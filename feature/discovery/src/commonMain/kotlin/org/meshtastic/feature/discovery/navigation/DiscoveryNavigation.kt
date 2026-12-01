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
package org.meshtastic.feature.discovery.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.meshtastic.core.navigation.DiscoveryRoute
import org.meshtastic.core.ui.qr.ScannedQrCodeDialog
import org.meshtastic.core.ui.viewmodel.UIViewModel
import org.meshtastic.feature.discovery.DiscoveryHistoryDetailViewModel
import org.meshtastic.feature.discovery.DiscoveryHistoryViewModel
import org.meshtastic.feature.discovery.DiscoveryMapViewModel
import org.meshtastic.feature.discovery.DiscoverySummaryViewModel
import org.meshtastic.feature.discovery.DiscoveryViewModel
import org.meshtastic.feature.discovery.ui.DiscoveryHistoryDetailScreen
import org.meshtastic.feature.discovery.ui.DiscoveryHistoryScreen
import org.meshtastic.feature.discovery.ui.DiscoveryMapScreen
import org.meshtastic.feature.discovery.ui.DiscoveryScanScreen
import org.meshtastic.feature.discovery.ui.DiscoverySummaryScreen

/** Registers the discovery feature screen entries into the Navigation 3 entry provider. */
fun EntryProviderScope<NavKey>.discoveryGraph(backStack: NavBackStack<NavKey>) {
    entry<DiscoveryRoute.DiscoveryGraph> { DiscoveryScanScreenEntry(backStack) }
    entry<DiscoveryRoute.DiscoveryScan> { DiscoveryScanScreenEntry(backStack) }
    entry<DiscoveryRoute.DiscoverySummary> { route ->
        val viewModel =
            assistedMetroViewModel<DiscoverySummaryViewModel, DiscoverySummaryViewModel.Factory> {
                create(route.sessionId)
            }
        DiscoverySummaryScreen(
            viewModel = viewModel,
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
            onNavigateToMap = { sessionId -> backStack.add(DiscoveryRoute.DiscoveryMap(sessionId)) },
        )
    }
    entry<DiscoveryRoute.DiscoveryMap> { route ->
        val viewModel =
            assistedMetroViewModel<DiscoveryMapViewModel, DiscoveryMapViewModel.Factory> { create(route.sessionId) }
        DiscoveryMapScreen(viewModel = viewModel, onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() })
    }
    entry<DiscoveryRoute.DiscoveryHistory> {
        val viewModel = metroViewModel<DiscoveryHistoryViewModel>()
        val navigateToDetail: (Long) -> Unit = { sessionId ->
            backStack.add(DiscoveryRoute.DiscoveryHistoryDetail(sessionId))
        }
        DiscoveryHistoryScreen(
            viewModel = viewModel,
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
            onNavigateToDetail = navigateToDetail,
        )
    }
    entry<DiscoveryRoute.DiscoveryHistoryDetail> { route ->
        val viewModel =
            assistedMetroViewModel<DiscoveryHistoryDetailViewModel, DiscoveryHistoryDetailViewModel.Factory> {
                create(route.sessionId)
            }
        DiscoveryHistoryDetailScreen(
            viewModel = viewModel,
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
            onNavigateToMap = { sessionId -> backStack.add(DiscoveryRoute.DiscoveryMap(sessionId)) },
        )
    }
}

@Composable
private fun DiscoveryScanScreenEntry(
    backStack: NavBackStack<NavKey>,
    viewModel: DiscoveryViewModel = metroViewModel(),
    uiViewModel: UIViewModel = metroViewModel(),
) {
    // Join reuses the QR channel-import flow (same ADD/REPLACE + "this retunes your radio" confirmation a scanned
    // channel URL shows). The screen decides add-vs-switch and hands us the ready ChannelSet (add = no lora_config →
    // no reboot; switch = lora_config present → replace + reboot). UIViewModel is ViewModel-store-scoped per nav entry
    // (MeshtasticNavDisplay uses rememberViewModelStoreNavEntryDecorator), so the app-shell SharedDialogs observes a
    // *different* instance — we must render the dialog here, against this entry's instance, or the offer never
    // surfaces.
    val requestChannelSet by uiViewModel.requestChannelSet.collectAsStateWithLifecycle()
    DiscoveryScanScreen(
        viewModel = viewModel,
        onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
        onNavigateToSummary = { sessionId -> backStack.add(DiscoveryRoute.DiscoverySummary(sessionId)) },
        onNavigateToHistory = dropUnlessResumed { backStack.add(DiscoveryRoute.DiscoveryHistory) },
        onJoinOffer = uiViewModel::setRequestChannelSet,
    )
    requestChannelSet?.let { ScannedQrCodeDialog(incoming = it, onDismiss = { uiViewModel.clearRequestChannelUrl() }) }
}
