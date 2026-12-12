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
@file:Suppress("MagicNumber")

package org.meshtastic.app.map

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.location.Location
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdate
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.GroundOverlay
import com.google.android.gms.maps.model.GroundOverlayOptions
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.PatternItem
import com.google.android.gms.maps.model.StrokeStyle
import com.google.android.gms.maps.model.StyleSpan
import com.google.maps.android.SphericalUtil
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapEffect
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapType
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MapsComposeExperimentalApi
import com.google.maps.android.compose.MarkerComposable
import com.google.maps.android.compose.MarkerInfoWindow
import com.google.maps.android.compose.Polygon
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.TileOverlay
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import com.google.maps.android.compose.widgets.ScaleBar
import com.google.maps.android.data.parser.geojson.GeoJsonParser
import com.google.maps.android.data.renderer.UrlIconProvider
import com.google.maps.android.data.renderer.mapper.toLayer
import com.google.maps.android.data.renderer.mapview.MapViewRenderer
import com.google.maps.android.data.renderer.model.DataLayer
import com.google.maps.android.data.renderer.model.Feature
import com.google.maps.android.data.renderer.model.Geometry
import com.google.maps.android.data.renderer.model.LineStyle
import com.google.maps.android.data.renderer.model.MultiGeometry
import com.google.maps.android.data.renderer.model.PointGeometry
import com.google.maps.android.data.renderer.model.PointStyle
import com.google.maps.android.data.renderer.model.PolygonStyle
import com.google.maps.android.heatmaps.Gradient
import com.google.maps.android.heatmaps.HeatmapTileProvider
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.app.map.component.CustomTileProviderManagerSheet
import org.meshtastic.app.map.component.MapTypeDropdown
import org.meshtastic.app.map.component.NodeClusterMarkers
import org.meshtastic.app.map.component.WaypointMarkers
import org.meshtastic.app.map.model.NodeClusterItem
import org.meshtastic.app.map.offline.pmtiles.OfflineRegionExtractor
import org.meshtastic.app.map.offline.pmtiles.OfflineVectorOverlay
import org.meshtastic.app.map.offline.pmtiles.component.OfflineRegionManagerSection
import org.meshtastic.app.map.offline.terrain.ContourOverlay
import org.meshtastic.app.map.offline.terrain.HillshadeTileProvider
import org.meshtastic.app.map.tiles.RasterBasemap
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.TracerouteOverlay
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.geofence.toGeofence
import org.meshtastic.core.model.hasFix
import org.meshtastic.core.model.isLocked
import org.meshtastic.core.model.isModifiableBy
import org.meshtastic.core.model.util.GeoConstants.DEG_D
import org.meshtastic.core.model.util.GeoConstants.HEADING_DEG
import org.meshtastic.core.model.util.TimeConstants
import org.meshtastic.core.model.util.isValidCodePoint
import org.meshtastic.core.model.util.kmhIn
import org.meshtastic.core.model.util.metersIn
import org.meshtastic.core.model.util.toCodePointString
import org.meshtastic.core.model.util.toString
import org.meshtastic.core.model.util.waypointIconOrDefault
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.alt
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.geofence_box_author_hint
import org.meshtastic.core.resources.geofence_box_use_view
import org.meshtastic.core.resources.heading
import org.meshtastic.core.resources.latitude
import org.meshtastic.core.resources.longitude
import org.meshtastic.core.resources.manage_map_layers
import org.meshtastic.core.resources.map_tile_source
import org.meshtastic.core.resources.now
import org.meshtastic.core.resources.position
import org.meshtastic.core.resources.sats
import org.meshtastic.core.resources.speed
import org.meshtastic.core.resources.speed_kmh
import org.meshtastic.core.resources.speed_mph
import org.meshtastic.core.resources.timestamp
import org.meshtastic.core.resources.track_point
import org.meshtastic.core.resources.unknown
import org.meshtastic.core.resources.xr_terrain_on_desk
import org.meshtastic.core.ui.component.NodeChip
import org.meshtastic.core.ui.component.Quality
import org.meshtastic.core.ui.icon.Layers
import org.meshtastic.core.ui.icon.Map
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.ViewInAr
import org.meshtastic.core.ui.theme.TracerouteColors
import org.meshtastic.core.ui.util.ActiveWhileStarted
import org.meshtastic.core.ui.util.KeepScreenOn
import org.meshtastic.core.ui.util.LocalTvMode
import org.meshtastic.core.ui.util.PermissionStatus
import org.meshtastic.core.ui.util.formatAgo
import org.meshtastic.core.ui.util.formatPositionTime
import org.meshtastic.core.ui.util.rememberLocationPermissionState
import org.meshtastic.core.ui.util.showToast
import org.meshtastic.feature.coverage.rememberCoverageEstimate
import org.meshtastic.feature.map.BaseMapViewModel.MapFilterState
import org.meshtastic.feature.map.MapBounds
import org.meshtastic.feature.map.MapNodePolicy
import org.meshtastic.feature.map.TRACK_FADE_LEVELS
import org.meshtastic.feature.map.TRACK_STOP_RADIUS_METERS
import org.meshtastic.feature.map.component.ClusterMemberEntry
import org.meshtastic.feature.map.component.ClusterMembersDialog
import org.meshtastic.feature.map.component.CustomMapLayersSheet
import org.meshtastic.feature.map.component.DeleteWaypointDialog
import org.meshtastic.feature.map.component.EditWaypointDialog
import org.meshtastic.feature.map.component.MapButton
import org.meshtastic.feature.map.component.MapControlsOverlay
import org.meshtastic.feature.map.component.MapFilterSheet
import org.meshtastic.feature.map.component.MeshMapFitPadding
import org.meshtastic.feature.map.component.NodeTrackFilterMenu
import org.meshtastic.feature.map.component.OfflineStatusBanner
import org.meshtastic.feature.map.component.RasterOverlayToggles
import org.meshtastic.feature.map.component.SitePlannerHost
import org.meshtastic.feature.map.component.SitePlannerLaunch
import org.meshtastic.feature.map.component.WaypointInfoDialog
import org.meshtastic.feature.map.component.mapFilterActions
import org.meshtastic.feature.map.component.toSitePlannerParams
import org.meshtastic.feature.map.geojson.sanitizeImportedIconUrl
import org.meshtastic.feature.map.includes
import org.meshtastic.feature.map.kml.ICON_URL_PROPERTY
import org.meshtastic.feature.map.kml.KmlGroundOverlay
import org.meshtastic.feature.map.layers.LayerType
import org.meshtastic.feature.map.layers.MapLayerItem
import org.meshtastic.feature.map.layers.MapLayerRefusal
import org.meshtastic.feature.map.layers.opacityOf
import org.meshtastic.feature.map.layers.toPickedMapFile
import org.meshtastic.feature.map.mergeStationaryRuns
import org.meshtastic.feature.map.stackCoincident
import org.meshtastic.feature.map.survey.SignalSurveyCellInfo
import org.meshtastic.feature.map.survey.SignalSurveySection
import org.meshtastic.feature.map.survey.SignalSurveyViewModel
import org.meshtastic.feature.map.survey.SurveyCellUi
import org.meshtastic.feature.map.survey.SurveyLink
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.MapterhornEndpoints
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.tiles.mapAttributionText
import org.meshtastic.feature.map.tracerouteNodeSelection
import org.meshtastic.feature.map.trackFadeAlpha
import org.meshtastic.feature.map.trackFadeLevel
import org.meshtastic.feature.map.trackFadeLevelAlpha
import org.meshtastic.feature.map.trackRecency
import org.meshtastic.feature.xr.LocalOpenDeskTable
import org.meshtastic.proto.BoundingBox
import org.meshtastic.proto.Position
import org.meshtastic.proto.Waypoint
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import android.graphics.Color as AndroidColor
import com.google.android.gms.maps.GoogleMap as GmsGoogleMap
import com.google.maps.android.data.renderer.model.Polygon as ModelPolygon

// region --- Map Mode ---

/**
 * Discriminated mode for [MapView] — replaces the original pile of nullable parameters with a type-safe sealed
 * hierarchy. Each mode carries only the data it needs; the shared infrastructure (location tracking, tile providers,
 * controls overlay) is available in every mode.
 */
sealed interface GoogleMapMode {
    /** Standard map: node clusters, waypoints, custom layers, waypoint editing. */
    data object Main : GoogleMapMode

    /** Focused node position track: polyline + gradient markers for historical positions. */
    data class NodeTrack(
        val focusedNode: Node?,
        val positions: List<Position>,
        val selectedPositionTime: Int? = null,
        val onPositionSelected: ((Int) -> Unit)? = null,
    ) : GoogleMapMode

    /** Traceroute visualization: offset forward/return polylines + hop markers. */
    data class Traceroute(
        val overlay: TracerouteOverlay?,
        val nodePositions: Map<Int, Position>,
        val onMappableCountChanged: (shown: Int, total: Int) -> Unit,
    ) : GoogleMapMode
}

// endregion

private const val TRACEROUTE_OFFSET_METERS = 100.0
private const val TRACEROUTE_BOUNDS_PADDING_PX = 120

/**
 * Fits [bounds] inside [MeshMapFitPadding], clear of the toolbar and the zoom pair. `newLatLngBounds` takes one padding
 * for every edge and centres the fit, so it fits the padded box and then moves that box to where the padding puts it.
 */
private fun CameraPositionState.frameInsideChrome(
    bounds: LatLngBounds,
    mapSize: IntSize,
    density: Density,
    layoutDirection: LayoutDirection,
) = with(density) {
    val left = MeshMapFitPadding.calculateLeftPadding(layoutDirection).roundToPx()
    val right = MeshMapFitPadding.calculateRightPadding(layoutDirection).roundToPx()
    val top = MeshMapFitPadding.calculateTopPadding().roundToPx()
    val bottom = MeshMapFitPadding.calculateBottomPadding().roundToPx()
    val width = (mapSize.width - left - right).coerceAtLeast(1)
    val height = (mapSize.height - top - bottom).coerceAtLeast(1)
    move(CameraUpdateFactory.newLatLngBounds(bounds, width, height, 0))
    move(CameraUpdateFactory.scrollBy((right - left) / 2f, (bottom - top) / 2f))
}

/**
 * Animates to the update [build] returns and reports whether it landed. `CameraUpdateFactory` throws
 * NullPointerException when the Maps SDK never initialized, and `animate` throws IllegalStateException when a gesture
 * interrupts it; neither should take the app down.
 */
private suspend fun CameraPositionState.animateOrLog(what: String, build: () -> CameraUpdate): Boolean = try {
    animate(build())
    true
} catch (e: IllegalStateException) {
    if (e is CancellationException) currentCoroutineContext().ensureActive()
    Logger.d { "Error $what: ${e.message}" }
    false
} catch (@Suppress("TooGenericExceptionCaught") e: NullPointerException) {
    Logger.e(e) { "Error $what: the Maps SDK is not initialized" }
    false
}

// Shared geofence overlay styling (orange, matching the fdroid flavor).
private val GEOFENCE_OVERLAY_COLOR = Color(0xFFFF9800)
private const val GEOFENCE_FILL_ALPHA = 0.12f
private const val GEOFENCE_STROKE_WIDTH = 2f

// simplestyle-spec fallbacks for imported GeoJSON overlays that omit these keys; tune here.
// 0.35 lets stacked contour bands read as a gradient.
private const val DEFAULT_GEOJSON_FILL_OPACITY = 0.35f
private const val DEFAULT_GEOJSON_STROKE_WIDTH = 2f

// Minimum lat/lon delta (~11 m) between the two box-authoring corner taps; below this the box would be degenerate
// (zero-area) so the second tap is ignored.
private const val BOX_AUTHORING_MIN_CORNER_DELTA = 1e-4

/** Above the raster basemap at -1, below every marker and shape the mesh draws at 0 and up. */
private const val OVERLAY_Z_INDEX = -0.5f

// A tapped cluster opens to at least this span, about street level, matching the Apple map's floor.
private const val CLUSTER_FIT_MIN_SPAN_METERS = 140.0
private val CLUSTER_FIT_PADDING = 64.dp
private const val METERS_PER_DEGREE = 111_320.0

/** These bounds grown, about their center, to at least [meters] across. */
private fun LatLngBounds.atLeastSpan(meters: Double): LatLngBounds {
    val halfLatitude = meters / 2 / METERS_PER_DEGREE
    val halfLongitude = halfLatitude / cos(Math.toRadians(center.latitude)).coerceAtLeast(MIN_COS_LATITUDE)
    return including(LatLng(center.latitude + halfLatitude, center.longitude + halfLongitude))
        .including(LatLng(center.latitude - halfLatitude, center.longitude - halfLongitude))
}

private const val MIN_COS_LATITUDE = 0.01

/** Below the offline vector layer's own water/roads/boundaries (-0.75f) so those still draw on top of the shading. */
private const val TERRAIN_HILLSHADE_Z_INDEX = -0.9f

/** Clears Google's own logo and the zoom controls, both of which sit along the bottom edge. */
private val ATTRIBUTION_BOTTOM_PADDING = 4.dp
private const val ATTRIBUTION_SCRIM_ALPHA = 0.7f
private const val MAX_TRACK_MARKERS = 500
private const val TRACK_POINT_SIZE_DP = 24f
private const val SELECTED_TRACK_POINT_SIZE_DP = 32f
private const val TRACK_POINT_OUTER_FRACTION = 10f / 24f
private const val TRACK_POINT_RING_FRACTION = 4f / 24f
private const val COORDINATE_DECIMALS = 5

@Suppress("CyclomaticComplexMethod", "LongMethod")
@OptIn(MapsComposeExperimentalApi::class, ExperimentalMaterial3Api::class)
@Composable
fun MapView(
    modifier: Modifier = Modifier,
    mapViewModel: MapViewModel = assistedMetroViewModel(),
    navigateToNodeDetails: (Int) -> Unit = {},
    mode: GoogleMapMode = GoogleMapMode.Main,
    survey: SignalSurveyViewModel = metroViewModel(),
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val mapLayers by mapViewModel.mapLayers.collectAsStateWithLifecycle()

    // Collected here, not in a sheet: basemap selection and network layers report errors while no sheet is open.
    LaunchedEffect(mapViewModel) { mapViewModel.errorFlow.collectLatest { context.showToast(it) } }

    // --- Location permissions ---
    val locationPermission = rememberLocationPermissionState()
    var triggerLocationToggleAfterPermission by remember { mutableStateOf(false) }

    // --- Location tracking ---
    var isLocationTrackingEnabled by remember { mutableStateOf(false) }
    var followPhoneBearing by remember { mutableStateOf(false) }

    LaunchedEffect(locationPermission.isGranted) {
        if (locationPermission.isGranted && triggerLocationToggleAfterPermission) {
            isLocationTrackingEnabled = true
            triggerLocationToggleAfterPermission = false
        }
    }

    // --- File picker for map layers (Main mode) ---
    val filePickerLauncher =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                result.data?.data?.let { uri -> mapViewModel.addMapLayer(uri.toPickedMapFile(context)) }
            }
        }

    // --- UI state ---
    var mapFilterMenuExpanded by remember { mutableStateOf(false) }
    val mapFilterState by mapViewModel.mapFilterStateFlow.collectAsStateWithLifecycle()
    val ourNodeInfo by mapViewModel.ourNodeInfo.collectAsStateWithLifecycle()
    val channelSet by mapViewModel.channelSet.collectAsStateWithLifecycle()
    var editingWaypoint by remember { mutableStateOf<Waypoint?>(null) }
    var deletingWaypoint by remember { mutableStateOf<Waypoint?>(null) }
    var geofenceInfoWaypoint by remember { mutableStateOf<Waypoint?>(null) }
    val displayUnits by mapViewModel.displayUnits.collectAsStateWithLifecycle()

    // --- Geofence box authoring (Main mode) ---
    // When non-null, the user is defining a bounding box for [boxAuthoringDraft] by tapping two corners.
    var boxAuthoringDraft by remember { mutableStateOf<Waypoint?>(null) }
    var boxAuthoringFirstCorner by remember { mutableStateOf<LatLng?>(null) }
    var boxAuthoringSecondCorner by remember { mutableStateOf<LatLng?>(null) }

    val selectedGoogleMapType by mapViewModel.selectedGoogleMapType.collectAsStateWithLifecycle()
    val currentRasterBasemap by mapViewModel.selectedRasterBasemap.collectAsStateWithLifecycle()
    val offlineOverlayEnabled by mapViewModel.offlineOverlayEnabled.collectAsStateWithLifecycle()
    val terrainHillshadeEnabled by mapViewModel.terrainHillshadeEnabled.collectAsStateWithLifecycle()
    val terrainShadeValleysEnabled by mapViewModel.terrainShadeValleysEnabled.collectAsStateWithLifecycle()
    val terrainContoursEnabled by mapViewModel.terrainContoursEnabled.collectAsStateWithLifecycle()
    val mapNetworkAvailable by mapViewModel.mapNetworkAvailable.collectAsStateWithLifecycle()
    val enabledOverlayIds by mapViewModel.enabledOverlayIds.collectAsStateWithLifecycle()
    val layerOpacity by mapViewModel.layerOpacity.collectAsStateWithLifecycle()

    var mapTypeMenuExpanded by remember { mutableStateOf(false) }
    var showCustomTileManagerSheet by remember { mutableStateOf(false) }

    // --- Camera ---
    // Main mode persists camera; NodeTrack/Traceroute use ephemeral state with auto-centering.
    val cameraPositionState =
        if (mode is GoogleMapMode.Main) mapViewModel.cameraPositionState else rememberCameraPositionState()
    val cameraInitialization by mapViewModel.cameraInitialization.collectAsStateWithLifecycle()
    var isMapLoaded by remember { mutableStateOf(false) }

    // --- Signal survey ---
    val surveyCells by survey.cells.collectAsStateWithLifecycle()
    val surveyHeatPoints by survey.heatPoints.collectAsStateWithLifecycle()
    val surveyColors = Quality.entries.associateWith { it.color() }
    // Squares grow as the map zooms out, so a survey stays visible at city scale.
    LaunchedEffect(cameraPositionState, survey) {
        snapshotFlow { cameraPositionState.position }
            .collect { camera -> survey.setCamera(zoom = camera.zoom.toDouble(), latitude = camera.target.latitude) }
    }
    val surveyLinks by survey.selectedLinks.collectAsStateWithLifecycle()

    if (mode is GoogleMapMode.Main) {
        LaunchedEffect(cameraPositionState.isMoving, cameraInitialization) {
            if (!cameraPositionState.isMoving && cameraInitialization == CameraInitialization.Restored) {
                mapViewModel.saveCameraPosition(cameraPositionState.position)
            }
        }
    }

    // --- FusedLocation ---
    val fusedLocationClient = remember { LocationServices.getFusedLocationProviderClient(context) }
    val locationCallback = remember {
        object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                if (isLocationTrackingEnabled) {
                    locationResult.lastLocation?.let { location ->
                        val latLng = LatLng(location.latitude, location.longitude)
                        coroutineScope.launch {
                            cameraPositionState.animateOrLog("animating camera to location") {
                                if (followPhoneBearing) {
                                    val bearing =
                                        if (location.hasBearing()) {
                                            location.bearing
                                        } else {
                                            cameraPositionState.position.bearing
                                        }
                                    CameraUpdateFactory.newCameraPosition(
                                        CameraPosition.Builder()
                                            .target(latLng)
                                            .zoom(cameraPositionState.position.zoom)
                                            .bearing(bearing)
                                            .build(),
                                    )
                                } else {
                                    CameraUpdateFactory.newLatLngZoom(latLng, cameraPositionState.position.zoom)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    ActiveWhileStarted(enabled = isLocationTrackingEnabled && locationPermission.isGranted) {
        val locationRequest =
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000L).setMinUpdateIntervalMillis(2000L).build()
        try {
            @Suppress("MissingPermission")
            fusedLocationClient.requestLocationUpdates(locationRequest, locationCallback, null)
            Logger.d { "Started location tracking" }
        } catch (e: SecurityException) {
            Logger.d { "Location permission not available: ${e.message}" }
            isLocationTrackingEnabled = false
        }

        val cleanup: () -> Unit = {
            fusedLocationClient.removeLocationUpdates(locationCallback)
            Logger.d { "Stopped location tracking" }
        }
        cleanup
    }

    // --- Node & waypoint data ---
    val allNodes by mapViewModel.nodesWithPosition.collectAsStateWithLifecycle(listOf())
    val waypoints by mapViewModel.waypoints.collectAsStateWithLifecycle(emptyMap())
    val displayableWaypoints = waypoints.values.mapNotNull { it.waypoint }
    val selectedWaypointId by mapViewModel.selectedWaypointId.collectAsStateWithLifecycle()

    // Keyed on the minute so the last-heard filter drops nodes as they age out on an idle map.
    val minuteTick = rememberMinuteTick()
    val ourNodeNum = ourNodeInfo?.num
    val filteredNodes =
        remember(allNodes, mapFilterState, ourNodeNum, minuteTick) {
            MapNodePolicy.visibleNodes(allNodes, mapFilterState, nowSeconds, ourNodeNum)
        }

    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    var mapSize by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(mode, cameraInitialization, isMapLoaded, filteredNodes, mapSize) {
        // The fit is sized to the map, so it waits for the first layout.
        if (mapSize == IntSize.Zero) return@LaunchedEffect
        if (
            mode is GoogleMapMode.Main &&
            cameraInitialization == CameraInitialization.FitNodes &&
            isMapLoaded &&
            filteredNodes.isNotEmpty()
        ) {
            val points = filteredNodes.map { it.position.toLatLng() }
            if (points.size == 1) {
                cameraPositionState.move(CameraUpdateFactory.newLatLngZoom(points.first(), 12f))
            } else {
                // Shared with the MapLibre map, which pads a degenerate box rather than handing the camera
                // something it cannot fit to.
                val bounds = MapBounds.aroundNodes(filteredNodes)?.toLatLngBounds() ?: return@LaunchedEffect
                cameraPositionState.frameInsideChrome(bounds, mapSize, density, layoutDirection)
            }
            mapViewModel.onInitialNodeBoundsApplied()
        }
    }

    val myNodeNum = mapViewModel.myNodeNum
    val nodeClusterItems =
        rememberNodeClusterItems(
            nodes = if (mode is GoogleMapMode.Main) filteredNodes else emptyList(),
            myNodeNum = myNodeNum,
        )
    val isConnected by mapViewModel.isConnected.collectAsStateWithLifecycle()
    val theme by mapViewModel.theme.collectAsStateWithLifecycle()
    val dark =
        when (theme) {
            AppCompatDelegate.MODE_NIGHT_YES -> true
            AppCompatDelegate.MODE_NIGHT_NO -> false
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM -> isSystemInDarkTheme()
            else -> isSystemInDarkTheme()
        }
    val mapColorScheme = if (dark) ComposeMapColorScheme.DARK else ComposeMapColorScheme.LIGHT

    // --- Mode-specific data ---
    // Node track: apply time filter, and drop reports with no fix so toLatLng never draws them at 0,0
    val sortedTrackPositions =
        if (mode is GoogleMapMode.NodeTrack) {
            val lastHeardTrackFilter = mapFilterState.lastHeardTrackFilter
            remember(mode.positions, lastHeardTrackFilter) {
                mode.positions
                    .filter { it.hasFix() && lastHeardTrackFilter.includes(it.time, nowSeconds) }
                    .sortedBy { it.time }
            }
        } else {
            emptyList()
        }

    // Traceroute: resolve node selection + polylines. Collected unconditionally per Compose rules
    // (composable calls cannot be conditional), but only consumed in Traceroute mode. Uses all
    // nodes, not just those with positions, so getNodeOrFallback can resolve metadata for hops
    // whose positions come from snapshots.
    val allNodesForTraceroute by mapViewModel.nodes.collectAsStateWithLifecycle(listOf())
    val tracerouteSelection =
        if (mode is GoogleMapMode.Traceroute) {
            remember(mode.overlay, mode.nodePositions, allNodesForTraceroute) {
                mapViewModel.tracerouteNodeSelection(
                    tracerouteOverlay = mode.overlay,
                    tracerouteNodePositions = mode.nodePositions,
                    nodes = allNodesForTraceroute,
                )
            }
        } else {
            null
        }
    val tracerouteDisplayNodes = tracerouteSelection?.nodesForMarkers ?: emptyList()

    if (mode is GoogleMapMode.Traceroute) {
        LaunchedEffect(mode.overlay, tracerouteDisplayNodes) {
            if (mode.overlay != null) {
                mode.onMappableCountChanged(tracerouteDisplayNodes.size, mode.overlay.relatedNodeNums.size)
            }
        }
    }

    val tracerouteForwardPoints: List<LatLng> =
        if (mode is GoogleMapMode.Traceroute && tracerouteSelection != null) {
            val nodeLookup = tracerouteSelection.nodeLookup
            remember(mode.overlay, nodeLookup) {
                mode.overlay?.forwardRoute?.mapNotNull { nodeLookup[it]?.position?.toLatLng() } ?: emptyList()
            }
        } else {
            emptyList()
        }
    val tracerouteReturnPoints: List<LatLng> =
        if (mode is GoogleMapMode.Traceroute && tracerouteSelection != null) {
            val nodeLookup = tracerouteSelection.nodeLookup
            remember(mode.overlay, nodeLookup) {
                mode.overlay?.returnRoute?.mapNotNull { nodeLookup[it]?.position?.toLatLng() } ?: emptyList()
            }
        } else {
            emptyList()
        }
    val tracerouteHeadingReferencePoints =
        remember(tracerouteForwardPoints, tracerouteReturnPoints) {
            when {
                tracerouteForwardPoints.size >= 2 -> tracerouteForwardPoints
                tracerouteReturnPoints.size >= 2 -> tracerouteReturnPoints
                else -> emptyList()
            }
        }
    val tracerouteForwardOffsetPoints =
        remember(tracerouteForwardPoints, tracerouteHeadingReferencePoints) {
            offsetPolyline(tracerouteForwardPoints, TRACEROUTE_OFFSET_METERS, tracerouteHeadingReferencePoints, 1.0)
        }
    val tracerouteReturnOffsetPoints =
        remember(tracerouteReturnPoints, tracerouteHeadingReferencePoints) {
            offsetPolyline(tracerouteReturnPoints, TRACEROUTE_OFFSET_METERS, tracerouteHeadingReferencePoints, -1.0)
        }

    // Auto-centering for NodeTrack / Traceroute modes
    var hasCentered by remember(mode) { mutableStateOf(false) }

    if (mode is GoogleMapMode.NodeTrack) {
        LaunchedEffect(sortedTrackPositions, hasCentered) {
            if (hasCentered || sortedTrackPositions.isEmpty()) return@LaunchedEffect
            val points = sortedTrackPositions.map { it.toLatLng() }
            // False for a user gesture interrupting animate() too: that cancels the animation, not this effect.
            hasCentered =
                cameraPositionState.animateOrLog("centering track map") {
                    if (points.size == 1) {
                        CameraUpdateFactory.newLatLngZoom(points.first(), max(cameraPositionState.position.zoom, 12f))
                    } else {
                        val bounds = LatLngBounds.builder()
                        points.forEach { bounds.include(it) }
                        CameraUpdateFactory.newLatLngBounds(bounds.build(), 80)
                    }
                }
        }

        // Animate to selected position marker when card is tapped in the list
        LaunchedEffect(mode.selectedPositionTime) {
            val selectedTime = mode.selectedPositionTime ?: return@LaunchedEffect
            val selectedPos = sortedTrackPositions.find { it.time == selectedTime } ?: return@LaunchedEffect
            cameraPositionState.animateOrLog("animating to selected position") {
                CameraUpdateFactory.newLatLng(selectedPos.toLatLng())
            }
        }
    }

    if (mode is GoogleMapMode.Traceroute) {
        LaunchedEffect(mode.overlay, tracerouteForwardPoints, tracerouteReturnPoints) {
            if (mode.overlay == null || hasCentered) return@LaunchedEffect
            val allPoints = (tracerouteForwardPoints + tracerouteReturnPoints).distinct()
            if (allPoints.isNotEmpty()) {
                hasCentered =
                    cameraPositionState.animateOrLog("centering traceroute overlay") {
                        if (allPoints.size == 1) {
                            CameraUpdateFactory.newLatLngZoom(
                                allPoints.first(),
                                max(cameraPositionState.position.zoom, 12f),
                            )
                        } else {
                            val bounds = LatLngBounds.builder()
                            allPoints.forEach { bounds.include(it) }
                            CameraUpdateFactory.newLatLngBounds(bounds.build(), TRACEROUTE_BOUNDS_PADDING_PX)
                        }
                    }
            }
        }
    }

    // --- Tile & layers state ---
    var showLayersBottomSheet by remember { mutableStateOf(false) }
    // Non-null while the Site Planner estimate dialog/runner is open, retaining its node-location source.
    var sitePlannerLaunch by remember { mutableStateOf<SitePlannerLaunch?>(null) }

    val onAddLayerClicked = {
        val intent =
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                // Providers may assign generic MIME types to valid map files; validate the extension after selection.
                type = "*/*"
            }
        filePickerLauncher.launch(intent)
    }
    val onRemoveLayer = { layerId: String -> mapViewModel.removeMapLayer(layerId) }
    val onToggleVisibility = { layerId: String -> mapViewModel.toggleLayerVisibility(layerId) }

    val effectiveGoogleMapType = if (currentRasterBasemap != null) MapType.NONE else selectedGoogleMapType

    var showClusterItemsDialog by remember { mutableStateOf<List<NodeClusterItem>?>(null) }

    KeepScreenOn(isLocationTrackingEnabled && locationPermission.isGranted)

    // --- Main UI ---
    val isMainMode = mode is GoogleMapMode.Main

    val dpadControl = rememberMapDpadControl(cameraPositionState)
    Box(modifier = modifier.then(dpadControl.map)) {
        GoogleMap(
            mapColorScheme = mapColorScheme,
            modifier = Modifier.fillMaxSize().onSizeChanged { mapSize = it },
            cameraPositionState = cameraPositionState,
            uiSettings =
            MapUiSettings(
                // On a TV the native zoom buttons would steal D-pad focus from the map's own pan mode.
                zoomControlsEnabled = !LocalTvMode.current,
                mapToolbarEnabled = isMainMode,
                compassEnabled = false,
                myLocationButtonEnabled = false,
                rotationGesturesEnabled = true,
                scrollGesturesEnabled = true,
                tiltGesturesEnabled = isMainMode,
                zoomGesturesEnabled = true,
            ),
            properties =
            MapProperties(
                mapType = effectiveGoogleMapType,
                isMyLocationEnabled = isLocationTrackingEnabled && locationPermission.isGranted,
            ),
            onMapLoaded = {
                isMapLoaded = true
                // The store-screenshot capture waits for this tag instead of a fixed delay.
                Logger.withTag("MapDrawn").d { "tiles drawn" }
            },
            onMapClick = { latLng ->
                if (isMainMode && boxAuthoringDraft != null) {
                    val first = boxAuthoringFirstCorner
                    if (first == null) {
                        boxAuthoringFirstCorner = latLng
                    } else if (
                        abs(latLng.latitude - first.latitude) >= BOX_AUTHORING_MIN_CORNER_DELTA &&
                        abs(latLng.longitude - first.longitude) >= BOX_AUTHORING_MIN_CORNER_DELTA
                    ) {
                        // Only commit when the two corners are meaningfully distinct; a near-identical second tap
                        // would yield a zero-area box, so ignore it and keep waiting for a valid second corner.
                        boxAuthoringSecondCorner = latLng
                        val box = boundingBoxFromCorners(first, latLng)
                        editingWaypoint = boxAuthoringDraft?.newBuilder()?.also { wb -> wb.bounding_box = box }?.build()
                        boxAuthoringDraft = null
                        boxAuthoringFirstCorner = null
                        boxAuthoringSecondCorner = null
                    }
                }
            },
            onMapLongClick = { latLng ->
                if (isMainMode && isConnected && boxAuthoringDraft == null) {
                    editingWaypoint =
                        Waypoint.Builder()
                            .also { wb ->
                                wb.latitude_i = (latLng.latitude / DEG_D).toInt()
                                wb.longitude_i = (latLng.longitude / DEG_D).toInt()
                            }
                            .build()
                }
            },
        ) {
            // The raster basemap, when one is selected instead of a Google map type (all modes).
            key(currentRasterBasemap) {
                currentRasterBasemap?.let { basemap ->
                    mapViewModel.getTileProvider(basemap)?.let { tileProvider ->
                        TileOverlay(tileProvider = tileProvider, fadeIn = true, transparency = 0f, zIndex = -1f)
                    }
                }
            }

            // The downloaded region (if any) covering what's on screen — shared by the offline vector overlay and
            // offline terrain below, each gated by its own toggle rather than each other's.
            val visibleBounds = cameraPositionState.projection?.visibleRegion?.latLngBounds
            val coveringRegion = visibleBounds?.let { mapViewModel.offlineRegionCovering(it) }

            // The offline vector overlay, drawn only while the user has switched it on and a downloaded region
            // actually covers what's on screen — see MapViewModel.offlineOverlayEnabled/offlineRegionCovering.
            if (offlineOverlayEnabled) {
                coveringRegion?.let { region ->
                    OfflineVectorOverlay(
                        region = region,
                        archiveFile = mapViewModel.offlineRegionArchiveFile(region.id),
                        cameraPositionState = cameraPositionState,
                        showLabels = !mapNetworkAvailable,
                        dark = dark,
                    )
                }
            }

            // Offline terrain (hillshade + contours) — independent of the vector overlay's own toggle, gated only
            // by its own two switches and whether the covering region actually has terrain downloaded. See
            // MapViewModel.terrainHillshadeEnabled/terrainContoursEnabled and OfflineRegionManagerSection.
            if (coveringRegion?.hasTerrain == true) {
                if (terrainHillshadeEnabled) {
                    key(coveringRegion.id) {
                        val hillshadeProvider =
                            remember(coveringRegion.id, terrainShadeValleysEnabled) {
                                HillshadeTileProvider(
                                    mapViewModel.terrainStoreForRegion(coveringRegion.id),
                                    terrainShadeValleysEnabled,
                                )
                            }
                        TileOverlay(
                            tileProvider = hillshadeProvider,
                            fadeIn = true,
                            transparency = 0f,
                            zIndex = TERRAIN_HILLSHADE_Z_INDEX,
                        )
                    }
                }
                if (terrainContoursEnabled) {
                    ContourOverlay(
                        region = coveringRegion,
                        store = mapViewModel.terrainStoreForRegion(coveringRegion.id),
                        cameraPositionState = cameraPositionState,
                        metric = displayUnits == MeasurementSystem.METRIC,
                    )
                }
            }

            // Overlays composite over whichever basemap is in use, and stay below the mesh drawn above them.
            mapViewModel.availableOverlays
                .filter { it.id in enabledOverlayIds }
                .forEach { overlay ->
                    key(overlay.id) {
                        val provider = remember(overlay.id) { mapViewModel.createTileProvider(overlay.spec) }
                        TileOverlay(
                            tileProvider = provider,
                            fadeIn = true,
                            transparency = 1f - layerOpacity.opacityOf(overlay.id),
                            zIndex = OVERLAY_Z_INDEX,
                        )
                    }
                }

            // The two-tap flow commits on the second tap, so there is no both-corners-uncommitted state to draw a
            // rectangle preview from; instead mark the first tapped corner so the user sees it registered.
            boxAuthoringFirstCorner?.let { first ->
                val cornerState = rememberUpdatedMarkerState(position = first)
                MarkerComposable(state = cornerState, zIndex = 5f) {
                    Box(
                        modifier =
                        Modifier.size(16.dp)
                            .background(GEOFENCE_OVERLAY_COLOR, CircleShape)
                            .border(2.dp, Color.White, CircleShape),
                    )
                }
            }

            if (mode is GoogleMapMode.Main) {
                SignalSurveyPolygons(
                    surveyCells,
                    surveyColors,
                    survey::selectCell,
                    clickable = boxAuthoringDraft == null,
                )
                SignalSurveyHeatmap(surveyHeatPoints, surveyColors)
                SignalSurveyLinkLines(surveyLinks.links, surveyColors)
            }

            when (mode) {
                is GoogleMapMode.Main ->
                    MainMapContent(
                        nodeClusterItems = nodeClusterItems,
                        mapFilterState = mapFilterState,
                        navigateToNodeDetails = navigateToNodeDetails,
                        displayableWaypoints = displayableWaypoints,
                        myNodeNum = myNodeNum,
                        onEditWaypointRequest = { editingWaypoint = it },
                        onDeleteWaypointRequest = { deletingWaypoint = it },
                        onShowGeofenceInfo = { geofenceInfoWaypoint = it },
                        selectedWaypointId = selectedWaypointId,
                        mapLayers = mapLayers,
                        layerOpacity = layerOpacity,
                        mapViewModel = mapViewModel,
                        cameraPositionState = cameraPositionState,
                        coroutineScope = coroutineScope,
                        onShowClusterItemsDialog = { showClusterItemsDialog = it },
                    )

                is GoogleMapMode.NodeTrack -> {
                    if (mode.focusedNode != null && sortedTrackPositions.isNotEmpty()) {
                        NodeTrackOverlay(
                            focusedNode = mode.focusedNode,
                            sortedPositions = sortedTrackPositions,
                            displayUnits = displayUnits,
                            myNodeNum = myNodeNum,
                            selectedPositionTime = mode.selectedPositionTime,
                            onPositionSelect = mode.onPositionSelected,
                        )
                    }
                }

                is GoogleMapMode.Traceroute ->
                    TracerouteMapContent(
                        forwardOffsetPoints = tracerouteForwardOffsetPoints,
                        returnOffsetPoints = tracerouteReturnOffsetPoints,
                        forwardPointCount = tracerouteForwardPoints.size,
                        returnPointCount = tracerouteReturnPoints.size,
                        displayNodes = tracerouteDisplayNodes,
                    )
            }
        }

        OfflineStatusBanner(
            visible = !mapNetworkAvailable,
            modifier = Modifier.align(Alignment.TopStart).padding(top = 8.dp, start = 8.dp),
        )

        // Scale bar
        ScaleBar(
            cameraPositionState = cameraPositionState,
            modifier = Modifier.align(Alignment.BottomStart).padding(bottom = if (isMainMode) 48.dp else 16.dp),
        )

        // Waypoint edit dialog (Main mode only)
        if (isMainMode) {
            editingWaypoint?.let { waypointToEdit ->
                EditWaypointDialog(
                    waypoint = waypointToEdit,
                    displayUnits = displayUnits,
                    myNodeNum = myNodeNum,
                    onSend = { updatedWp ->
                        var finalWp = updatedWp
                        if (updatedWp.id == 0) {
                            finalWp =
                                finalWp.newBuilder().also { wb -> wb.id = mapViewModel.generatePacketId() }.build()
                        }
                        finalWp =
                            finalWp.newBuilder().also { wb -> wb.icon = finalWp.icon.waypointIconOrDefault() }.build()
                        mapViewModel.sendWaypoint(finalWp)
                        editingWaypoint = null
                    },
                    onDelete = { wpToDelete ->
                        // Broadcast the removal (expire=1) only for waypoints we're allowed to modify mesh-wide
                        // (unlocked, or locked to us); otherwise just drop our local copy below.
                        if (wpToDelete.isModifiableBy(myNodeNum) && isConnected && wpToDelete.id != 0) {
                            mapViewModel.sendWaypoint(wpToDelete.newBuilder().also { wb -> wb.expire = 1 }.build())
                        }
                        mapViewModel.deleteWaypoint(wpToDelete.id)
                        editingWaypoint = null
                    },
                    onDismissRequest = { editingWaypoint = null },
                    onBeginBoxAuthoring = { draft ->
                        boxAuthoringDraft = draft
                        boxAuthoringFirstCorner = null
                        boxAuthoringSecondCorner = null
                        editingWaypoint = null
                    },
                )
            }

            deletingWaypoint?.let { waypoint ->
                DeleteWaypointDialog(
                    canDeleteForEveryone = waypoint.isModifiableBy(myNodeNum) && isConnected && waypoint.id != 0,
                    onDeleteForMe = {
                        Logger.d { "User deleted waypoint ${waypoint.id} for me" }
                        mapViewModel.deleteWaypoint(waypoint.id)
                        deletingWaypoint = null
                    },
                    onDeleteForEveryone = {
                        Logger.d { "User deleted waypoint ${waypoint.id} for everyone" }
                        mapViewModel.sendWaypoint(waypoint.newBuilder().also { wb -> wb.expire = 1 }.build())
                        mapViewModel.deleteWaypoint(waypoint.id)
                        deletingWaypoint = null
                    },
                    onDismissRequest = { deletingWaypoint = null },
                )
            }

            geofenceInfoWaypoint?.let { waypoint ->
                val optIns by mapViewModel.geofenceAlertOptIns.collectAsStateWithLifecycle()
                WaypointInfoDialog(
                    waypoint = waypoint,
                    displayUnits = displayUnits,
                    alertsEnabled = waypoint.id in optIns,
                    onToggleAlerts = { mapViewModel.setGeofenceAlertOptIn(waypoint.id, it) },
                    onDismissRequest = { geofenceInfoWaypoint = null },
                    // Unlocked foreign geofences can still be edited/re-broadcast (only while connected, since editing
                    // means re-sending); locked ones stay read-only.
                    onEdit =
                    if (!waypoint.isLocked && isConnected) {
                        {
                            geofenceInfoWaypoint = null
                            editingWaypoint = waypoint
                        }
                    } else {
                        null
                    },
                    // Dropping our local copy needs no mesh permission, so it's offered even when locked to its
                    // creator.
                    onDeleteForMe = {
                        Logger.d { "User deleted waypoint ${waypoint.id} for me" }
                        mapViewModel.deleteWaypoint(waypoint.id)
                        geofenceInfoWaypoint = null
                    },
                )
            }
        }

        // Box-authoring affordance: instruct the user to tap two corners, with a cancel that re-opens the editor.
        boxAuthoringDraft?.let { draft ->
            Card(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp).padding(horizontal = 16.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.geofence_box_author_hint),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(
                        onClick = {
                            boxAuthoringDraft = null
                            boxAuthoringFirstCorner = null
                            boxAuthoringSecondCorner = null
                            editingWaypoint = draft
                        },
                    ) {
                        Text(stringResource(Res.string.cancel))
                    }
                    // Single operable control: commits the currently-visible map bounds as the box, so the box can be
                    // authored without the two precise corner taps (keyboard/screen-reader accessible path).
                    Button(
                        onClick = {
                            val bounds = cameraPositionState.projection?.visibleRegion?.latLngBounds
                            if (bounds != null) {
                                val box = boundingBoxFromCorners(bounds.southwest, bounds.northeast)
                                editingWaypoint =
                                    boxAuthoringDraft?.newBuilder()?.also { wb -> wb.bounding_box = box }?.build()
                                boxAuthoringDraft = null
                                boxAuthoringFirstCorner = null
                                boxAuthoringSecondCorner = null
                            }
                        },
                    ) {
                        Text(stringResource(Res.string.geofence_box_use_view))
                    }
                }
            }
        }

        // Controls overlay
        val visibleNetworkLayers = mapLayers.filter { it.isNetwork && it.isVisible }
        val showRefresh = visibleNetworkLayers.isNotEmpty()
        val isRefreshingLayers = visibleNetworkLayers.any { it.isRefreshing }

        // Tile credit. OpenStreetMap's and Esri's tile policies both require it, and unlike MapLibre — which has an
        // attribution ornament of its own — the Google map has nowhere to put it but here.
        //
        // The offline vector layer's own credit is folded in here too, not left to the archive's metadata table
        // alone: an on-disk-only attribution is invisible to anyone who never opens the offline-region manager
        // sheet, which is exactly the gap this mirrors from the sibling iOS app's own terrain layer. The offline
        // terrain layer's own credit (Mapterhorn) is folded in the same way, whenever hillshade or contours are
        // actually rendering, or a coverage estimate built from that terrain is shown.
        val attributionCoveringRegion =
            cameraPositionState.projection?.visibleRegion?.latLngBounds?.let { mapViewModel.offlineRegionCovering(it) }
        val offlineRegionActive = offlineOverlayEnabled && attributionCoveringRegion != null
        val terrainDrawn =
            attributionCoveringRegion?.hasTerrain == true && (terrainHillshadeEnabled || terrainContoursEnabled)
        val coverageShown = mapLayers.any { it.layerType == LayerType.COVERAGE && it.isVisible }
        val terrainActive = terrainDrawn || coverageShown
        val attributionText =
            remember(currentRasterBasemap, enabledOverlayIds, offlineRegionActive, terrainActive) {
                val baseAttribution =
                    mapAttributionText(
                        basemap = (currentRasterBasemap as? RasterBasemap.Remote)?.spec,
                        overlays = mapViewModel.availableOverlays.filter { it.id in enabledOverlayIds }.map { it.spec },
                    )
                buildList {
                    if (baseAttribution.isNotEmpty()) add(baseAttribution)
                    if (offlineRegionActive) add(OfflineRegionExtractor.ATTRIBUTION)
                    if (terrainActive) add(MapterhornEndpoints.ATTRIBUTION)
                }
                    .joinToString(" · ")
            }
        if (attributionText.isNotEmpty()) {
            Text(
                text = attributionText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier =
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = ATTRIBUTION_BOTTOM_PADDING)
                    .background(
                        MaterialTheme.colorScheme.surface.copy(alpha = ATTRIBUTION_SCRIM_ALPHA),
                        MaterialTheme.shapes.extraSmall,
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }

        if (mode is GoogleMapMode.Main) SignalSurveyCellInfo(modifier = Modifier.align(Alignment.BottomStart))

        MapControlsOverlay(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp).then(dpadControl.overlay),
            onToggleFilterMenu = { mapFilterMenuExpanded = true },
            filtersActive = mode !is GoogleMapMode.NodeTrack && mapFilterState.isNarrowing,
            filterDropdownContent = {
                if (mode is GoogleMapMode.NodeTrack) {
                    NodeTrackFilterMenu(
                        expanded = mapFilterMenuExpanded,
                        onDismissRequest = { mapFilterMenuExpanded = false },
                        selected = mapFilterState.lastHeardTrackFilter,
                        onSelect = mapViewModel::setLastHeardTrackFilter,
                    )
                } else if (mapFilterMenuExpanded) {
                    MapFilterSheet(
                        onDismissRequest = { mapFilterMenuExpanded = false },
                        filterState = mapFilterState,
                        actions = mapViewModel.mapFilterActions(),
                    )
                }
            },
            mapTypeContent = {
                Box {
                    MapButton(
                        icon = MeshtasticIcons.Map,
                        contentDescription = stringResource(Res.string.map_tile_source),
                        onClick = { mapTypeMenuExpanded = true },
                    )
                    MapTypeDropdown(
                        expanded = mapTypeMenuExpanded,
                        onDismissRequest = { mapTypeMenuExpanded = false },
                        mapViewModel = mapViewModel,
                        onManageCustomTileProvidersClick = {
                            mapTypeMenuExpanded = false
                            showCustomTileManagerSheet = true
                        },
                    )
                }
            },
            layersContent = {
                MapButton(
                    icon = MeshtasticIcons.Layers,
                    contentDescription = stringResource(Res.string.manage_map_layers),
                    onClick = { showLayersBottomSheet = true },
                )
                // The mesh's terrain as a table on a real surface, through ARCore: the main map only.
                val openDeskTable = LocalOpenDeskTable.current
                if (mode is GoogleMapMode.Main && openDeskTable != null) {
                    MapButton(
                        icon = MeshtasticIcons.ViewInAr,
                        contentDescription = stringResource(Res.string.xr_terrain_on_desk),
                        onClick = openDeskTable,
                    )
                }
            },
            // Hands params to the hosted Site Planner and imports the returned coverage.
            onSitePlannerClick = {
                sitePlannerLaunch =
                    SitePlannerLaunch(initialParams = ourNodeInfo.toSitePlannerParams(channelSet, ourNodeInfo))
            },
            isLocationTrackingEnabled = isLocationTrackingEnabled,
            onToggleLocationTracking = {
                when {
                    locationPermission.isGranted -> {
                        isLocationTrackingEnabled = !isLocationTrackingEnabled
                        if (!isLocationTrackingEnabled) {
                            followPhoneBearing = false
                        }
                    }

                    // Permanently denied: the system won't prompt again, so send the user to settings to recover.
                    locationPermission.status == PermissionStatus.PERMANENTLY_DENIED ->
                        locationPermission.openAppSettings()

                    else -> {
                        triggerLocationToggleAfterPermission = true
                        locationPermission.request()
                    }
                }
            },
            bearing = cameraPositionState.position.bearing,
            onCompassClick = {
                if (isLocationTrackingEnabled) {
                    followPhoneBearing = !followPhoneBearing
                } else {
                    coroutineScope.launch {
                        cameraPositionState.animateOrLog("orienting map to north") {
                            val newCameraPosition =
                                CameraPosition.Builder(cameraPositionState.position).bearing(0f).build()
                            CameraUpdateFactory.newCameraPosition(newCameraPosition)
                        }
                    }
                }
            },
            followPhoneBearing = followPhoneBearing,
            showRefresh = showRefresh,
            isRefreshing = isRefreshingLayers,
            onRefresh = { mapViewModel.refreshAllVisibleNetworkLayers() },
        )
    }

    // --- Bottom sheets & dialogs ---
    if (showLayersBottomSheet) {
        ModalBottomSheet(
            onDismissRequest = {
                showLayersBottomSheet = false
                mapViewModel.clearOfflineDownloadState()
                mapViewModel.clearTerrainDownloadState()
            },
            sheetState =
            rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
        ) {
            // One scroll container for the whole sheet: the offline region list grows with every saved region, and
            // the layer toggles below it must stay reachable.
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                val offlineRegions by mapViewModel.offlineRegions.collectAsStateWithLifecycle()
                val offlineDownloadState by mapViewModel.offlineDownloadState.collectAsStateWithLifecycle()
                val terrainDownloadState by mapViewModel.terrainDownloadState.collectAsStateWithLifecycle()
                val terrainDownloadRegionId by mapViewModel.terrainDownloadRegionId.collectAsStateWithLifecycle()
                OfflineRegionManagerSection(
                    visibleBounds = cameraPositionState.projection?.visibleRegion?.latLngBounds,
                    currentZoom = cameraPositionState.position.zoom.toInt(),
                    regions = offlineRegions,
                    downloadState = offlineDownloadState,
                    offlineOverlayEnabled = offlineOverlayEnabled,
                    estimateTileCount = mapViewModel::estimateOfflineTileCount,
                    onDownload = mapViewModel::downloadOfflineRegion,
                    onDeleteRegion = mapViewModel::deleteOfflineRegion,
                    onToggleOfflineOverlay = mapViewModel::setOfflineOverlayEnabled,
                    terrainDownloadState = terrainDownloadState,
                    terrainDownloadRegionId = terrainDownloadRegionId,
                    terrainHillshadeEnabled = terrainHillshadeEnabled,
                    terrainContoursEnabled = terrainContoursEnabled,
                    terrainShadeValleysEnabled = terrainShadeValleysEnabled,
                    onDownloadTerrain = mapViewModel::downloadTerrainForRegion,
                    onToggleHillshade = mapViewModel::setTerrainHillshadeEnabled,
                    onToggleShadeValleys = mapViewModel::setTerrainShadeValleysEnabled,
                    onToggleContours = mapViewModel::setTerrainContoursEnabled,
                )
                HorizontalDivider()

                // The raster overlays sit above the imported-layer manager, matching where the MapLibre map puts them.
                RasterOverlayToggles(
                    available = mapViewModel.availableOverlays,
                    enabledIds = enabledOverlayIds,
                    onToggle = { mapViewModel.toggleOverlay(it) },
                    opacity = layerOpacity,
                    onOpacityChange = { key, value -> mapViewModel.setLayerOpacity(key, value) },
                )
                HorizontalDivider()
                CustomMapLayersSheet(
                    mapLayers = mapLayers,
                    onToggleVisibility = onToggleVisibility,
                    onRemoveLayer = onRemoveLayer,
                    onAddLayerClicked = onAddLayerClicked,
                    onRefreshLayer = { mapViewModel.refreshMapLayer(it) },
                    onAddNetworkLayer = { name, url -> mapViewModel.addNetworkMapLayer(name, url) },
                    opacity = layerOpacity,
                    onOpacityChange = { key, value -> mapViewModel.setLayerOpacity(key, value) },
                )
                HorizontalDivider()
                SignalSurveySection()
            }
        }
    }
    // Site Planner deep link from a node's detail screen — open the estimate dialog prefilled with that node.
    val sitePlannerRequest by mapViewModel.sitePlannerRequest.collectAsStateWithLifecycle()
    LaunchedEffect(sitePlannerRequest) {
        sitePlannerRequest?.let { node ->
            sitePlannerLaunch =
                SitePlannerLaunch(
                    initialParams = node.toSitePlannerParams(channelSet, ourNodeInfo),
                    selectedNode = node,
                )
            if (node.validPosition != null) {
                cameraPositionState.animateOrLog("centering on site planner node") {
                    CameraUpdateFactory.newLatLng(LatLng(node.latitude, node.longitude))
                }
            }
            mapViewModel.consumeSitePlannerRequest(node.num)
        }
    }
    sitePlannerLaunch?.let { launch ->
        // Phone GPS: only when permission is already granted; otherwise the field stays manual.
        val onRequestCurrentLocation: (suspend () -> Pair<Double, Double>?)? =
            if (locationPermission.isGranted) {
                { fusedLocationClient.awaitLastLocation()?.let { it.latitude to it.longitude } }
            } else {
                null
            }
        // Route launches retain the selected node; manual map launches continue following our connected node.
        val onUseNodeLocation: (() -> Pair<Double, Double>)? =
            launch.nodeLocation(ourNodeInfo)?.let { location -> { location } }
        val offlineRegions by mapViewModel.offlineRegions.collectAsStateWithLifecycle()
        val offlineTerrain =
            remember(offlineRegions) {
                offlineRegions
                    .filter { it.hasTerrain }
                    .map { region ->
                        RegionTerrain(
                            store = mapViewModel.terrainStoreForRegion(region.id),
                            bounds = GeoBounds(region.southLat, region.westLon, region.northLat, region.eastLon),
                        )
                    }
            }
        SitePlannerHost(
            initialParams = launch.initialParams,
            estimate = rememberCoverageEstimate(offlineTerrain),
            onDismiss = { sitePlannerLaunch = null },
            onImport = { name, geoJson, latitude, longitude ->
                mapViewModel.addGeoJsonLayer(name, geoJson)
                // Recenter on the estimate's transmitter so the freshly-imported coverage is on-screen.
                coroutineScope.launch {
                    cameraPositionState.animateOrLog("centering on estimate") {
                        CameraUpdateFactory.newLatLng(LatLng(latitude, longitude))
                    }
                }
            },
            onRequestCurrentLocation = onRequestCurrentLocation,
            onUseNodeLocation = onUseNodeLocation,
            onUseMapCenter = { cameraPositionState.position.target.let { it.latitude to it.longitude } },
        )
    }
    showClusterItemsDialog?.let { items ->
        val unknownText = stringResource(Res.string.unknown)
        val nowText = stringResource(Res.string.now)
        ClusterMembersDialog(
            members =
            items
                .flatMap { it.stackMembers.ifEmpty { listOf(it) } }
                .map {
                    ClusterMemberEntry(
                        nodeNum = it.node.num,
                        title = "${it.nodeTitle} ${formatAgo(it.node.position.time, unknownText, nowText)}",
                        subtitle = it.nodeSnippet,
                        node = it.node,
                    )
                },
            onMemberClick = { nodeNum ->
                navigateToNodeDetails(nodeNum)
                showClusterItemsDialog = null
            },
            onDismissRequest = { showClusterItemsDialog = null },
        )
    }
    if (showCustomTileManagerSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCustomTileManagerSheet = false },
            sheetState =
            rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
        ) {
            CustomTileProviderManagerSheet(mapViewModel = mapViewModel)
        }
    }
}

@Composable
private fun rememberMinuteTick(): Long {
    val ticks = remember { minuteTicks() }
    return ticks.collectAsStateWithLifecycle(initialValue = nowSeconds / TimeConstants.SECONDS_PER_MINUTE).value
}

internal fun minuteTicks(now: () -> Long = { nowSeconds }): Flow<Long> = flow {
    while (true) {
        val currentSeconds = now()
        emit(currentSeconds / TimeConstants.SECONDS_PER_MINUTE)
        val secondsUntilNextMinute =
            TimeConstants.SECONDS_PER_MINUTE - currentSeconds.mod(TimeConstants.SECONDS_PER_MINUTE)
        delay(secondsUntilNextMinute * TimeConstants.MS_PER_SEC)
    }
}

/**
 * Materializes the native clustering model used by the Google map.
 *
 * Camera state invalidates [MapView] on every movement frame, and its filters produce a new-but-equal [List] each time.
 * Using that structural value as a key avoids rebuilding every [NodeClusterItem] (and its strings/[LatLng]) for
 * camera-only changes. Items carry nothing clock-derived, so the clusterer re-renders a marker only when its node
 * changes; relative times are formatted where they are shown.
 */
@Composable
internal fun rememberNodeClusterItems(nodes: List<Node>, myNodeNum: Int?): List<NodeClusterItem> =
    remember(nodes, myNodeNum) {
        fun itemFor(node: Node): NodeClusterItem {
            val latLng = LatLng((node.position.latitude_i ?: 0) * DEG_D, (node.position.longitude_i ?: 0) * DEG_D)
            return NodeClusterItem(
                node = node,
                nodePosition = latLng,
                nodeTitle = node.user.short_name,
                nodeSnippet = node.effectiveLongName,
                myNodeNum = myNodeNum,
            )
        }
        stackCoincident(nodes, myNodeNum).map { stack ->
            val members = if (stack.count > 1) stack.members.map(::itemFor) else emptyList()
            itemFor(stack.top).copy(stackMembers = members)
        }
    }

// region --- Main Map Content ---

@Suppress("LongParameterList")
@OptIn(MapsComposeExperimentalApi::class)
@Composable
private fun MainMapContent(
    nodeClusterItems: List<NodeClusterItem>,
    mapFilterState: MapFilterState,
    navigateToNodeDetails: (Int) -> Unit,
    displayableWaypoints: List<Waypoint>,
    myNodeNum: Int?,
    onEditWaypointRequest: (Waypoint) -> Unit,
    onDeleteWaypointRequest: (Waypoint) -> Unit,
    onShowGeofenceInfo: (Waypoint) -> Unit,
    selectedWaypointId: Int?,
    mapLayers: List<MapLayerItem>,
    layerOpacity: Map<String, Float>,
    mapViewModel: MapViewModel,
    cameraPositionState: CameraPositionState,
    coroutineScope: CoroutineScope,
    onShowClusterItemsDialog: (List<NodeClusterItem>?) -> Unit,
) {
    val clusterFitPaddingPx = with(LocalDensity.current) { CLUSTER_FIT_PADDING.roundToPx() }
    NodeClusterMarkers(
        nodeClusterItems = nodeClusterItems,
        mapFilterState = mapFilterState,
        navigateToNodeDetails = navigateToNodeDetails,
        onStackClick = { onShowClusterItemsDialog(it) },
        onClusterClick = { cluster ->
            val items = cluster.items.toList()
            val allSameLocation = items.size > 1 && items.all { it.position == items.first().position }
            if (allSameLocation) {
                onShowClusterItemsDialog(items)
            } else {
                val bounds = LatLngBounds.builder()
                cluster.items.forEach { bounds.include(it.position) }
                // Fit the members, as the Apple map does, rather than step one zoom level and leave a tight cluster
                // needing several taps to break.
                val fitted = bounds.build().atLeastSpan(CLUSTER_FIT_MIN_SPAN_METERS)
                coroutineScope.launch {
                    cameraPositionState.animateOrLog("fitting cluster") {
                        CameraUpdateFactory.newLatLngBounds(fitted, clusterFitPaddingPx)
                    }
                }
                Logger.d { "Cluster clicked! $cluster" }
            }
            true
        },
    )

    WaypointMarkers(
        displayableWaypoints = displayableWaypoints,
        mapFilterState = mapFilterState,
        myNodeNum = myNodeNum ?: 0,
        onEditWaypointRequest = onEditWaypointRequest,
        onDeleteWaypointRequest = onDeleteWaypointRequest,
        isMyWaypoint = mapViewModel::isMyWaypoint,
        onShowGeofenceInfo = onShowGeofenceInfo,
        selectedWaypointId = selectedWaypointId,
    )

    if (mapFilterState.showWaypoints) {
        displayableWaypoints.forEach { waypoint -> WaypointGeofenceOverlay(waypoint) }
    }

    mapLayers.forEach { layerItem ->
        val opacity = layerItem.uri?.let { layerOpacity.opacityOf(it) } ?: 1f
        key(layerItem.id) { MapLayerOverlay(layerItem, opacity, mapViewModel) }
    }
}

/**
 * Draws this waypoint's geofence region: a [Circle] for a radius geofence and/or a [Polygon] for a bounding box. Uses
 * the shared [toGeofence] decoder so the coordinate math stays in one place. Renders nothing when no region is set.
 */
@Composable
private fun WaypointGeofenceOverlay(waypoint: Waypoint) {
    val geofence = waypoint.toGeofence() ?: return
    geofence.circle?.let { circle ->
        Circle(
            center = LatLng(circle.centerLat, circle.centerLon),
            radius = circle.radiusMeters.toDouble(),
            strokeColor = GEOFENCE_OVERLAY_COLOR,
            fillColor = GEOFENCE_OVERLAY_COLOR.copy(alpha = GEOFENCE_FILL_ALPHA),
            strokeWidth = GEOFENCE_STROKE_WIDTH,
        )
    }
    geofence.box?.let { box ->
        Polygon(
            points =
            listOf(
                LatLng(box.south, box.west),
                LatLng(box.north, box.west),
                LatLng(box.north, box.east),
                LatLng(box.south, box.east),
            ),
            strokeColor = GEOFENCE_OVERLAY_COLOR,
            fillColor = GEOFENCE_OVERLAY_COLOR.copy(alpha = GEOFENCE_FILL_ALPHA),
            strokeWidth = GEOFENCE_STROKE_WIDTH,
        )
    }
}

// endregion

// region --- Node Track Overlay ---

/**
 * Renders the position track polyline and markers inside a [GoogleMap] content scope. Consecutive fixes within
 * [TRACK_STOP_RADIUS_METERS] of each other draw as one point, the newest fix of their run. Markers fade from faint
 * (oldest) to opaque (newest). The newest point shows the node's [NodeChip]; older points show a ring with an
 * info-window on tap. Beyond the newest [MAX_TRACK_MARKERS] points the track is drawn by the line alone.
 *
 * When [selectedPositionTime] falls within a point's run, that marker is highlighted with the primary color and
 * elevated z-index. Tapping a marker invokes [onPositionSelect] with its fix's time for list synchronization.
 */
@OptIn(MapsComposeExperimentalApi::class)
@Composable
@Suppress("LongMethod")
private fun NodeTrackOverlay(
    focusedNode: Node,
    sortedPositions: List<Position>,
    displayUnits: MeasurementSystem,
    myNodeNum: Int?,
    selectedPositionTime: Int? = null,
    onPositionSelect: ((Int) -> Unit)? = null,
) {
    val isHighPriority = focusedNode.num == myNodeNum || focusedNode.isFavorite
    val activeNodeZIndex = if (isHighPriority) 5f else 4f
    val trackColor = Color(focusedNode.colors.second)
    val selectedColor = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current.density

    // Every point shares one of a few prebuilt icons. A composable rendered to a bitmap per point runs on the main
    // thread, and a track holds up to DEFAULT_MAX_LOGS points.
    val pointIcons =
        remember(trackColor, density) {
            List(TRACK_FADE_LEVELS) { level ->
                trackPointIcon(trackColor.copy(alpha = trackFadeLevelAlpha(level)), TRACK_POINT_SIZE_DP, density)
            }
        }
    val selectedIcon =
        remember(selectedColor, density) { trackPointIcon(selectedColor, SELECTED_TRACK_POINT_SIZE_DP, density) }
    val pointTitle = stringResource(Res.string.position)
    val pointDescription = stringResource(Res.string.track_point)
    val runs = remember(sortedPositions) { mergeStationaryRuns(sortedPositions) }
    val recency = remember(runs) { trackRecency(runs.map { it.position.time.toLong() }) }
    // Every marker is added on the main thread, so only the newest points and the selected one get one.
    val firstMarkerIndex = (runs.size - MAX_TRACK_MARKERS).coerceAtLeast(0)

    runs.forEachIndexed { index, run ->
        val position = run.position
        val isSelected = selectedPositionTime?.let(run::covers) == true
        if (index < firstMarkerIndex && !isSelected) return@forEachIndexed
        // Keyed on the run's start: its newest fix changes while the node stays put.
        key(run.firstTime) {
            val markerState = rememberUpdatedMarkerState(position = position.toLatLng())

            if (index == runs.lastIndex) {
                MarkerComposable(
                    state = markerState,
                    zIndex = activeNodeZIndex,
                    alpha = if (isHighPriority) 1.0f else 0.9f,
                    onClick = {
                        onPositionSelect?.invoke(position.time)
                        false // Allow default info window behavior
                    },
                ) {
                    NodeChip(node = focusedNode)
                }
            } else {
                // Bucketed, so a new fix changes the icon of only the markers that cross a level.
                val level = trackFadeLevel(recency[index])
                MarkerInfoWindow(
                    state = markerState,
                    contentDescription = pointDescription,
                    icon = if (isSelected) selectedIcon else pointIcons[level],
                    title = pointTitle,
                    snippet = formatAgo(position.time),
                    zIndex = if (isSelected) activeNodeZIndex - 0.5f else 1f + trackFadeLevelAlpha(level),
                    onClick = {
                        onPositionSelect?.invoke(position.time)
                        false // Allow default info window behavior
                    },
                ) {
                    PositionInfoWindowContent(position = position, displayUnits = displayUnits)
                }
            }
        }
    }

    if (runs.size > 1) {
        val points = remember(runs) { runs.map { it.position.toLatLng() } }
        // One gradient span per segment, between its two ends' fade, so the line follows time rather than order.
        val spans =
            remember(trackColor, recency) {
                recency.zipWithNext { from, to ->
                    val gradient =
                        StrokeStyle.gradientBuilder(
                            trackColor.copy(alpha = trackFadeAlpha(from)).toArgb(),
                            trackColor.copy(alpha = trackFadeAlpha(to)).toArgb(),
                        )
                            .build()
                    StyleSpan(gradient, 1.0)
                }
            }
        Polyline(points = points, spans = spans, jointType = JointType.ROUND, width = 8f, zIndex = 0.6f)
    }
}

/** A ring, drawn straight to a bitmap so building it never composes. */
private fun trackPointIcon(color: Color, sizeDp: Float, density: Float): BitmapDescriptor {
    val sizePx = (sizeDp * density).roundToInt().coerceAtLeast(1)
    val bitmap = createBitmap(sizePx, sizePx)
    val stroke = sizePx * TRACK_POINT_RING_FRACTION
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            this.color = color.toArgb()
        }
    // The ring's outer edge sits inside a 24-unit box at radius 10, matching the TripOrigin glyph.
    val outerRadius = sizePx * TRACK_POINT_OUTER_FRACTION
    bitmap.applyCanvas { drawCircle(sizePx / 2f, sizePx / 2f, outerRadius - stroke / 2f, paint) }
    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

@Composable
@Suppress("LongMethod")
private fun PositionInfoWindowContent(position: Position, displayUnits: MeasurementSystem = MeasurementSystem.METRIC) {
    @Composable
    fun PositionRow(label: String, value: String) {
        Row(modifier = Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Spacer(modifier = Modifier.width(16.dp))
            Text(value, style = MaterialTheme.typography.labelMedium)
        }
    }

    Card {
        Column(modifier = Modifier.padding(8.dp)) {
            PositionRow(
                label = stringResource(Res.string.latitude),
                value = NumberFormatter.format((position.latitude_i ?: 0) * DEG_D, COORDINATE_DECIMALS),
            )
            PositionRow(
                label = stringResource(Res.string.longitude),
                value = NumberFormatter.format((position.longitude_i ?: 0) * DEG_D, COORDINATE_DECIMALS),
            )
            PositionRow(label = stringResource(Res.string.sats), value = position.sats_in_view.toString())
            PositionRow(
                label = stringResource(Res.string.alt),
                value = (position.altitude ?: 0).metersIn(displayUnits).toString(displayUnits),
            )
            PositionRow(label = stringResource(Res.string.speed), value = speedFromPosition(position, displayUnits))
            PositionRow(
                label = stringResource(Res.string.heading),
                value = "${NumberFormatter.format((position.ground_track ?: 0) * HEADING_DEG, 0)}°",
            )
            PositionRow(label = stringResource(Res.string.timestamp), value = position.formatPositionTime())
        }
    }
}

@Composable
private fun speedFromPosition(position: Position, displayUnits: MeasurementSystem): String {
    // Position.ground_speed is km/h on the wire (proto canon), not m/s.
    val speedRes = if (displayUnits == MeasurementSystem.IMPERIAL) Res.string.speed_mph else Res.string.speed_kmh
    return stringResource(speedRes, (position.ground_speed ?: 0).kmhIn(displayUnits))
}

// endregion

// region --- Traceroute Map Content ---

private val TracerouteReturnPattern: List<PatternItem> = listOf(Dash(24f), Gap(12f))

@OptIn(MapsComposeExperimentalApi::class)
@Composable
private fun TracerouteMapContent(
    forwardOffsetPoints: List<LatLng>,
    returnOffsetPoints: List<LatLng>,
    forwardPointCount: Int,
    returnPointCount: Int,
    displayNodes: List<Node>,
) {
    if (forwardPointCount >= 2) {
        Polyline(
            points = forwardOffsetPoints,
            jointType = JointType.ROUND,
            color = TracerouteColors.OutgoingRoute,
            width = 9f,
            zIndex = 3.0f,
        )
    }
    if (returnPointCount >= 2) {
        Polyline(
            points = returnOffsetPoints,
            jointType = JointType.ROUND,
            color = TracerouteColors.ReturnRoute,
            width = 7f,
            pattern = TracerouteReturnPattern,
            zIndex = 2.5f,
        )
    }
    displayNodes.forEach { node ->
        // Key by the stable node num so each marker's composition state (and MarkerComposable's cached
        // icon bitmap) stays bound to its node. Without this, reordering displayNodes between reloads
        // reuses marker slots positionally and swaps node labels/positions (#6197). The remaining keys
        // are every NodeChip input (short name, colors, ignored strike-through) so the rendered chip
        // bitmap refreshes when node metadata changes.
        key(node.num) {
            val markerState = rememberUpdatedMarkerState(position = node.position.toLatLng())
            MarkerComposable(
                node.num,
                node.user.short_name,
                node.colors,
                node.isIgnored,
                state = markerState,
                zIndex = 4f,
            ) {
                NodeChip(node = node)
            }
        }
    }
}

private fun offsetPolyline(
    points: List<LatLng>,
    offsetMeters: Double,
    headingReferencePoints: List<LatLng> = points,
    sideMultiplier: Double = 1.0,
): List<LatLng> {
    val headingPoints = headingReferencePoints.takeIf { it.size >= 2 } ?: points
    if (points.size < 2 || headingPoints.size < 2 || offsetMeters == 0.0) return points

    val headings = headingPoints.mapIndexed { index, _ ->
        when (index) {
            0 -> SphericalUtil.computeHeading(headingPoints[0], headingPoints[1])

            headingPoints.lastIndex ->
                SphericalUtil.computeHeading(
                    headingPoints[headingPoints.lastIndex - 1],
                    headingPoints[headingPoints.lastIndex],
                )

            else -> SphericalUtil.computeHeading(headingPoints[index - 1], headingPoints[index + 1])
        }
    }

    return points.mapIndexed { index, point ->
        val heading = headings[index.coerceIn(0, headings.lastIndex)]
        val perpendicularHeading = heading + (90.0 * sideMultiplier)
        SphericalUtil.computeOffset(point, abs(offsetMeters), perpendicularHeading)
    }
}

// endregion

// region --- Map Layers ---

@OptIn(MapsComposeExperimentalApi::class)
@Composable
private fun MapLayerOverlay(layerItem: MapLayerItem, opacity: Float, mapViewModel: MapViewModel) {
    val slot = remember { MapLayerSlot() }

    // Opacity is part of the key: maps-utils has no way to restyle a layer already on the map, so a fade is a
    // teardown and a redraw. Visibility is too: a hidden layer is not read or parsed, and holds nothing.
    MapEffect(layerItem.id, layerItem.refreshToken, opacity, layerItem.isVisible) { map ->
        slot.clear()
        if (!layerItem.isVisible) return@MapEffect
        // One layer at a time: each holds its bytes, its JSON tree and its model at once while it loads.
        mapLayerLoadMutex.withLock { slot.load(map, layerItem, opacity, mapViewModel) }
    }

    DisposableEffect(layerItem.id) { onDispose { slot.clear() } }
}

/** The layer one [MapLayerOverlay] has on the map, and the share of [mapLayerBudget] it holds. */
private class MapLayerSlot {
    private var layer: RenderedMapLayer? = null
    private var vertices = 0

    fun clear() {
        layer?.safeHide()
        layer = null
        mapLayerBudget.release(vertices)
        vertices = 0
    }

    @Suppress("TooGenericExceptionCaught", "LongMethod")
    suspend fun load(map: GmsGoogleMap, layerItem: MapLayerItem, opacity: Float, mapViewModel: MapViewModel) {
        val started = nowMillis
        val rendered =
            try {
                val bytes = mapViewModel.readLayerBytes(layerItem) ?: return
                val dataLayer =
                    withContext(ioDispatcher) {
                        // Buffered because the KMZ sniff marks and resets the stream before the parser reads it.
                        BufferedInputStream(ByteArrayInputStream(bytes)).use { stream ->
                            parseMapLayer(layerItem.layerType, stream)
                        }
                    }
                val count = dataLayer?.vertexCount() ?: 0
                when {
                    dataLayer == null -> {
                        // The type, not the name: a layer's name is whatever the user called the file.
                        Logger.withTag("MapView").e {
                            "Map layer not drawn, unrecognized format: type=${layerItem.layerType}"
                        }
                        mapViewModel.reportLayerUndrawable(layerItem, MapLayerRefusal.NOT_MAP_DATA)
                        null
                    }

                    !mapLayerBudget.tryAcquire(count) -> {
                        Logger.withTag("MapView").e {
                            "Map layer not drawn, over the vertex budget: type=${layerItem.layerType} " +
                                "vertices=$count drawn=${mapLayerBudget.inUse} " +
                                "perLayer=${mapLayerBudget.perLayer} total=${mapLayerBudget.total}"
                        }
                        // Too big on its own never changes; too big beside the others does when one is hidden.
                        mapViewModel.reportLayerUndrawable(
                            layerItem,
                            MapLayerRefusal.TOO_DETAILED,
                            permanent = count > mapLayerBudget.perLayer,
                        )
                        null
                    }

                    else -> {
                        vertices = count
                        Logger.withTag("MapView").i {
                            "Map layer loaded: type=${layerItem.layerType} bytes=${bytes.size} " +
                                "features=${dataLayer.features.size} vertices=$count ms=${nowMillis - started}"
                        }
                        RenderedMapLayer(map, dataLayer.scaledByOpacity(opacity), opacity)
                    }
                }
            } catch (e: CancellationException) {
                // Not a load failure: this MapEffect is relaunched on every refresh (refreshToken) and cancelled when
                // the layer or the map leaves the composition, which lands here while parseMapLayer is suspended.
                // Swallowing it broke structured concurrency and reported routine refreshes to error tracking.
                throw e
            } catch (e: Exception) {
                Logger.withTag("MapView").e(e) { "Error loading map layer: type=${layerItem.layerType}" }
                null
            } catch (e: OutOfMemoryError) {
                // The parser builds the whole JSON tree beside the raw bytes; a layer too big for the heap fails alone.
                Logger.withTag("MapView").e(e) { "Map layer too large to load: type=${layerItem.layerType}" }
                null
            }
        layer = rendered
        // Nothing drawn means nothing held: the reservation goes back whether the load or the draw failed.
        if (rendered == null || !rendered.safeShow()) clear()
    }
}

private val mapLayerLoadMutex = Mutex()

private val mapLayerBudget: MapLayerVertexBudget by lazy {
    MapLayerVertexBudget.forHeap(Runtime.getRuntime().maxMemory())
}

/**
 * Parse a custom overlay into the maps-utils platform-agnostic [DataLayer] model; null if the format is unrecognized.
 */
private fun parseMapLayer(layerType: LayerType, stream: InputStream): DataLayer? = when (layerType) {
    // Converted with the app's own reader rather than maps-utils': keeping both parsers meant keeping the
    // maps-utils/xmlutil pairing that made every KML import die with NoSuchMethodError in 2.8.0–2.8.1, held off
    // only by a version floor and a canary test.
    LayerType.KML ->
        convertKmlSource(BufferedInputStream(stream))?.let { imported ->
            GeoJsonParser()
                .parse(imported.geoJson.byteInputStream())
                ?.toLayer()
                ?.applySimpleStyleSpec()
                // A KMZ carries its icons inside the archive, and a placemark names them by their path in it. The
                // renderer resolves those through its image cache, which is seeded from this property. Ground
                // overlays ride the same bag: DataLayer is the one thing that reaches RenderedMapLayer.
                ?.let { layer ->
                    layer.copy(
                        properties =
                        layer.properties +
                            ("images" to imported.images) +
                            ("groundOverlays" to imported.groundOverlays),
                    )
                }
        }

    LayerType.GEOJSON,
    LayerType.COVERAGE,
    -> GeoJsonParser().parse(stream)?.toLayer()?.applySimpleStyleSpec()
}

/**
 * A parsed custom overlay (KML/KMZ/GeoJSON) plus the machinery to draw it on the map.
 *
 * Each [show] creates a fresh single-use [MapViewRenderer] and [hide] tears it down with [MapViewRenderer.clear].
 * Renderers are deliberately not reused: clear() cancels their icon-loading scope for good, so a hidden layer holds
 * nothing live and every re-show starts with a working one. Reuse would buy nothing — an opacity change or a refresh
 * rebuilds this object outright, leaving the visibility toggle as the only re-show path.
 */
private class RenderedMapLayer(
    private val map: GmsGoogleMap,
    private val dataLayer: DataLayer,
    private val opacity: Float,
) {
    private var renderer: MapViewRenderer? = null

    /** Images extracted from a KMZ archive, keyed by archive path; the KML mapper stashes them in layer properties. */
    private val localImages: Map<String, Bitmap>
        @Suppress("UNCHECKED_CAST")
        get() = dataLayer.properties["images"] as? Map<String, Bitmap> ?: emptyMap()

    /** KML ground overlays, riding the same property bag as the images they draw with. */
    private val groundOverlays: List<KmlGroundOverlay>
        @Suppress("UNCHECKED_CAST")
        get() = dataLayer.properties["groundOverlays"] as? List<KmlGroundOverlay> ?: emptyList()

    private val renderedGroundOverlays = mutableListOf<GroundOverlay>()

    fun show() {
        if (renderer != null) return
        // Held before anything is added: a draw that fails part-way still has its shapes on the map, and hide()
        // can only clear a renderer it knows about.
        val r = MapViewRenderer(map, UrlIconProvider()).also { renderer = it }
        localImages.forEach { (path, bitmap) -> r.cacheImageData(path, bitmap) }
        r.addLayer(dataLayer)
        groundOverlays.forEach { overlay ->
            val image = localImages[overlay.href]
            if (image == null) {
                // The Site Planner's KML export names a sibling file that was never in an archive; there is
                // nothing to drape. Count, not href — the image name is user content.
                Logger.withTag("MapView").w { "Skipping a ground overlay whose image is not packed in the archive" }
                return@forEach
            }
            map.addGroundOverlay(
                GroundOverlayOptions()
                    .positionFromBounds(
                        LatLngBounds(LatLng(overlay.south, overlay.west), LatLng(overlay.north, overlay.east)),
                    )
                    .image(BitmapDescriptorFactory.fromBitmap(image))
                    // KML's rotation is degrees counter-clockwise about the box centre; bearing is clockwise.
                    .bearing((-overlay.rotationDegrees).toFloat())
                    // A draped image is a raster, so unlike the vector features it does have a transparency to set.
                    .transparency((1f - opacity).coerceIn(0f, 1f)),
            )
                ?.let { renderedGroundOverlays += it }
        }
    }

    fun hide() {
        renderer?.clear()
        renderer = null
        renderedGroundOverlays.forEach { it.remove() }
        renderedGroundOverlays.clear()
    }
}

/** Draw the layer; false when it could not be drawn, in which case whatever it added has been removed. */
private fun RenderedMapLayer.safeShow(): Boolean = try {
    show()
    true
} catch (e: Exception) {
    Logger.withTag("MapView").e(e) { "Error adding map layer" }
    safeHide()
    false
} catch (e: OutOfMemoryError) {
    // A layer that parsed can still exhaust the heap drawing; drop what it added rather than the app.
    Logger.withTag("MapView").e(e) { "Map layer too large to draw" }
    safeHide()
    false
}

private fun RenderedMapLayer.safeHide() {
    try {
        hide()
    } catch (e: Exception) {
        Logger.withTag("MapView").e(e) { "Error removing map layer" }
    }
}

/**
 * Apply simplestyle-spec (https://github.com/mapbox/simplestyle-spec) properties to a parsed GeoJSON layer.
 *
 * The maps-utils GeoJSON mapper reads `fill`/`stroke`/`stroke-width`/`fill-opacity`/`stroke-opacity` itself, but
 * attaches no style at all to a feature carrying none of those keys — which is every Meshtastic Site Planner coverage
 * export that predates them, and leaves the opacity slider nothing to fade. So each feature's style is resolved here,
 * adding what the mapper does not cover: the legacy `color` fallback, `rgb()`/`rgba()` colors, `stroke-opacity` on
 * lines, a default fill opacity so stacked contour bands read as a gradient, and the imported `icon-url` it has no
 * marker styling for. Geometry is classified the way the mapper classifies it, except that a point without an
 * `icon-url` is left alone — the mapper styles no point at all, and there is nothing of ours to add.
 */
internal fun DataLayer.applySimpleStyleSpec(): DataLayer = copy(features = features.map { it.applySimpleStyleSpec() })

internal fun Feature.applySimpleStyleSpec(): Feature {
    val fill = cssColor("fill") ?: cssColor("color")
    val fillOpacity = stringProperty("fill-opacity")?.toFloatOrNull()
    val strokeOpacity = stringProperty("stroke-opacity")?.toFloatOrNull()
    val stroke =
        (cssColor("stroke") ?: cssColor("color"))?.let {
            if (strokeOpacity != null) it.withAlpha(strokeOpacity) else it
        }
    val strokeWidth = stringProperty("stroke-width")?.toFloatOrNull() ?: DEFAULT_GEOJSON_STROKE_WIDTH
    return when {
        // A KML icon reaches us as the `icon-url` the converter writes; the mapper reads no icon property at all, and
        // sorts a MultiPoint into the line branch below, so without this the map loses the icons it has always drawn.
        geometry.isPointLike() ->
            stringProperty(ICON_URL_PROPERTY)?.let(::sanitizeImportedIconUrl)?.let {
                copy(style = PointStyle(iconUrl = it))
            } ?: this

        geometry.isPolygonal() ->
            copy(
                style =
                PolygonStyle(
                    fillColor = fill?.resolveFillAlpha(fillOpacity) ?: AndroidColor.TRANSPARENT,
                    strokeColor = stroke ?: AndroidColor.BLACK,
                    strokeWidth = strokeWidth,
                ),
            )

        else -> copy(style = LineStyle(color = stroke ?: AndroidColor.BLACK, width = strokeWidth))
    }
}

/**
 * The same layer with every feature's alpha scaled by [opacity].
 *
 * maps-utils draws an imported layer as ordinary map objects — polygons, polylines, markers — so unlike a tile overlay
 * there is nothing layer-wide to fade. Scaling rather than replacing the alpha keeps an import's own relative
 * transparency: a coverage export whose contour bands are already translucent stays a gradient as the layer fades.
 *
 * Points included: [PointStyle] carries an ARGB colour the renderer turns into marker alpha, so a point-only layer
 * would otherwise stay fully visible at 0%.
 */
internal fun DataLayer.scaledByOpacity(opacity: Float): DataLayer =
    if (opacity >= 1f) this else copy(features = features.map { it.scaledByOpacity(opacity) })

private fun Feature.scaledByOpacity(opacity: Float): Feature = when (val featureStyle = style) {
    is PolygonStyle ->
        copy(
            style =
            featureStyle.copy(
                fillColor = featureStyle.fillColor.scaleAlpha(opacity),
                strokeColor = featureStyle.strokeColor.scaleAlpha(opacity),
            ),
        )

    is LineStyle -> copy(style = featureStyle.copy(color = featureStyle.color.scaleAlpha(opacity)))

    is PointStyle -> copy(style = featureStyle.copy(color = featureStyle.color.scaleAlpha(opacity)))

    else -> this
}

private fun Int.scaleAlpha(opacity: Float): Int = AndroidColor.argb(
    (AndroidColor.alpha(this) * opacity.coerceIn(0f, 1f)).roundToInt(),
    AndroidColor.red(this),
    AndroidColor.green(this),
    AndroidColor.blue(this),
)

/** Point or MultiPoint (a multi-geometry whose members are all points). */
private fun Geometry.isPointLike(): Boolean = this is PointGeometry ||
    (this is MultiGeometry && geometries.isNotEmpty() && geometries.all { it is PointGeometry })

/** Polygon or MultiPolygon — recursive, so a nested collection is classified the way the mapper classifies it. */
private fun Geometry.isPolygonal(): Boolean =
    this is ModelPolygon || (this is MultiGeometry && geometries.isNotEmpty() && geometries.all { it.isPolygonal() })

private fun Feature.stringProperty(key: String): String? = properties[key] as? String

private fun Feature.cssColor(key: String): Int? = stringProperty(key)?.let { parseCssColor(it) }

/**
 * Resolve a polygon fill's alpha: `fill-opacity` wins when present; otherwise keep any alpha the color already carries
 * (`rgba()`/`#AARRGGBB`), falling back to [DEFAULT_GEOJSON_FILL_OPACITY] for opaque fills.
 */
private fun Int.resolveFillAlpha(fillOpacity: Float?): Int = when {
    fillOpacity != null -> withAlpha(fillOpacity)
    AndroidColor.alpha(this) < 255 -> this
    else -> withAlpha(DEFAULT_GEOJSON_FILL_OPACITY)
}

/** Parse a hex (`#RRGGBB`/`#AARRGGBB`), `rgb()/rgba()`, or named color to an ARGB int; null if invalid. */
private fun parseCssColor(raw: String): Int? {
    val value = raw.trim()
    return try {
        if (value.startsWith("rgb", ignoreCase = true)) {
            val parts = value.substringAfter('(').substringBefore(')').split(',').map { it.trim() }
            if (parts.size < 3) return null
            val alpha = if (parts.size >= 4) (parts[3].toFloat() * 255f).roundToInt() else 255
            AndroidColor.argb(alpha, parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
        } else {
            AndroidColor.parseColor(value) // #hex or named color
        }
    } catch (e: IllegalArgumentException) {
        Logger.withTag("MapView").w(e) { "Unparseable GeoJSON color: $raw" }
        null
    }
}

private fun Int.withAlpha(opacity: Float): Int = AndroidColor.argb(
    (opacity.coerceIn(0f, 1f) * 255f).roundToInt(),
    AndroidColor.red(this),
    AndroidColor.green(this),
    AndroidColor.blue(this),
)

// endregion

// region --- Utilities ---

internal fun convertIntToEmoji(unicodeCodePoint: Int): String {
    if (!unicodeCodePoint.isValidCodePoint()) {
        Logger.w { "Invalid unicode code point: $unicodeCodePoint" }
    }
    // waypointIconOrDefault before rendering: 0 is a valid code point, so it would otherwise render as U+0000.
    return unicodeCodePoint.waypointIconOrDefault().toCodePointString()
}

/** Converts protobuf [Position] integer coordinates to a Google Maps [LatLng]. */
internal fun Position.toLatLng(): LatLng = LatLng((this.latitude_i ?: 0) * DEG_D, (this.longitude_i ?: 0) * DEG_D)

/** One-shot last known location as a suspend call. Guarded by a permission check at the call site. */
@SuppressLint("MissingPermission")
private suspend fun FusedLocationProviderClient.awaitLastLocation(): Location? = suspendCancellableCoroutine { cont ->
    // lastLocation can throw SecurityException synchronously if permission is revoked between the compose-time
    // isGranted check and this call; treat that as "no location" rather than crashing the estimate flow.
    try {
        lastLocation.addOnSuccessListener { cont.resume(it) }.addOnFailureListener { cont.resume(null) }
    } catch (_: SecurityException) {
        cont.resume(null)
    }
}

/** Builds a proto [BoundingBox] (degrees ×1e7) from two opposite corner taps. */
private fun boundingBoxFromCorners(a: LatLng, b: LatLng): BoundingBox = BoundingBox.Builder()
    .also { wb ->
        wb.longitude_west_i = (minOf(a.longitude, b.longitude) / DEG_D).toInt()
        wb.latitude_south_i = (minOf(a.latitude, b.latitude) / DEG_D).toInt()
        wb.longitude_east_i = (maxOf(a.longitude, b.longitude) / DEG_D).toInt()
        wb.latitude_north_i = (maxOf(a.latitude, b.latitude) / DEG_D).toInt()
    }
    .build()

// endregion

private const val SURVEY_FILL_ALPHA = 0.6f

// Above the tile overlays, below tracks and the mesh's own markers.
private const val SURVEY_Z_INDEX = 0.1f

/**
 * The signal survey's squares, colored by signal quality and tappable. No outline: neighbors share edges, and a stroke
 * on each would draw a grid over what should read as one band along the route.
 */
@Composable
private fun SignalSurveyPolygons(
    cells: List<SurveyCellUi>,
    colors: Map<Quality, Color>,
    onCellClick: (String) -> Unit,
    // Off while a box is being drawn: a tapped polygon swallows the tap meant for the map.
    clickable: Boolean = true,
) {
    cells.forEach { item ->
        val cell = item.cell
        key(item.id) {
            Polygon(
                points =
                listOf(
                    LatLng(cell.south, cell.west),
                    LatLng(cell.north, cell.west),
                    LatLng(cell.north, cell.east),
                    LatLng(cell.south, cell.east),
                ),
                fillColor = (colors[item.quality] ?: Color.Gray).copy(alpha = SURVEY_FILL_ALPHA),
                strokeColor = Color.Transparent,
                strokeWidth = 0f,
                clickable = clickable,
                onClick = { onCellClick(item.id) },
                zIndex = SURVEY_Z_INDEX,
            )
        }
    }
}

// Google's heatmap radius is in screen pixels and fixed across zooms; 40 px keeps a 50 m route one band at street zoom.
private const val SURVEY_HEAT_RADIUS_PX = 40
private const val SURVEY_HEAT_OPACITY = 0.75f
private const val SURVEY_HEAT_FAINT_START = 0.15f

/**
 * The signal survey as a heatmap: one tile layer per signal band, each fading from clear to that band's color, drawn
 * worst first so good coverage reads on top where bands meet. Heat counts 50 m squares, not raw readings.
 */
@Composable
private fun SignalSurveyHeatmap(points: List<SurveyCellUi>, colors: Map<Quality, Color>) {
    val bands = remember(points) { points.groupBy { it.quality } }
    Quality.entries.reversed().forEachIndexed { index, quality ->
        val band = bands[quality].orEmpty()
        val color = colors[quality] ?: return@forEachIndexed
        if (band.isEmpty()) return@forEachIndexed
        val provider =
            remember(band, color) {
                HeatmapTileProvider.Builder()
                    .data(band.map { LatLng((it.cell.south + it.cell.north) / 2, (it.cell.west + it.cell.east) / 2) })
                    .radius(SURVEY_HEAT_RADIUS_PX)
                    .opacity(SURVEY_HEAT_OPACITY.toDouble())
                    .gradient(
                        Gradient(
                            intArrayOf(color.copy(alpha = 0f).toArgb(), color.toArgb()),
                            floatArrayOf(SURVEY_HEAT_FAINT_START, 1f),
                        ),
                    )
                    .build()
            }
        key(quality, provider) { TileOverlay(tileProvider = provider, zIndex = SURVEY_Z_INDEX + index * 0.01f) }
    }
}

// Above the survey squares and heat, below the mesh's own markers.
private const val SURVEY_LINK_Z_INDEX = 0.5f
private const val SURVEY_LINK_WIDTH = 8f
private const val SURVEY_LINK_CASING_WIDTH = 13f

/** Lines from the tapped survey square to each node heard directly there, cased so they read over the squares. */
@Composable
private fun SignalSurveyLinkLines(links: List<SurveyLink>, colors: Map<Quality, Color>) {
    links.forEach { link ->
        key(link.nodeNum) {
            val points =
                listOf(LatLng(link.fromLatitude, link.fromLongitude), LatLng(link.toLatitude, link.toLongitude))
            Polyline(
                points = points,
                color = Color.Black,
                width = SURVEY_LINK_CASING_WIDTH,
                zIndex = SURVEY_LINK_Z_INDEX,
            )
            Polyline(
                points = points,
                color = colors[link.quality] ?: Color.Gray,
                width = SURVEY_LINK_WIDTH,
                zIndex = SURVEY_LINK_Z_INDEX + 0.01f,
            )
        }
    }
}

/** A shared [MapBounds] as the box the Google map wants. */
private fun MapBounds.toLatLngBounds(): LatLngBounds = LatLngBounds(LatLng(south, west), LatLng(north, east))
