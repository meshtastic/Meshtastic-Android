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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_table_coverage_chip
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageEstimate
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageMode
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageOpacity
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageTexture
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialWeatherRadar
import org.meshtastic.feature.xr.di.rememberXrAccessors
import org.meshtastic.feature.xr.di.rememberXrDispatchers
import org.meshtastic.feature.xr.table.TableWeatherRules

/** The connected radio's newest saved coverage estimate draped on the table, behind its own chip. */
internal object TableCoverageOverlay : TableOverlay {
    @Composable override fun parts(): TableOverlayParts = parts(null)

    @Composable
    override fun parts(input: TableInput?): TableOverlayParts {
        val source by rememberXrAccessors().tableWeatherFeed.source.collectAsStateWithLifecycle()
        var on by remember { mutableStateOf(false) }
        val node = input?.let { TableWeatherRules.coverageNode(it.nodes) }
        return TableOverlayParts(
            chip = {
                if (source != null && node != null) {
                    ToggleChip(stringResource(Res.string.xr_table_coverage_chip), on) { on = !on }
                }
            },
            entities = { stage, ground ->
                val compute = rememberXrDispatchers().default
                val sheets by
                    produceState<List<DrapeSheet>?>(null, source, on, node, ground) {
                        value = null
                        val from = source
                        val land = ground
                        if (!on || from == null || node == null || land == null) return@produceState
                        from.coverage(node).collect { estimate ->
                            value = estimate?.let { withContext(compute) { drape(it, node, land) } }
                        }
                    }
                DrapeSheets(stage, ground, sheets)
            },
        )
    }
}

private fun drape(estimate: SpatialCoverageEstimate, node: Int, ground: Ground): List<DrapeSheet>? {
    val frame = ground.geometry.transform.frame
    val (width, height) = SpatialWeatherRadar.drapeSize(frame)
    val image =
        SpatialCoverageTexture.drape(listOf(estimate), SpatialCoverageMode.SELECTED, node, frame, width, height)?.image
            ?: return null
    return listOf(
        DrapeSheet(
            image.width,
            image.height,
            image.argb,
            SpatialTerrainGeometry.OVERLAY_LIFT,
            SpatialCoverageOpacity.DEFAULT.alpha,
        ),
    )
}
