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
package org.meshtastic.feature.map.component

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.map_line_of_sight
import org.meshtastic.core.resources.map_planning_tools
import org.meshtastic.core.resources.site_planner
import org.meshtastic.core.ui.icon.CellTower
import org.meshtastic.core.ui.icon.Elevation
import org.meshtastic.core.ui.icon.MeshtasticIcons

/**
 * The map's one way into its planning tools, as [MapArButton] is for AR. With both tools available it opens a menu;
 * with one it opens that tool directly, and with neither it draws nothing.
 */
@Composable
internal fun MapPlanningButton(onSitePlannerClick: (() -> Unit)?, onLinkProfileClick: (() -> Unit)?) {
    val plannerLabel = stringResource(Res.string.site_planner)
    val linkLabel = stringResource(Res.string.map_line_of_sight)
    when {
        onSitePlannerClick != null && onLinkProfileClick != null -> {
            var expanded by rememberSaveable { mutableStateOf(false) }
            Box {
                MapButton(
                    icon = MeshtasticIcons.CellTower,
                    contentDescription = stringResource(Res.string.map_planning_tools),
                    onClick = { expanded = true },
                )
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    DropdownMenuGroup(shapes = MenuDefaults.groupShapes()) {
                        PlanningMenuItem(MeshtasticIcons.CellTower, plannerLabel) {
                            expanded = false
                            onSitePlannerClick()
                        }
                        PlanningMenuItem(MeshtasticIcons.Elevation, linkLabel) {
                            expanded = false
                            onLinkProfileClick()
                        }
                    }
                }
            }
        }

        onSitePlannerClick != null -> MapButton(MeshtasticIcons.CellTower, plannerLabel, onSitePlannerClick)

        onLinkProfileClick != null -> MapButton(MeshtasticIcons.Elevation, linkLabel, onLinkProfileClick)
    }
}

@Composable
private fun PlanningMenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        leadingIcon = { Icon(icon, contentDescription = null) },
    )
}
