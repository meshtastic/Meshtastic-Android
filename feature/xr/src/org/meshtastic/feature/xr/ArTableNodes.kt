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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.meshtastic.feature.map.terrain.spatial.CometSchedule
import org.meshtastic.feature.map.terrain.spatial.NodeLayerRefresher
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.NANOS_PER_SECOND
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import java.io.ByteArrayOutputStream

/** A node's name over its pin, drawn as the 2D map draws it. */
internal class ArChip(val id: Long, val bitmap: Bitmap, val at: FloatArray)

/** A waypoint's icon and name over its pin. */
internal class ArWaypointChip(val id: Int, val bitmap: Bitmap, val at: FloatArray)

/**
 * The ground of the table as glTF, so any renderer that reads it can draw it: the terrain with its image, and each
 * vertex-colored layer with a white one, which glTF multiplies away. It stands until the circle or the layers change.
 */
internal class TableGround(
    val models: List<ByteArray>,
    val flat: Boolean,
    val geometry: SpatialTerrainGeometry,
    val circle: SpatialCircle,
) {
    /** One cell of the ground grid in meters: a node moves the table only by more than this. */
    val cellMeters: Double = cellMeters(geometry)
}

/** The chips over the pins, nodes' and waypoints', all [width] wide and lifted [lift] over their pins. */
internal class TableChips(
    val nodes: List<ArChip>,
    val waypoints: List<ArWaypointChip>,
    val width: Float,
    val lift: Float,
)

/** The comets' models by color, and the paths of the links' comets and the trace route's. */
internal class TableCometPaths(
    val models: Map<Rgb, ByteArray>,
    val links: Map<Long, CometPath>,
    val routes: List<CometPath>,
)

/** What a node layer was drawn from, so a refresh can tell whether it has to be drawn again. */
internal data class TableDrawnFrom(
    val key: List<SpatialNodeSnapshot>,
    val waypoints: List<SpatialWaypointSnapshot>,
    val route: TerrainRoute?,
    val keep: Set<Long>,
    val meshLinks: List<TerrainLink>,
)

/**
 * What the nodes put on the table: their pin layer as glTF, the waypoints' and the geofence outlines', the chips and
 * comets, and the markers a tap picks from.
 */
internal class TableNodes(
    val marker: ByteArray?,
    val waypointModel: ByteArray?,
    val fenceModel: ByteArray?,
    val chips: TableChips,
    val comets: TableCometPaths,
    val markers: Map<Long, NodeMarker>,
    val drawnFrom: TableDrawnFrom,
)

internal fun tableGround(built: BuiltTerrain, circle: SpatialCircle): TableGround {
    val white = whitePng()
    val ground =
        built.image?.let { terrainGlb(built.terrain, it, "image/jpeg") }
            ?: terrainGlb(built.terrain, white, "image/png")
    val layers =
        listOfNotNull(built.skirt, built.bezel, built.buildings, built.contours).map {
            terrainGlb(it, white, "image/png")
        }
    val labels = built.labels?.let { contourLabelGlb(it) }
    val names = built.places?.let { terrainGlb(it.mesh, it.image, "image/png", cutout = true) }
    return TableGround(listOf(ground) + layers + listOfNotNull(labels, names), built.flat, built.geometry, circle)
}

internal fun tableNodes(nodes: NodeLayers, pins: WaypointLayer, drawnFrom: TableDrawnFrom): TableNodes {
    val white = whitePng()
    val quad = chipMeshData()
    val links = CometSchedule.cappedLinks(nodes.links)
    val paths = links.values + nodes.routes
    val chips =
        TableChips(
            nodes =
            nodes.chips.map {
                ArChip(it.id, chipBitmap(it.name, it.color), floatArrayOf(it.at.x, it.at.y, it.at.z))
            },
            waypoints =
            pins.chips.map {
                ArWaypointChip(it.id, chipBitmap(it.label, WAYPOINT_COLOR), floatArrayOf(it.at.x, it.at.y, it.at.z))
            },
            // Wider than on Android XR, where the table is an arm's length away: a phone looks at it from further off.
            width = quad.positions[CHIP_HALF_WIDTH_INDEX] * 2 * PHONE_CHIP_SCALE,
            lift = quad.positions[CHIP_TOP_INDEX] * (PHONE_CHIP_SCALE - 1),
        )
    return TableNodes(
        marker = nodes.mesh?.let { terrainGlb(it, white, "image/png") },
        waypointModel = pins.mesh?.let { terrainGlb(it, white, "image/png") },
        fenceModel = pins.fences?.let { terrainGlb(it, white, "image/png") },
        chips = chips,
        comets =
        TableCometPaths(
            paths.map { it.color }.distinct().associateWith { terrainGlb(cometMeshData(it), white, "image/png") },
            links,
            nodes.routes,
        ),
        markers = nodes.markers.associateBy { it.node.id },
        drawnFrom = drawnFrom,
    )
}

private fun chipBitmap(label: String, color: Rgb): Bitmap {
    val png = ChipImage.draw(label, color)
    return BitmapFactory.decodeByteArray(png, 0, png.size)
}

/** One white pixel: the image a vertex-colored layer is drawn with, since [terrainGlb] always drapes one. */
internal fun whitePng(): ByteArray {
    val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
    return ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
        bitmap.recycle()
        out.toByteArray()
    }
}

/** The comet flight of the node layer on the table now, for a refresh to wait on. */
internal class FlightRef {
    var flight: CometFlight? = null
}

/** What the node layer is to show: the nodes in view, the trace route over them, and the picks past the chip cut. */
private data class WantedNodes(
    val key: List<SpatialNodeSnapshot>,
    val waypoints: List<SpatialWaypointSnapshot>,
    val route: TerrainRoute?,
    val meshLinks: List<TerrainLink>,
    val picked: List<Long>,
) {
    /** What the layer for this would be drawn from on [ground]: a pick it pushes past the cut keeps its chip. */
    fun drawnFrom(ground: TableGround) = TableDrawnFrom(
        key,
        waypoints,
        route,
        picksOutsideCut(picked, nodeMarkers(ground.geometry, key, ground.circle)),
        meshLinks,
    )

    fun differsFrom(drawn: TableDrawnFrom, ground: TableGround): Boolean {
        val want = drawnFrom(ground)
        return want.route != drawn.route ||
            want.meshLinks != drawn.meshLinks ||
            want.keep != drawn.keep ||
            want.waypoints != drawn.waypoints ||
            layersStale(drawn.key, want.key, ground.cellMeters)
    }
}

/** What the table holds the node layer for: its ground, the layer it was built with, and the inputs that change it. */
internal class LiveNodeInputs(
    val nodes: List<SpatialNodeSnapshot>,
    val waypoints: List<SpatialWaypointSnapshot>,
    val route: TerrainRoute?,
    val meshLinks: List<TerrainLink>,
    val picked: List<Long>,
)

/**
 * The node layer of the table, [first] until what [inputs] say is drawn changes, then a new one, timed by
 * [NodeLayerRefresher] and after a gap between comets so none is cut short. The ground is not touched.
 */
@Composable
internal fun rememberLiveNodes(
    ground: TableGround,
    first: TableNodes,
    inputs: LiveNodeInputs,
    flightRef: FlightRef,
    buildDispatcher: CoroutineDispatcher,
): State<TableNodes> {
    val key = remember(inputs.nodes, ground) { nodeLayerKey(inputs.nodes, ground.circle) }
    val pinned = remember(inputs.waypoints, ground) { waypointKey(inputs.waypoints, ground.circle) }
    // The latest of what is wanted, read again after each wait.
    val wanted by rememberUpdatedState(WantedNodes(key, pinned, inputs.route, inputs.meshLinks, inputs.picked))
    return produceState(first, ground, first) {
        val refresher =
            NodeLayerRefresher<WantedNodes, TableNodes>(first) { w, d -> w.differsFrom(d.drawnFrom, ground) }
        refresher.follow(
            snapshotFlow { wanted },
            { wanted },
            { target, _ ->
                val drawnFrom = target.drawnFrom(ground)
                val built =
                    withContext(buildDispatcher) {
                        val layers =
                            nodeLayers(
                                ground.geometry,
                                drawnFrom.key,
                                ground.circle,
                                drawnFrom.route,
                                drawnFrom.keep,
                                drawnFrom.meshLinks,
                            )
                        tableNodes(
                            layers,
                            waypointLayer(ground.geometry, drawnFrom.waypoints, ground.circle),
                            drawnFrom,
                        )
                    }
                awaitLanding(flightRef.flight)
                built
            },
        ) {
            value = it
        }
    }
}

/** The last suspension before a swap, so a comet sent while the layer was built lands first. */
private suspend fun awaitLanding(flight: CometFlight?) {
    var last = 0L
    awaitNoFlight({ flight?.isFlying == true }, flight?.longestFlight ?: 0.0) {
        val now = withFrameNanos { it }
        val dt = if (last == 0L) 0.0 else (now - last) / NANOS_PER_SECOND
        last = now
        dt
    }
}

private const val PHONE_CHIP_SCALE = 1.8f
private const val CHIP_HALF_WIDTH_INDEX = 3
private const val CHIP_TOP_INDEX = 7
private const val PNG_QUALITY = 100
