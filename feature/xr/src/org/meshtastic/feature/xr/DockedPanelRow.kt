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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.xr.compose.spatial.Subspace
import androidx.xr.compose.subspace.SpatialCurvedRow
import androidx.xr.compose.subspace.SpatialPanel
import androidx.xr.compose.subspace.layout.SubspaceModifier
import androidx.xr.compose.subspace.layout.height
import androidx.xr.compose.subspace.layout.movable
import androidx.xr.compose.subspace.layout.offset
import androidx.xr.compose.subspace.layout.resizable
import androidx.xr.compose.subspace.layout.width
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.navigation.DockedPanel
import org.meshtastic.core.navigation.DockedPanels
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_panel_back
import org.meshtastic.core.resources.xr_panel_close

/**
 * The docked panels in a curved row to the right of the main panel, at its height, so the main panel's orbiter below it
 * stays clear, the first panel just past the main panel's edge as secondary content. Each is movable and resizable,
 * with back and close above [content], which draws the panel's back stack.
 */
@Composable
internal fun DockedPanelRow(panels: DockedPanels, content: @Composable (DockedPanel) -> Unit) {
    val open = panels.panels
    if (open.isEmpty()) return
    // The main panel is the activity's window, so the window's width is the panel's.
    val mainWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    Subspace(modifier = SubspaceModifier.offset(x = mainWidth / 2 + ROW_GAP + PANEL_WIDTH / 2, y = 0.dp, z = 0.dp)) {
        SpatialCurvedRow(curveRadius = CURVE_RADIUS) {
            open.forEach { panel ->
                key(panel.target) {
                    SpatialPanel(
                        modifier = SubspaceModifier.width(PANEL_WIDTH).height(PANEL_HEIGHT).movable().resizable(),
                    ) {
                        DockedPanelFrame(onBack = { panels.back(panel) }, onClose = { panels.close(panel.target) }) {
                            content(panel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DockedPanelFrame(onBack: () -> Unit, onClose: () -> Unit, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = XrTargetSize).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack, modifier = TargetSize) {
                    Text(stringResource(Res.string.xr_panel_back))
                }
                TextButton(onClick = onClose, modifier = TargetSize) {
                    Text(stringResource(Res.string.xr_panel_close))
                }
            }
            content()
        }
    }
}

private val TargetSize = Modifier.sizeIn(minWidth = XrTargetSize, minHeight = XrTargetSize)

/** The curve radius Android XR recommends for a row of panels. */
private val CURVE_RADIUS = 825.dp
private val PANEL_WIDTH = 640.dp
private val PANEL_HEIGHT = 720.dp
private val ROW_GAP = 24.dp
