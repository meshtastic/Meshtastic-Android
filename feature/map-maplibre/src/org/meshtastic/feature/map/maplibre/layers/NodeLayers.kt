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
package org.meshtastic.feature.map.maplibre.layers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.compose.expression.dsl.and
import org.maplibre.compose.expression.dsl.asNumber
import org.maplibre.compose.expression.dsl.const
import org.maplibre.compose.expression.dsl.convertToColor
import org.maplibre.compose.expression.dsl.convertToString
import org.maplibre.compose.expression.dsl.feature
import org.maplibre.compose.expression.dsl.not
import org.maplibre.compose.expression.dsl.step
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layer.CircleLayer
import org.maplibre.compose.layer.FillLayer
import org.maplibre.compose.layer.SymbolLayer
import org.maplibre.compose.map.LocalMapState
import org.maplibre.compose.source.GeoJsonOptions
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Position
import org.meshtastic.core.model.Node
import org.meshtastic.feature.map.maplibre.geojson.ClusterMember
import org.meshtastic.feature.map.maplibre.geojson.NodeFeatureKeys
import org.meshtastic.feature.map.maplibre.geojson.precisionCirclesToFeatureCollection
import org.meshtastic.feature.map.maplibre.geojson.rememberFeatureSource
import org.meshtastic.feature.map.maplibre.geojson.stackMembers
import org.meshtastic.feature.map.maplibre.geojson.stacksToFeatureCollection
import org.meshtastic.feature.map.maplibre.geojson.toClusterMembers
import org.meshtastic.feature.map.maplibre.nodesByIsolation
import org.meshtastic.feature.map.maplibre.nodesInView
import org.meshtastic.feature.map.maplibre.style.MapColors
import org.meshtastic.feature.map.stackBadgeLabel
import org.meshtastic.feature.map.stackCoincident

// GeoJsonSource.NO_EXPANSION_ZOOM says the same thing, but its companion is private. A query that cannot answer
// returns a sentinel: 0 on Android and desktop, -1 on iOS.
private const val NO_EXPANSION_ZOOM = 0.0
private const val CLUSTER_LEAF_LIMIT = 100
private const val CLUSTER_LEAF_OFFSET = 0
private const val CLUSTER_RADIUS = 50

/**
 * Cluster all the way in, rather than stopping at some mid zoom.
 *
 * The Google flavor's algorithm has no zoom ceiling, so a pile of nodes on one spot stays a cluster however far you
 * zoom, and stays tappable. Stopping at 14 left every zoom above it — where a dense site actually gets looked at — with
 * chips silently stacked on each other and no way to reach the ones underneath. 20 is the deepest any basemap here goes
 * ([Basemaps]).
 */
private const val CLUSTER_MAX_ZOOM = 20

/**
 * Matches the Google flavor's `MIN_CLUSTER_SIZE`: fewer than this many together are drawn as themselves rather than
 * collapsed into a bubble. Two nearby nodes turning into a cluster hides more than it explains.
 */
private const val CLUSTER_MIN_POINTS = 10

/**
 * The mesh node layers: ground-truth precision circles underneath, then clusters, then individual node chips.
 *
 * Clustering is MapLibre's own — `point_count` is computed inside the source — which is why the OSMdroid clustering
 * code has no counterpart here.
 *
 * @param onClusterZoom invoked with the cluster centre and the zoom that breaks it apart; the caller owns the camera.
 *   MapLibre reports a sentinel when a cluster cannot compute an expansion zoom, so the caller must clamp against the
 *   current zoom rather than trusting the value.
 * @param visibleBounds what the camera can see, padded. Chips are only drawn for nodes inside it — see [NodeChipLayer].
 */
@Composable
@Suppress("LongMethod")
fun NodeLayers(
    nodes: List<Node>,
    myNodeNum: Int?,
    showPrecisionCircles: Boolean,
    onNodeClick: (Int) -> Unit,
    onClusterZoom: (Position, Double) -> Unit,
    onClusterMembers: (List<ClusterMember>) -> Unit,
    visibleBounds: BoundingBox? = null,
    zoom: Int = 0,
) {
    // Nodes at one spot draw as one marker, so the source, the chips and the circles all see a stack's top node.
    val stacks = remember(nodes, myNodeNum) { stackCoincident(nodes, myNodeNum) }
    val tops = remember(stacks) { stacks.map { it.top } }

    if (showPrecisionCircles) {
        // One circle per stack, drawn whether or not the stack sits inside a cluster bubble, as the Apple map does: the
        // circle says where the nodes could be, which a count bubble does not. Only reduced-precision positions have
        // one, and a stack already merges every node truncated to the same point, so circles overlap only their
        // neighbors. Narrowed to the viewport because each circle is a 64-vertex polygon.
        val visibleTops = remember(tops, visibleBounds) { nodesInView(tops, visibleBounds) }
        NodePrecisionLayer(id = "node-precision", nodes = visibleTops)
    }

    // Every node the source draws on its own needs an image, or it falls through to a bare dot. Which nodes those are
    // is decided inside the source and can only be predicted from outside, so this does not gamble on a filter — a
    // node predicted wrongly would then have nothing to draw at all. It orders instead: loneliest first, so the nodes
    // that are certainly drawn come first, the ones near the cluster threshold (where the prediction is least sure)
    // come next, and the budget only runs out on nodes buried mid-cluster that are never drawn.
    //
    // Ranked over the whole mesh rather than over the visible subset, then narrowed. Two reasons: isolation is a
    // spatial property, so a node at the edge of the viewport with neighbours just outside it is not in fact alone;
    // and this keeps the O(n) grid pass keyed on the zoom rather than on the viewport, which changes every frame of
    // a pan. Narrowing afterwards is an order-preserving filter.
    val rankedNodes = remember(tops, zoom) { nodesByIsolation(tops, zoom, CLUSTER_RADIUS) }
    val chipNodes = remember(rankedNodes, visibleBounds) { nodesInView(rankedNodes, visibleBounds) }

    // getClusterExpansionZoom became a suspend function in maplibre-compose 0.15.0 (feature queries
    // no longer block the caller), and onClick is not a suspending callback.
    val clusterScope = rememberCoroutineScope()

    // 0.16.0 moved the cluster queries off the source and onto its style handle. Read the state here, in
    // composition, and resolve the handle at click time — see the comment at the query itself.
    val mapState = checkNotNull(LocalMapState.current)

    val nodeSource =
        rememberFeatureSource(
            stacks,
            myNodeNum,
            options =
            GeoJsonOptions {
                cluster = true
                clusterRadius = CLUSTER_RADIUS
                clusterMaxZoom = CLUSTER_MAX_ZOOM
                clusterMinPoints = CLUSTER_MIN_POINTS
            },
        ) {
            stacksToFeatureCollection(stacks, myNodeNum)
        }

    CircleLayer(id = "node-clusters", source = nodeSource) {
        filter = feature.has("point_count")
        color = const(MapColors.Slate)
        opacity = const(CLUSTER_OPACITY)
        strokeColor = const(Color.White)
        strokeWidth = const(2.dp)
        radius =
            step(
                input = feature["point_count"].asNumber(),
                fallback = const(16.dp),
                CLUSTER_STEP_SMALL to const(20.dp),
                CLUSTER_STEP_MEDIUM to const(26.dp),
                CLUSTER_STEP_LARGE to const(32.dp),
            )
        interactions {
            onClick { event ->
                event.hits
                    .map { it.feature }
                    .firstOrNull { nodeSource.isCluster(it) }
                    ?.let { clusterFeature ->
                        val centre = (clusterFeature.geometry as? Point)?.coordinates
                        if (centre != null) {
                            clusterScope.launch {
                                // A handle belongs to the style generation it was read from, so it is resolved per
                                // click rather than remembered: switching basemap replaces the style and any handle
                                // held across that switch is stale. Null while no style is loaded.
                                val handle = mapState.style.sources[nodeSource] ?: return@launch
                                // A cluster that can still be broken apart is worth zooming into. One that cannot is
                                // nodes sitting on the same spot, so zooming would do nothing — list them instead.
                                // Null is a query that lost a race with a style change; the handle is stale, so stop.
                                val expansionZoom = handle.getClusterExpansionZoom(clusterFeature) ?: return@launch
                                if (clusterCannotSplit(expansionZoom)) {
                                    val leaves =
                                        handle.getClusterLeaves(clusterFeature, CLUSTER_LEAF_LIMIT, CLUSTER_LEAF_OFFSET)
                                            ?: return@launch
                                    onClusterMembers(leaves.toClusterMembers())
                                } else {
                                    onClusterZoom(centre, expansionZoom)
                                }
                            }
                        }
                        ClickResult.Consume
                    } ?: ClickResult.Pass
            }
        }
    }

    SymbolLayer(id = "node-cluster-count", source = nodeSource) {
        filter = feature.has("point_count")
        // Counts under 1000 abbreviate to numbers, so a `string` assertion would blank them.
        textField = feature["point_count_abbreviated"].convertToString()
        textColor = const(Color.White)
        textFont = const(listOf("Noto Sans Regular"))
    }

    // Under the chips, so a pulse reads as a halo around the node rather than covering it.
    NodePulseLayer(nodes = tops, source = nodeSource)

    // Under the chips, and normally invisible behind them: a chip is 64x28dp and covers this entirely. It exists for
    // the node whose chip image did not fit under NodeChipLayer's ceiling — without it such a node resolves to a
    // transparent sprite and is both unseeable and untappable, which is worse than the plain dot chips replaced.
    CircleLayer(id = "node-dot", source = nodeSource) {
        filter = !feature.has("point_count")
        color = feature[NodeFeatureKeys.BACKGROUND].convertToColor(const(Color.Gray))
        radius = const(NODE_DOT_RADIUS.dp)
        strokeColor = const(Color.White)
        strokeWidth = const(2.dp)
        interactions {
            onClick { event ->
                val tapped = event.hits.first().feature.properties
                val stack = tapped?.stackMembers().orEmpty()
                if (stack.size > 1) {
                    onClusterMembers(stack)
                    ClickResult.Consume
                } else {
                    tapped?.get(NodeFeatureKeys.NODE_NUM)?.let { nodeNum ->
                        onNodeClick(nodeNum.jsonPrimitive.int)
                        ClickResult.Consume
                    } ?: ClickResult.Pass
                }
            }
        }
    }

    NodeChipLayer(
        id = "node-chip",
        source = nodeSource,
        nodes = chipNodes,
        onNodeClick = onNodeClick,
        chipFilter = !feature.has("point_count"),
        onStackClick = onClusterMembers,
    )

    val badgeLabels = remember(stacks) { stacks.filter { it.count > 1 }.map { stackBadgeLabel(it.count) }.distinct() }
    StackBadgeLayer(
        id = "node-stack-badge",
        source = nodeSource,
        labels = badgeLabels,
        badgeFilter = feature.has(NodeFeatureKeys.STACK_COUNT) and !feature.has("point_count"),
    )
}

/**
 * Whether a tapped cluster should be listed rather than zoomed into.
 *
 * Supercluster answers `clusterMaxZoom + 1` for points that never split, which is past where the source clusters at
 * all, so zooming there changes nothing. A sentinel at or below [NO_EXPANSION_ZOOM] is a query that could not answer.
 */
internal fun clusterCannotSplit(expansionZoom: Double): Boolean =
    expansionZoom <= NO_EXPANSION_ZOOM || expansionZoom > CLUSTER_MAX_ZOOM

/** Small enough that a chip drawn over it hides it completely. */
private const val NODE_DOT_RADIUS = 12

private const val PRECISION_FILL_OPACITY = 0.15f
private const val CLUSTER_OPACITY = 0.9f
private const val CLUSTER_STEP_SMALL = 10
private const val CLUSTER_STEP_MEDIUM = 50
private const val CLUSTER_STEP_LARGE = 200

/**
 * The ground-truth circle a degraded position implies, in the node's own colour.
 *
 * Its own source: the circles are tessellated polygons, not the node points, so they cannot share the clustered source
 * the markers use. Shared with the node-detail mini-map, which asks the same question about one node.
 */
@Composable
internal fun NodePrecisionLayer(id: String, nodes: List<Node>) {
    val source = rememberFeatureSource(nodes) { precisionCirclesToFeatureCollection(nodes) }
    FillLayer(id = "$id-fill", source = source) {
        color = feature[NodeFeatureKeys.BACKGROUND].convertToColor(const(Color.Gray))
        opacity = const(PRECISION_FILL_OPACITY)
        outlineColor = feature[NodeFeatureKeys.BACKGROUND].convertToColor(const(Color.Gray))
    }
}
