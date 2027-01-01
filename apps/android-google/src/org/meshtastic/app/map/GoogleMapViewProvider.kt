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
package org.meshtastic.app.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import org.meshtastic.core.ui.util.MapViewProvider

/** Google Maps implementation of [MapViewProvider]. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class GoogleMapViewProvider : MapViewProvider {
    @Composable
    override fun MapView(
        modifier: Modifier,
        navigateToNodeDetails: (Int) -> Unit,
        onOpenMeshHud: (() -> Unit)?,
        onOpenAlert: ((String?) -> Unit)?,
        waypointId: Int?,
        sitePlannerNodeNum: Int?,
    ) {
        val mapViewModel: MapViewModel = assistedMetroViewModel()
        SideEffect(waypointId) { mapViewModel.setWaypointId(waypointId) }
        SideEffect(sitePlannerNodeNum) { mapViewModel.setSitePlannerNodeNum(sitePlannerNodeNum) }
        org.meshtastic.app.map.MapView(
            modifier = modifier,
            mapViewModel = mapViewModel,
            navigateToNodeDetails = navigateToNodeDetails,
            onOpenMeshHud = onOpenMeshHud,
            onOpenAlert = onOpenAlert,
        )
    }
}
