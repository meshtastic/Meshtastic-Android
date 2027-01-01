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

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.map
import org.meshtastic.core.ui.component.MainAppBar
import org.meshtastic.core.ui.util.LocalMapViewProvider
import org.meshtastic.feature.map.alerts.AlertsMapButton
import org.meshtastic.feature.map.alerts.PublicAlertsViewModel

@Composable
fun MapScreen(
    onClickNodeChip: (Int) -> Unit,
    navigateToNodeDetails: (Int) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SharedMapViewModel = metroViewModel(),
    waypointId: Int? = null,
    sitePlannerNodeNum: Int? = null,
    /** Null leaves the mesh view out of the map's AR button, for platforms with no camera. */
    onOpenMeshHud: (() -> Unit)? = null,
    /** Null leaves the alerts button out. Gets null for the alerts list, or an alert's key for its detail. */
    onOpenAlert: ((String?) -> Unit)? = null,
    alertsViewModel: PublicAlertsViewModel = metroViewModel(),
) {
    val ourNodeInfo by viewModel.ourNodeInfo.collectAsStateWithLifecycle()
    val isConnected by viewModel.isConnected.collectAsStateWithLifecycle()
    val alerts by alertsViewModel.alerts.collectAsStateWithLifecycle()
    val hasAlertSenders by alertsViewModel.hasSenders.collectAsStateWithLifecycle()

    @Suppress("ViewModelForwarding")
    Scaffold(
        modifier = modifier,
        topBar = {
            MainAppBar(
                title = stringResource(Res.string.map),
                ourNode = ourNodeInfo,
                showNodeChip = ourNodeInfo != null && isConnected,
                canNavigateUp = false,
                onNavigateUp = {},
                actions = {
                    if (onOpenAlert != null && hasAlertSenders) {
                        AlertsMapButton(count = alerts.size, onClick = { onOpenAlert(null) })
                    }
                },
                onClickChip = { onClickNodeChip(it.num) },
            )
        },
    ) { paddingValues ->
        LocalMapViewProvider.current?.MapView(
            modifier = Modifier.fillMaxSize().padding(paddingValues),
            navigateToNodeDetails = navigateToNodeDetails,
            waypointId = waypointId,
            sitePlannerNodeNum = sitePlannerNodeNum,
            onOpenMeshHud = onOpenMeshHud,
            onOpenAlert = onOpenAlert,
        )
    }
}
