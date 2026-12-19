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
package org.meshtastic.feature.xr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.util.TimeConstants.MS_PER_SEC
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.traceroute_direct
import org.meshtastic.core.resources.traceroute_hops
import org.meshtastic.core.resources.xr_link_title
import org.meshtastic.core.resources.xr_route_clear
import org.meshtastic.core.resources.xr_route_empty
import org.meshtastic.core.resources.xr_route_hops_each_way
import org.meshtastic.core.resources.xr_route_no_return
import org.meshtastic.core.resources.xr_route_row
import org.meshtastic.core.resources.xr_routes
import org.meshtastic.core.ui.util.formatAgo
import org.meshtastic.feature.map.terrain.spatial.SpatialRouteEntry
import org.meshtastic.feature.map.terrain.spatial.SpatialRouteHops

/**
 * The table's trace route list: picking a row draws that route in place of the one shown, [selectedId] marks the row
 * drawn, and the clear button, offered while [routeShown], takes the route off the table.
 */
@Composable
fun TerrainRoutePicker(
    routes: List<SpatialRouteEntry>,
    selectedId: String?,
    routeShown: Boolean,
    onSelect: (SpatialRouteEntry) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    nowMillis: Long = org.meshtastic.core.common.util.nowMillis,
) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = XrTargetSize), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.xr_routes),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            if (routeShown) {
                // XrTargetSize: Android XR's pointer target, above Material's 48dp.
                TextButton(onClick = onClear, modifier = Modifier.heightIn(min = XrTargetSize)) {
                    Text(stringResource(Res.string.xr_route_clear))
                }
            }
        }
        if (routes.isEmpty()) {
            Text(stringResource(Res.string.xr_route_empty), style = MaterialTheme.typography.bodyMedium)
        } else {
            LazyColumn(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(routes, key = { it.id }) { route ->
                    RouteRow(route, selected = route.id == selectedId, nowMillis, onClick = { onSelect(route) })
                }
            }
        }
    }
}

@Composable
private fun RouteRow(route: SpatialRouteEntry, selected: Boolean, nowMillis: Long, onClick: () -> Unit) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        // XrTargetSize: Android XR's pointer target, above Material's 48dp.
        modifier =
        Modifier.fillMaxWidth()
            .heightIn(min = XrTargetSize)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
            Text(
                stringResource(Res.string.xr_link_title, route.originName, route.targetName),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                routeSummary(route, nowMillis),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A row's second line: the hops, whether the answer had a way back, and how long ago it came. */
@Composable
private fun routeSummary(route: SpatialRouteEntry, nowMillis: Long): String {
    @Composable fun count(hops: Int) = pluralStringResource(Res.plurals.traceroute_hops, hops, hops)
    val hops =
        when (val summary = route.hops) {
            SpatialRouteHops.Direct -> stringResource(Res.string.traceroute_direct)

            is SpatialRouteHops.Each -> count(summary.hops)

            is SpatialRouteHops.OutAndBack ->
                stringResource(Res.string.xr_route_hops_each_way, count(summary.out), count(summary.back))
        }
    val counted = if (route.hopsBack == null) stringResource(Res.string.xr_route_no_return, hops) else hops
    val age = formatAgo((route.shownTimeMillis(nowMillis) / MS_PER_SEC).toInt())
    return stringResource(Res.string.xr_route_row, counted, age)
}
