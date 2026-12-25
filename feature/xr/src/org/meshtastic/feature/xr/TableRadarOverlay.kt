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
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_table_radar_chip
import org.meshtastic.feature.map.terrain.spatial.RadarRaster
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageEstimate
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageFile
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialRainClouds
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.xr.di.rememberXrAccessors
import org.meshtastic.feature.xr.di.rememberXrDispatchers
import org.meshtastic.feature.xr.table.TableWeatherRules

/** What the app offers the table's radar and coverage overlays. */
interface TableWeatherSource {
    /** Whether the device has a network. */
    val online: StateFlow<Boolean>

    /** Whether the live radar is offered where the device is. */
    val radarOffered: Boolean

    /** The radar over [frame], again every refresh period, for as long as it is collected. */
    fun radar(frame: SpatialFrame): Flow<RadarRaster?>

    /**
     * The number of the radio that the table's nodes mark as connected, whether or not it has a position. Like that
     * mark, it stays after the radio disconnects.
     */
    val connectedRadio: Flow<Int?>

    /** Every saved coverage estimate, hidden ones too, as it is saved, shown, hidden or removed. */
    val coverageFiles: Flow<List<SpatialCoverageFile>>

    /** The estimate [file] holds, or null when it cannot be read. */
    suspend fun coverageEstimate(file: SpatialCoverageFile): SpatialCoverageEstimate?
}

/** Where the app hands the table its [TableWeatherSource]; empty in a build without one. */
@SingleIn(AppScope::class)
@Inject
class TableWeatherFeed {
    val source = MutableStateFlow<TableWeatherSource?>(null)
}

/** The live radar as rain clouds over the table, behind its own chip. */
internal object TableRadarOverlay : TableOverlay {
    @Composable
    override fun parts(): TableOverlayParts {
        val source by rememberXrAccessors().tableWeatherFeed.source.collectAsStateWithLifecycle()
        var on by remember { mutableStateOf(false) }
        return TableOverlayParts(
            chip = {
                if (source?.radarOffered == true) {
                    ToggleChip(stringResource(Res.string.xr_table_radar_chip), on) { on = !on }
                }
            },
            entities = { stage, ground -> RainClouds(source, on, stage, ground) },
        )
    }
}

@Composable
private fun RainClouds(source: TableWeatherSource?, on: Boolean, stage: TableStage?, ground: Ground?) {
    val online by (source?.online ?: MutableStateFlow(false)).collectAsStateWithLifecycle()
    val frame =
        TableWeatherRules.radarFrame(on, source?.radarOffered == true, online, ground?.geometry?.transform?.frame)
    val compute = rememberXrDispatchers().default
    val sheets by
        produceState<List<DrapeSheet>?>(null, source, frame, ground) {
            value = null
            if (source == null || frame == null || ground == null) return@produceState
            source.radar(frame).collect { radar ->
                value = radar?.let { withContext(compute) { cloudSheets(it) } }
            }
        }
    DrapeSheets(stage, ground, sheets)
}

private fun cloudSheets(radar: RadarRaster): List<DrapeSheet> {
    val images = SpatialRainClouds.images(radar)
    val shadow = images.shadow
    val shadowLift = SpatialTerrainGeometry.OVERLAY_LIFT / 2
    return listOf(DrapeSheet(shadow.width, shadow.height, shadow.argb, shadowLift, SpatialRainClouds.SHADOW_OPACITY)) +
        SpatialRainClouds.layers.zip(images.sheets) { layer, image ->
            DrapeSheet(
                image.width,
                image.height,
                image.argb,
                SpatialTerrainGeometry.CLOUD_LIFT + layer.rise,
                layer.opacity,
            )
        }
}
