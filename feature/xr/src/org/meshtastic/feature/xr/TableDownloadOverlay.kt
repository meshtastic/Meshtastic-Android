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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_table_download_done
import org.meshtastic.core.resources.xr_table_download_failed
import org.meshtastic.core.resources.xr_table_download_offer
import org.meshtastic.core.resources.xr_table_download_progress
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.xr.di.rememberXrAccessors
import org.meshtastic.feature.xr.table.TableDownloadChip
import org.meshtastic.feature.xr.table.TableDownloadPlan
import org.meshtastic.feature.xr.table.TableDownloadProgress
import org.meshtastic.feature.xr.table.TableRegion

/** What the app offers the table for downloading its area into the offline regions. */
interface TableDownloadSource {
    /** Most tiles one download may fetch. */
    val maxTiles: Int

    /** The download running or last ended, or null when none has run. */
    val progress: StateFlow<TableDownloadProgress?>

    /** The downloaded regions that carry a basemap. */
    suspend fun regions(): List<TableRegion>

    /** Starts downloading [bounds] over [zooms]; does nothing while a download runs. */
    fun download(bounds: GeoBounds, zooms: IntRange)
}

/** Where the app hands the table its [TableDownloadSource]; empty in a build with no offline maps. */
@SingleIn(AppScope::class)
@Inject
class TableDownloadFeed {
    val source = MutableStateFlow<TableDownloadSource?>(null)
}

/** Offers to download the table's area when no region holds it, then shows the download's progress. */
internal object TableDownloadOverlay : TableOverlay {
    @Composable
    override fun parts(): TableOverlayParts {
        val source by rememberXrAccessors().tableDownloadFeed.source.collectAsStateWithLifecycle()
        var circle by remember { mutableStateOf<SpatialCircle?>(null) }
        var startedFor by remember { mutableStateOf<GeoBounds?>(null) }
        val progress by produceState<TableDownloadProgress?>(null, source) { source?.progress?.collect { value = it } }
        val done = progress == TableDownloadProgress.Done
        val area = circle?.let { TableDownloadPlan.area(it.bounds) }
        val planned by
            produceState<Pair<GeoBounds, IntRange>?>(null, source, area, done) {
                val from = source
                value = null
                if (from != null && area != null) {
                    value = TableDownloadPlan.offer(area, from.regions(), from.maxTiles)?.let { area to it }
                }
            }
        return TableOverlayParts(
            chip = {
                val from = source
                val plan = planned?.takeIf { it.first == area }
                val start = {
                    if (from != null && plan != null) {
                        startedFor = plan.first
                        from.download(plan.first, plan.second)
                    }
                }
                val startedHere = startedFor != null && startedFor == area
                DownloadChip(TableDownloadPlan.chip(progress, startedHere, plan != null), progress, start)
            },
            entities = { _, ground -> LaunchedEffect(ground) { circle = ground?.circle } },
        )
    }
}

@Composable
private fun DownloadChip(chip: TableDownloadChip, progress: TableDownloadProgress?, onStart: () -> Unit) {
    when (chip) {
        TableDownloadChip.Hidden -> Unit

        TableDownloadChip.Offer -> ToggleChip(stringResource(Res.string.xr_table_download_offer), false, onStart)

        TableDownloadChip.Retry -> ToggleChip(stringResource(Res.string.xr_table_download_failed), false, onStart)

        TableDownloadChip.Done -> ToggleChip(stringResource(Res.string.xr_table_download_done), true) {}

        TableDownloadChip.Running -> {
            val running = progress as? TableDownloadProgress.Running
            val percent = running?.let { it.completed * PERCENT / it.total.coerceAtLeast(1) } ?: 0
            ToggleChip(stringResource(Res.string.xr_table_download_progress, percent), true) {}
        }
    }
}

private const val PERCENT = 100
