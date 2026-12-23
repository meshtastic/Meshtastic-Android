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
import org.meshtastic.core.resources.map_ar_views
import org.meshtastic.core.resources.mesh_hud_open
import org.meshtastic.core.resources.xr_terrain_on_desk
import org.meshtastic.core.ui.icon.CenterFocusStrong
import org.meshtastic.core.ui.icon.Elevation
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.ViewInAr

/**
 * The map's one way into AR. With both views available it opens a menu; with one it opens that view directly, and with
 * neither it draws nothing.
 */
@Composable
internal fun MapArButton(onOpenMeshHud: (() -> Unit)?, onOpenTerrainTable: (() -> Unit)?) {
    val meshHudLabel = stringResource(Res.string.mesh_hud_open)
    val tableLabel = stringResource(Res.string.xr_terrain_on_desk)
    when {
        onOpenMeshHud != null && onOpenTerrainTable != null -> {
            var expanded by rememberSaveable { mutableStateOf(false) }
            Box {
                MapButton(
                    icon = MeshtasticIcons.ViewInAr,
                    contentDescription = stringResource(Res.string.map_ar_views),
                    onClick = { expanded = true },
                )
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    DropdownMenuGroup(shapes = MenuDefaults.groupShapes()) {
                        ArMenuItem(MeshtasticIcons.CenterFocusStrong, meshHudLabel) {
                            expanded = false
                            onOpenMeshHud()
                        }
                        ArMenuItem(MeshtasticIcons.Elevation, tableLabel) {
                            expanded = false
                            onOpenTerrainTable()
                        }
                    }
                }
            }
        }

        onOpenMeshHud != null -> MapButton(MeshtasticIcons.ViewInAr, meshHudLabel, onOpenMeshHud)

        onOpenTerrainTable != null -> MapButton(MeshtasticIcons.ViewInAr, tableLabel, onOpenTerrainTable)
    }
}

@Composable
private fun ArMenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        leadingIcon = { Icon(icon, contentDescription = null) },
    )
}
