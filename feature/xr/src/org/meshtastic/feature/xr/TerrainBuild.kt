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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.CustomMesh
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.MeshEntity
import androidx.xr.scenecore.Space
import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.MapterhornElevationTiles
import org.meshtastic.feature.map.terrain.MapterhornEndpoints
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.mapterhornTileCache
import org.meshtastic.feature.map.terrain.spatial.MapterhornTileSource
import org.meshtastic.feature.map.terrain.spatial.PlaceLabel
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialHeightGrid
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.xr.scene.loadGltfOrNull

/** What the map stands on once built, and what to say about it. */
internal class BuiltTerrain(
    val geometry: SpatialTerrainGeometry,
    val terrain: TerrainMeshData,
    /** The table's side, apart from [terrain] when an image is draped on it. */
    val skirt: TerrainMeshData?,
    val bezel: TerrainMeshData,
    /** What stands on or is written over the ground. */
    val overlays: TerrainOverlays,
    /** JPEG to drape over [terrain], null to draw it in its elevation colors. */
    val image: ByteArray?,
    val flat: Boolean,
) {
    val buildings: TerrainMeshData?
        get() = overlays.buildings

    val contours: TerrainMeshData?
        get() = overlays.contours

    val labels: ContourLabelSheet?
        get() = overlays.labels

    val places: PlacesLayer?
        get() = overlays.places
}

/** The buildings, contour lines, their elevation [labels] and the place names over one ground build. */
internal class TerrainOverlays(
    val buildings: TerrainMeshData?,
    val contours: TerrainMeshData?,
    /** The elevations set in the index lines, null with no contours or no line long enough to carry one. */
    val labels: ContourLabelSheet?,
    val places: PlacesLayer? = null,
)

/** Builds the ground for [circle] and [layers] and puts it on [stage]'s wheel, again whenever either changes. */
@Composable
internal fun TerrainEntities(
    stage: TableStage?,
    session: Session,
    circle: SpatialCircle,
    layers: TerrainLayers,
    http: HttpClient,
    cache: TerrainCache,
    terrainRegions: suspend () -> List<RegionTerrain>,
    buildDispatcher: CoroutineDispatcher,
    onGround: (Ground?) -> Unit,
    onStatus: (TerrainStatus) -> Unit,
) {
    val groundChanged by rememberUpdatedState(onGround)
    val statusChanged by rememberUpdatedState(onStatus)
    // Keyed on whether there are buildings, not on which source: the caller may hand over a new one on any
    // recomposition.
    val current by rememberUpdatedState(layers)
    val regions by rememberUpdatedState(terrainRegions)
    val fontScale by rememberUpdatedState(LocalDensity.current.fontScale)
    LaunchedEffect(stage, circle, layers.imagery, layers.buildings != null, layers.contours, layers.places != null) {
        val table = stage ?: return@LaunchedEffect
        statusChanged(TerrainStatus.Loading)
        val built =
            try {
                val perUnit = table.wheel.getScale(Space.ACTIVITY)
                withContext(buildDispatcher) {
                    buildTerrain(circle, current, http, cache, regions, ContourLabelSize(perUnit, fontScale))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // The message names tile coordinates, which place the mesh to a few kilometers.
                Logger.w { "Terrain map failed to build: ${e::class.simpleName}" }
                statusChanged(TerrainStatus.Failed)
                return@LaunchedEffect
            }
        // The draped terrain is a model: SceneCore takes a run-time image only inside one.
        val models = ArrayList<GltfModel>()
        var made = false
        try {
            built.image?.let { image ->
                val glb = withContext(buildDispatcher) { terrainGlb(built.terrain, image, "image/jpeg") }
                val terrain = loadGltfOrNull(session, glb, "terrain")
                if (terrain == null) {
                    statusChanged(TerrainStatus.Failed)
                    return@LaunchedEffect
                }
                models += terrain
            }
            built.places?.let { places ->
                val glb =
                    withContext(buildDispatcher) { terrainGlb(places.mesh, places.image, "image/png", cutout = true) }
                loadGltfOrNull(session, glb, "places")?.let(models::add)
            }
            built.labels?.let { sheet ->
                val glb = withContext(buildDispatcher) { contourLabelGlb(sheet) }
                loadGltfOrNull(session, glb, "contour-labels")?.let(models::add)
            }
            made = true
        } finally {
            // A cancel part way leaves models with nothing to close them.
            if (!made) models.forEach { it.close() }
        }
        // Nothing suspends from here to the hand-over: a cancel in between would leave entities with nothing to
        // dispose them.
        val ground = createGround(session, table, built, circle, models)
        val shown = table.show {
            destroy(ground.entities, ground.meshes)
            models.forEach { it.close() }
        }
        groundChanged(ground)
        statusChanged(if (built.flat) TerrainStatus.Flat else TerrainStatus.Ready)
        try {
            awaitCancellation()
        } finally {
            groundChanged(null)
            table.clear(shown)
        }
    }
}

/** What one ground build put on the wheel. */
internal class Ground(
    val entities: List<Entity>,
    val meshes: List<CustomMesh>,
    val geometry: SpatialTerrainGeometry,
    val circle: SpatialCircle,
    /** The ground's surface, draped or in its elevation colors, which the photoreal tiles stand in for. */
    val surface: Entity? = null,
    /** The highest roof standing on it, with buildings drawn. */
    val roofTop: Float? = null,
) {
    /** One cell of the ground grid in meters: a node moves the table only by more than this. */
    val cellMeters: Double = cellMeters(geometry)

    /** The highest ground on the table. */
    val terrainTop: Float = geometry.groundHeights.maxOrNull() ?: 0f
}

private fun createGround(
    session: Session,
    table: TableStage,
    built: BuiltTerrain,
    circle: SpatialCircle,
    models: List<GltfModel>,
): Ground {
    val material = table.material
    val plain =
        listOfNotNull(
            built.terrain.takeIf { built.image == null },
            built.skirt,
            built.bezel,
            built.buildings,
            built.contours,
        )
    val meshes = plain.map { createMesh(session, it) }
    val drawn = meshes.map { MeshEntity.create(session, it, listOf(material), 0, Pose.Identity, table.wheel) }
    val modeled = models.map { GltfModelEntity.create(session, it, Pose.Identity, table.wheel) }
    val surface = if (built.image != null) modeled.firstOrNull() else drawn.firstOrNull()
    return Ground(drawn + modeled, meshes, built.geometry, circle, surface, built.buildings?.let(::highestPoint))
}

/** What to draw on the ground: the image over it, the buildings, the contour lines and the place names. */
internal class TerrainLayers(
    val imagery: TerrainImagery?,
    val buildings: TerrainBuildingSource?,
    val contours: ContourUnits?,
    val places: TerrainPlaceSource? = null,
)

internal suspend fun buildTerrain(
    circle: SpatialCircle,
    layers: TerrainLayers,
    http: HttpClient,
    cache: TerrainCache,
    terrainRegions: suspend () -> List<RegionTerrain>,
    labelSize: ContourLabelSize? = null,
): BuiltTerrain = coroutineScope {
    val imagery = layers.imagery
    val buildings = layers.buildings
    val contours = layers.contours
    val frame = SpatialFrame(circle.bounds)
    // Fetched while the elevation is sampled, and not again when only an overlay or the route changed.
    val kept = imagery?.let { cache.image(circle, it.id) }
    val draped =
        imagery
            ?.takeIf { kept == null }
            ?.let { layer ->
                async { terrainImage(frame.bounds, layer, http)?.also { cache.keep(circle, layer.id, it) } }
            }
    val footprints = buildings?.let { async { footprintsOrNone(it, frame.bounds) } }
    val names = layers.places?.let { async { placeLabelsOrNone(it, frame.bounds) } }
    val grid =
        cache.grid(circle)
            ?: run {
                // Per build: the tiles' network-failed latch never resets, and the regions are read when needed.
                val elevation =
                    MapterhornTileSource(MapterhornElevationTiles(http, mapterhornTileCache(), terrainRegions()))
                groundKeptUnlessStandIn(circle, cache, { elevation.servedStandIn }) { sampleGround(frame, elevation) }
            }
    val relief = (grid.maxElevation - grid.baseElevation).toDouble()
    val transform =
        SpatialModelTransform(
            frame,
            grid.baseElevation.toDouble(),
            grid.maxElevation.toDouble(),
            verticalExaggeration = reliefExaggeration(relief, maxOf(frame.widthMeters, frame.depthMeters)),
        )
    val geometry = SpatialTerrainGeometry(grid, transform)
    val image = kept ?: draped?.await()
    val labels = contours?.let { units ->
        val metrics = ContourLabelMetrics.forTable(transform.diskRadius, labelSize?.grow(transform.diskRadius) ?: 1f)
        // Clear of the rim by the gap a label keeps from its own line.
        val reach = transform.diskRadius - metrics.gap
        ContourLabels.place(TerrainContours.indexLines(geometry, units), units, metrics, reach)
    }
    val lines = contours?.let {
        TerrainContours.meshData(geometry, it, onImage = image != null, labels = labels.orEmpty())
    }
    val raised = footprints?.await()?.let { TerrainBuildings.meshData(it, geometry) }
    Logger.d { "Terrain triangles: contours ${lines.triangleCount}, buildings ${raised.triangleCount}" }
    BuiltTerrain(
        geometry = geometry,
        terrain = terrainMeshData(geometry, grid.baseElevation.toDouble(), grid.maxElevation.toDouble(), image != null),
        skirt = if (image != null) skirtMeshData(geometry) else null,
        bezel = bezelMeshData(transform.diskRadius),
        overlays =
        TerrainOverlays(
            buildings = raised,
            contours = lines,
            labels = labels?.let { ContourLabelSheet.of(it, geometry, TerrainContours.indexColor(image != null)) },
            places = names?.await()?.let { TerrainPlaces.layer(it, geometry) },
        ),
        image = image,
        flat = !grid.hasAnyTerrain,
    )
}

/** How big the table stands, in real-world [metersPerUnit] of its model, and the user's [fontScale]. */
internal class ContourLabelSize(private val metersPerUnit: Float, private val fontScale: Float) {
    /** The factor [ContourLabelMetrics.forTable] takes for a disk of [diskRadius] model units. */
    fun grow(diskRadius: Float): Float =
        ContourLabelMetrics.grow(2 * diskRadius * metersPerUnit, TABLE_VIEWING_METERS, fontScale)
}

private val TerrainMeshData?.triangleCount: Int
    get() = if (this == null) 0 else indices.size / TRIANGLE_CORNERS

/**
 * The ground from [sample], kept in [cache] for [circle] unless it was built from region stand-ins, so the next build
 * after the network is back downloads the exact tiles.
 */
internal suspend fun groundKeptUnlessStandIn(
    circle: SpatialCircle,
    cache: TerrainCache,
    servedStandIn: () -> Boolean,
    sample: suspend () -> SpatialHeightGrid,
): SpatialHeightGrid = sample().also { if (!servedStandIn()) cache.keep(circle, it) }

private suspend fun sampleGround(frame: SpatialFrame, source: MapterhornTileSource): SpatialHeightGrid {
    val plan =
        SpatialHeightGrid.plan(
            frame,
            maxTriangles = MAX_TRIANGLES,
            dataMaxZoom = minOf(source.finestDataZoom(), MapterhornEndpoints.TILES_MAX_ZOOM),
        )
    return SpatialHeightGrid.sample(frame, plan, source).cleaned()
}

internal suspend fun hasBuildings(source: TerrainBuildingSource): Boolean = try {
    source.available()
} catch (e: CancellationException) {
    throw e
} catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
    Logger.w { "Buildings could not be checked: ${e::class.simpleName}" }
    false
}

/** The map is drawn without buildings when they cannot be read. */
private suspend fun footprintsOrNone(source: TerrainBuildingSource, bounds: GeoBounds): List<BuildingFootprint> = try {
    source.footprints(bounds)
} catch (e: CancellationException) {
    throw e
} catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
    Logger.w { "Buildings could not be read: ${e::class.simpleName}" }
    emptyList()
}

/** The map is drawn without place names when they cannot be read. */
private suspend fun placeLabelsOrNone(source: TerrainPlaceSource, bounds: GeoBounds): List<PlaceLabel> =
    orWithout("Place names", emptyList()) { source.labels(bounds) }

internal suspend fun <T> orWithout(what: String, fallback: T, read: suspend () -> T): T = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
    Logger.w { "$what could not be read: ${e::class.simpleName}" }
    fallback
}

private const val MAX_TRIANGLES = 90_000

private const val TRIANGLE_CORNERS = 3
