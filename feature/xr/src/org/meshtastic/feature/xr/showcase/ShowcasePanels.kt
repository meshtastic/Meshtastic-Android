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
package org.meshtastic.feature.xr.showcase

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.PanelEntity
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_showcase_brought_to_you_by
import org.meshtastic.core.resources.xr_showcase_rack_description
import org.meshtastic.feature.map.terrain.spatial.NodeActivityGlow
import org.meshtastic.feature.node.showcase.ShowcasePose
import org.meshtastic.feature.node.showcase.ShowcaseRackGrid
import org.meshtastic.feature.node.showcase.ShowcaseRoomGeometry

/**
 * A flat panel [pixels] in size and [widthMeters] wide at [pose] under [parent], drawing [content]. It borrows the
 * caller's composition, so the app's theme reaches it.
 */
@Composable
internal fun ShowcasePanel(
    session: Session,
    parent: Entity?,
    name: String,
    pose: ShowcasePose?,
    size: ShowcasePanelSize,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val composition = rememberCompositionContext()
    val lifecycle = LocalLifecycleOwner.current
    val savedState = LocalSavedStateRegistryOwner.current
    val shown by rememberUpdatedState(content)
    DisposableEffect(session, parent, pose, size) {
        val root = parent ?: return@DisposableEffect onDispose {}
        val at = pose ?: return@DisposableEffect onDispose {}
        val view = ComposeView(context)
        view.setViewTreeLifecycleOwner(lifecycle)
        view.setViewTreeSavedStateRegistryOwner(savedState)
        val panel = PanelEntity.create(session, view, size.pixels, name, at.toPose(), root)
        panel.setScale(size.widthMeters / panel.size.width)
        view.setParentCompositionContext(composition)
        view.setContent { shown() }
        onDispose { if (!panel.isDisposed) panel.dispose() }
    }
}

/** A panel's texture size and how wide it is in the room. */
internal data class ShowcasePanelSize(val pixels: IntSize2d, val widthMeters: Float)

/** [ShowcasePose] as SceneCore's. */
internal fun ShowcasePose.toPose(): Pose = Pose(
    Vector3(position.x, position.y, position.z),
    Quaternion(orientation.x, orientation.y, orientation.z, orientation.w),
)

/**
 * One rack page: [cells] maps each cell on the page to its node's color, already lit or dimmed, and [glow] haloes the
 * nodes just heard. Tapping a cell picks the node in it.
 */
@Composable
internal fun ShowcaseRackFace(
    grid: ShowcaseRackGrid,
    cells: Map<Int, RackCell>,
    page: Int,
    pageCount: Int,
    glow: Map<Int, Float>,
    onPick: (Int) -> Unit,
) {
    val description = stringResource(Res.string.xr_showcase_rack_description, page + 1, pageCount, cells.size)
    BoxWithConstraints(Modifier.fillMaxSize().background(RACK_BACK).semantics { contentDescription = description }) {
        val perMeter = maxWidth / ShowcaseRoomGeometry.RACK_WIDTH
        val side = perMeter * grid.pitch * CELL_SHARE
        cells.forEach { (cell, node) ->
            val center = grid.centerOfCell(cell)
            val x = perMeter * (center.x + ShowcaseRoomGeometry.RACK_WIDTH / 2)
            val y = perMeter * (ShowcaseRoomGeometry.RACK_HEIGHT / 2 - center.y)
            glow[node.num]?.let { boost ->
                val halo = side * NodeActivityGlow.scale(boost) * HALO_SHARE
                Box(
                    Modifier.offset(x - halo / 2, y - halo / 2)
                        .size(halo)
                        .background(node.color.copy(alpha = boost), RoundedCornerShape(halo * CORNER_SHARE)),
                )
            }
            Box(
                Modifier.offset(x - side / 2, y - side / 2)
                    .size(side)
                    .background(node.color, RoundedCornerShape(side * CORNER_SHARE))
                    .clickable { onPick(node.num) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    node.shortName,
                    color = rackLabelColor(node.color),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

private const val HALO_SHARE = 1.05f

/** Black or white, whichever contrasts more with [background] by the WCAG ratio. */
internal fun rackLabelColor(background: Color): Color {
    val light = background.luminance() + WCAG_FLARE
    return if (light * light > (1 + WCAG_FLARE) * WCAG_FLARE) Color.Black else Color.White
}

private const val WCAG_FLARE = 0.05f

/** A lit or dimmed cell for node [num]. */
internal data class RackCell(val num: Int, val shortName: String, val color: Color)

/** "Brought to you by" over the Meshtastic Solutions name, white on charcoal. */
@Composable
internal fun ShowcasePlaque() {
    Column(
        Modifier.fillMaxSize().background(PLAQUE).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(Res.string.xr_showcase_brought_to_you_by),
            color = Color.White.copy(alpha = BYLINE_ALPHA),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            SOLUTIONS_NAME,
            color = Color.White,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private const val CELL_SHARE = 0.8f
private const val CORNER_SHARE = 0.2f
private const val BYLINE_ALPHA = 0.7f
private const val SOLUTIONS_NAME = "Meshtastic Solutions"
private val RACK_BACK = Color(0xFF1A1C1E)
private val PLAQUE = Color(0xFF2B2E3D)
