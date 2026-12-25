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

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_routes
import org.meshtastic.feature.map.terrain.spatial.SpatialRouteEntry
import org.meshtastic.feature.xr.table.PinchStep
import org.meshtastic.feature.xr.table.TablePinch
import org.meshtastic.feature.xr.table.nodeOnRay
import org.meshtastic.feature.xr.table.pinchedZoom

/**
 * What the app hands the table's node card and route picker: the card of a node by id, the [routes] to pick from, which
 * one is drawn, and where a pick or an open goes.
 */
class TableCardSource(
    val cardFor: (Long) -> SpatialNodeCard?,
    val units: MeasurementSystem,
    val routes: List<SpatialRouteEntry>,
    val selectedRouteId: String?,
    val routeShown: Boolean,
    val onPickRoute: (TerrainRoutePick) -> Unit,
    val onOpenNode: (Long) -> Unit,
)

/** Tapping a node on the table opens its card, the routes chip opens the trace route picker, and a pinch zooms. */
internal object TableNodeCardOverlay : TableOverlay {
    @Composable override fun parts(): TableOverlayParts = parts(null)

    @Composable
    override fun parts(input: TableInput?): TableOverlayParts {
        val source = input?.cards
        val selection = input?.selection
        var routesOpen by rememberSaveable { mutableStateOf(false) }
        return TableOverlayParts(
            chip = {
                if (source != null) {
                    ToggleChip(stringResource(Res.string.xr_routes), routesOpen) { routesOpen = !routesOpen }
                    CardPopups(source, input, selection?.nodeId, routesOpen, { selection?.nodeId = null }) {
                        routesOpen = false
                    }
                }
            },
            entities = { stage, ground ->
                if (input != null && stage != null && ground != null) {
                    TapPicks(input, stage, ground, input.selection::pick)
                    PinchZoom(input)
                }
            },
        )
    }
}

@Composable
private fun CardPopups(
    source: TableCardSource,
    input: TableInput?,
    picked: Long?,
    routesOpen: Boolean,
    onCloseCard: () -> Unit,
    onCloseRoutes: () -> Unit,
) {
    val card = picked?.let(source.cardFor)
    if (picked != null && card != null) {
        Popup(alignment = Alignment.BottomCenter, onDismissRequest = onCloseCard) {
            TerrainNodeCard(
                card,
                source.units,
                onCenter = { input?.nodes?.firstOrNull { it.id == picked }?.let(input.zoom::focus) },
                onOpenNode = { source.onOpenNode(picked) },
                onClose = onCloseCard,
                modifier = Modifier.widthIn(max = CARD_WIDTH),
            )
        }
    }
    if (routesOpen) {
        Popup(alignment = Alignment.TopCenter, onDismissRequest = onCloseRoutes) {
            Surface(
                Modifier.widthIn(max = CARD_WIDTH),
                shape = MaterialTheme.shapes.extraLarge,
                tonalElevation = 3.dp,
            ) {
                TerrainRoutePicker(
                    source.routes,
                    source.selectedRouteId,
                    source.routeShown,
                    onSelect = { source.onPickRoute(TerrainRoutePick.Stored(it.id)) },
                    onClear = { source.onPickRoute(TerrainRoutePick.None) },
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

/** A tap picks the node it is aimed at, as apple's nearest pin does; a tap on open ground picks none. */
@Composable
private fun TapPicks(input: TableInput, stage: TableStage, ground: Ground, onPick: (Long?) -> Unit) {
    val pick by rememberUpdatedState(onPick)
    val fontScale by rememberUpdatedState(LocalDensity.current.fontScale)
    LaunchedEffect(input.taps, stage, ground) {
        val radius = ground.geometry.transform.diskRadius
        input.taps.collect { ray ->
            if (stage.isGone) return@collect
            // The nodes as drawn: a tap must not find a label that is not up yet, or miss one that still is.
            val markers = nodeMarkers(ground.geometry, stage.shownNodes, ground.circle)
            val id = nodeOnRay(markers, ray, chipGrowth(stage.wheel, fontScale), radius * TAP_REACH_FRACTION)
            // A tap on the ring around the map is no tap on open ground.
            if (id != null || ray.landsWithin(radius)) pick(id)
        }
    }
}

/** A two-hand pinch zooms the ground, rebuilt once the pinch pauses or ends, as apple's MagnifyGesture does. */
@Composable
private fun PinchZoom(input: TableInput) {
    val zoom by rememberUpdatedState(input.zoom)
    LaunchedEffect(input.pointers) {
        val pinch = TablePinch()
        var start: Double? = null
        var live: Double? = null
        var settle: Job? = null
        coroutineScope {
            input.pointers.collect { pointer ->
                when (val step = pinch.on(pointer)) {
                    is PinchStep.Scale -> {
                        val from = start ?: zoom.zoom.also { start = it }
                        val reached = pinchedZoom(from, step.magnification, zoom.fullRadiusMeters)
                        if (reached != live) {
                            live = reached
                            settle?.cancel()
                            settle = launch {
                                delay(PINCH_SETTLE_MILLIS)
                                zoom.setZoom(reached)
                            }
                        }
                    }

                    PinchStep.End -> {
                        settle?.cancel()
                        live?.let(zoom::setZoom)
                        live = null
                        start = null
                    }

                    PinchStep.None -> Unit
                }
            }
        }
    }
}

internal val CARD_WIDTH = 420.dp

// A tap whose ray passes within this share of the round map's radius of a pin or its label picks the node.
private const val TAP_REACH_FRACTION = 0.04f

private const val PINCH_SETTLE_MILLIS = 500L
