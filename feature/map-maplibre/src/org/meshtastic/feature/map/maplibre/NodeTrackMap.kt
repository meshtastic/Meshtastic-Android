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
package org.meshtastic.feature.map.maplibre

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.maplibre.compose.expression.dsl.asNumber
import org.maplibre.compose.expression.dsl.const
import org.maplibre.compose.expression.dsl.feature
import org.maplibre.compose.expression.dsl.interpolate
import org.maplibre.compose.expression.dsl.linear
import org.maplibre.compose.expression.value.LineCap
import org.maplibre.compose.expression.value.LineJoin
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layer.CircleLayer
import org.maplibre.compose.layer.LineLayer
import org.maplibre.compose.source.GeoJsonOptions
import org.maplibre.spatialk.geojson.Feature
import org.maplibre.spatialk.geojson.FeatureCollection
import org.maplibre.spatialk.geojson.LineString
import org.maplibre.spatialk.geojson.Point
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.model.Node
import org.meshtastic.feature.map.LastHeardFilter
import org.meshtastic.feature.map.SharedMapViewModel
import org.meshtastic.feature.map.component.NodeTrackFilterMenu
import org.meshtastic.feature.map.includes
import org.meshtastic.feature.map.maplibre.component.TrackPointCard
import org.meshtastic.feature.map.maplibre.component.customRasterBasemaps
import org.meshtastic.feature.map.maplibre.component.rememberBasemapSelection
import org.meshtastic.feature.map.maplibre.geojson.NodeFeatureKeys
import org.meshtastic.feature.map.maplibre.geojson.featureValue
import org.meshtastic.feature.map.maplibre.geojson.rememberFeatureSource
import org.meshtastic.feature.map.maplibre.geojson.toNodeChip
import org.meshtastic.feature.map.maplibre.layers.NodeChipLayer
import org.meshtastic.feature.map.maplibre.style.Basemap
import org.meshtastic.feature.map.maplibre.style.MapColors
import org.meshtastic.feature.map.trackFadeAlpha
import org.meshtastic.feature.map.trackRecency
import org.meshtastic.sdk.PositionUtils
import org.maplibre.spatialk.geojson.Position as GeoPosition
import org.meshtastic.proto.Position as ProtoPosition

private const val TRACK_POINT_KEY = "positionTime"

/** A point's opacity along the track's time fade, from the shared [trackFadeAlpha]. */
private const val TRACK_ALPHA_KEY = "alpha"

/** A timestamped point on a node's position track. */
private typealias TrackPoint = Pair<GeoPosition, Int>

/**
 * Historic position track for one node, with tap-to-select synchronised to the caller's list.
 *
 * Carries its own controls. The Google flavor reaches this screen through the main map's own composable, so the track
 * map inherits the full toolbar — including the age filter, which is a separate preference from the main map's. Here
 * the track map is its own composable, so the toolbar has to be asked for explicitly.
 *
 * @param customBasemaps The host's own tile sources, for the basemap menu. Supplied by the host because reaching them
 *   means reaching the FOSS flavor's tile-provider repository, which the desktop host has no equivalent of.
 */
@Composable
@Suppress("LongMethod")
fun MapLibreNodeTrackMap(
    destNum: Int,
    positions: List<ProtoPosition>,
    modifier: Modifier = Modifier,
    selectedPositionTime: Int? = null,
    onPositionSelect: ((Int) -> Unit)? = null,
    showAttribution: Boolean = true,
    customBasemaps: @Composable () -> List<Basemap.Raster> = { customRasterBasemaps() },
    viewModel: SharedMapViewModel = metroViewModel(),
) {
    // Oldest first, as the Google flavor sorts its own track. Everything downstream reads order as age: the gradient
    // runs from the start of the line, the fade runs from index 0, and the chip goes on the last point. The view model
    // hands these over newest-first for its list, so an unsorted track drew the whole thing backwards.
    val allPoints = remember(positions) { positions.mapNotNull { it.toTrackPoint() }.sortedBy { it.second } }

    // The basemap is a shared preference, so a track opens on whatever the main map is set to. The OSMdroid track map
    // resolved the same preference; hardcoding the default meant picking Dark on the main map and getting Liberty here.
    // Null for the one frame before the preference has loaded from disk; see rememberBasemapSelection.
    val basemaps = rememberBasemapSelection(customBasemaps()) ?: return

    val filterState by viewModel.mapFilterStateFlow.collectAsStateWithLifecycle()
    val nodes by viewModel.nodes.collectAsStateWithLifecycle()
    val displayUnits by viewModel.displayUnits.collectAsStateWithLifecycle()

    val node = remember(nodes, destNum) { nodes.firstOrNull { it.num == destNum } }
    val trackFilter = filterState.lastHeardTrackFilter
    val points = remember(allPoints, trackFilter) { allPoints.olderThanCutoffRemoved(trackFilter) }

    if (allPoints.isEmpty()) return

    // The colour the rest of the app draws this node in. The track used to be a flat blue, which said nothing about
    // whose track it was — the Google flavor fades the node's own colour along it, and so does this now.
    val trackColor = node?.let { Color(it.colors.second) } ?: MapColors.Slate

    val mapState =
        rememberSecondaryMapState(basemaps) {
            // A LineString needs two coordinates; a filter tight enough to leave one point would otherwise throw.
            if (points.size > 1) TrackLineLayer(points = points, trackColor = trackColor)
            if (points.isNotEmpty()) {
                TrackPointLayer(points = points, trackColor = trackColor, onPositionSelect = onPositionSelect)
                selectedPositionTime?.let { selected ->
                    SelectedTrackPointLayer(points = points, selectedTime = selected)
                }
                // The newest position gets the node's chip, as it does on the Google map: the head of the track is
                // where the node is now, and that is the one point worth naming.
                if (node != null) NewestPositionChip(node = node, newest = points.last())
            }
        }

    // Frame the whole track, not just its midpoint: a fixed zoom on the centre cropped long tracks at both ends. Keyed
    // on the *unfiltered* track, so tightening the age filter does not yank the camera around under the user.
    FitBoundsOnceVisible(mapState = mapState, key = allPoints) { positionsBoundingBox(allPoints.map { it.first }) }

    // The map and its toolbar stay up even when the filter empties the track — otherwise the control that emptied it
    // disappears along with the points, leaving no way back.
    Box(modifier = modifier) {
        SecondaryMapSurface(mapState = mapState, basemaps = basemaps, showAttribution = showAttribution)
        SecondaryMapChrome(
            mapState = mapState,
            basemaps = basemaps,
            filterMenu = { expanded, onDismissRequest ->
                NodeTrackFilterMenu(
                    expanded = expanded,
                    onDismissRequest = onDismissRequest,
                    selected = filterState.lastHeardTrackFilter,
                    onSelect = viewModel::setLastHeardTrackFilter,
                )
            },
        )

        // What the Google flavor puts in a marker info window. MapLibre draws markers as layer features, which have no
        // info window, so the detail for the selected point goes at the foot of the map instead.
        TrackPointCard(
            // Guarded on the selection rather than compared straight through: a position whose `time` is absent is
            // also null, so an unselected map matched it and the card appeared for a point nobody tapped.
            //
            // Resolved against the filtered track, not the whole list: tightening the age filter takes the selected
            // point off the map, and the card describing it was outliving the dot it belonged to.
            position =
            selectedPositionTime
                ?.takeIf { selected -> points.any { it.second == selected } }
                ?.let { selected -> positions.firstOrNull { it.time == selected } },
            displayUnits = displayUnits,
            // Clear of the wordmark and attribution button along the bottom edge, which every map shows.
            // See meshMapOrnaments.
            modifier =
            Modifier.align(Alignment.BottomStart)
                .padding(start = CARD_INSET.dp, end = CARD_INSET.dp, bottom = ORNAMENT_CLEARANCE.dp),
        )
    }
}

private fun ProtoPosition.toTrackPoint(): TrackPoint? {
    // Both axes required — one absent ordinate substituted as 0 dragged the track to the equator or the prime
    // meridian and drew a leg there that the node never travelled.
    val latitudeI = latitude_i
    val longitudeI = longitude_i
    if (latitudeI == null || longitudeI == null) return null
    val latitude = latitudeI * DEG_SCALE
    val longitude = longitudeI * DEG_SCALE
    return if (latitude == 0.0 && longitude == 0.0) {
        null
    } else {
        // A missing time arrives as 0 and is kept deliberately: RTC-less nodes report positions with no usable
        // time, and dropping those points would erase real tracks. Zero sorts them oldest; the card's guard keeps
        // an unselected map from matching them.
        GeoPosition(longitude = longitude, latitude = latitude) to time
    }
}

/** Drops points recorded longer ago than [filter] allows. */
private fun List<TrackPoint>.olderThanCutoffRemoved(filter: LastHeardFilter): List<TrackPoint> = filter { (_, time) ->
    filter.includes(time, nowSeconds)
}

private fun List<TrackPoint>.recency(): List<Float> = trackRecency(map { it.second.toLong() })

private fun pointFeatures(points: List<TrackPoint>): FeatureCollection<Point, JsonObject?> {
    val recency = points.recency()
    return FeatureCollection(
        points.mapIndexed { index, (position, time) ->
            Feature<Point, JsonObject?>(
                geometry = Point(position),
                properties =
                buildJsonObject {
                    put(TRACK_POINT_KEY, time)
                    put(TRACK_ALPHA_KEY, trackFadeAlpha(recency[index]))
                },
            )
        },
    )
}

/**
 * The line's fade as `line-progress` stops. Line progress runs by distance, so each vertex sits at its share of the
 * track's length and carries its fix's alpha. The inputs must strictly ascend, so a vertex that adds no length replaces
 * the stop before it, the newer fix winning.
 */
internal fun trackLineStops(points: List<GeoPosition>, recency: List<Float>): List<Pair<Double, Float>> {
    val along = DoubleArray(points.size)
    for (i in 1 until points.size) {
        val (a, b) = points[i - 1] to points[i]
        along[i] = along[i - 1] + PositionUtils.distance(a.latitude, a.longitude, b.latitude, b.longitude)
    }
    val total = along.lastOrNull() ?: 0.0
    val stops = mutableListOf<Pair<Double, Float>>()
    points.indices.forEach { i ->
        val progress = if (total > 0) along[i] / total else 0.0
        val stop = progress to trackFadeAlpha(recency[i])
        if (stops.isNotEmpty() && progress <= stops.last().first) stops[stops.lastIndex] = stop else stops += stop
    }
    return stops
}

/**
 * The track itself, fading from faint at the oldest end to solid at the newest.
 *
 * `line-gradient` needs the source to compute line-distance metrics, which is what `lineMetrics` turns on; without it
 * the gradient is silently ignored and the line draws in its base colour.
 */
@Suppress("SpreadOperator") // interpolate() only takes its stops as varargs
@Composable
private fun TrackLineLayer(points: List<TrackPoint>, trackColor: Color) {
    val source =
        rememberFeatureSource(points, options = GeoJsonOptions { lineMetrics = true }) {
            FeatureCollection(
                listOf(
                    Feature<LineString, JsonObject?>(geometry = LineString(points.map { it.first }), properties = null),
                ),
            )
        }
    val stops = remember(points) { trackLineStops(points.map { it.first }, points.recency()) }
    LineLayer(id = "track-line", source = source) {
        cap = const(LineCap.Round)
        join = const(LineJoin.Round)
        width = const(3.dp)
        gradient =
            interpolate(
                linear(),
                feature.lineProgress(),
                *stops.map { (progress, alpha) -> progress to const(trackColor.copy(alpha = alpha)) }.toTypedArray(),
            )
    }
}

/** Every recorded position, oldest faintest. Tapping one reports it so the caller's list can follow along. */
@Composable
private fun TrackPointLayer(points: List<TrackPoint>, trackColor: Color, onPositionSelect: ((Int) -> Unit)?) {
    val source = rememberFeatureSource(points) { pointFeatures(points) }
    CircleLayer(id = "track-points", source = source) {
        color = const(trackColor)
        radius = const(5.dp)
        strokeColor = const(Color.White)
        strokeWidth = const(2.dp)
        opacity = feature[TRACK_ALPHA_KEY].asNumber()
        interactions {
            // Where points overlap the newest one wins, rather than whichever the query happened to return first —
            // the same reason the node chips resolve a stacked tap by rank instead of by query order.
            onClick { event ->
                event.hits
                    .mapNotNull { it.feature.properties?.get(TRACK_POINT_KEY)?.jsonPrimitive?.int }
                    .maxOrNull()
                    ?.let { time ->
                        onPositionSelect?.invoke(time)
                        ClickResult.Consume
                    } ?: ClickResult.Pass
            }
        }
    }
}

@Composable
private fun SelectedTrackPointLayer(points: List<TrackPoint>, selectedTime: Int) {
    val source =
        rememberFeatureSource(points, selectedTime) { pointFeatures(points.filter { it.second == selectedTime }) }
    CircleLayer(id = "track-selected", source = source) {
        color = const(MapColors.Highlight)
        radius = const(8.dp)
        strokeColor = const(Color.White)
        strokeWidth = const(2.dp)
    }
}

/** The node's own chip, at the head of the track. */
@Composable
private fun NewestPositionChip(node: Node, newest: TrackPoint) {
    val source =
        rememberFeatureSource(node, newest) {
            FeatureCollection(
                listOf(
                    Feature<Point, JsonObject?>(
                        geometry = Point(newest.first),
                        properties =
                        buildJsonObject {
                            put(NodeFeatureKeys.NODE_NUM, node.num)
                            put(NodeFeatureKeys.CHIP, node.toNodeChip().featureValue())
                        },
                    ),
                ),
            )
        }
    NodeChipLayer(id = "track-head", source = source, nodes = listOf(node))
}
