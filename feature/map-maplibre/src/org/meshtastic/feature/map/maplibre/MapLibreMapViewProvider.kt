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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.launch
import org.maplibre.compose.camera.CameraAnimation
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.location.BearingUpdate
import org.maplibre.compose.location.LocationPermission
import org.maplibre.compose.location.LocationState
import org.maplibre.compose.location.rememberDefaultHeadingProvider
import org.maplibre.compose.location.rememberDefaultLocationProvider
import org.maplibre.compose.location.rememberLocationState
import org.maplibre.compose.location.rememberSystemSettingsLauncher
import org.maplibre.compose.map.MapState
import org.meshtastic.core.ui.component.Quality
import org.meshtastic.core.ui.util.LocalTvMode
import org.meshtastic.core.ui.util.MapViewProvider
import org.meshtastic.core.ui.util.keepScreenOnWhile
import org.meshtastic.feature.map.SharedMapViewModel
import org.meshtastic.feature.map.alerts.PublicAlertsViewModel
import org.meshtastic.feature.map.component.ClusterMemberEntry
import org.meshtastic.feature.map.component.ClusterMembersDialog
import org.meshtastic.feature.map.component.EditWaypointDialog
import org.meshtastic.feature.map.component.MapControlsOverlay
import org.meshtastic.feature.map.component.MapFilterSheet
import org.meshtastic.feature.map.component.OfflineStatusBanner
import org.meshtastic.feature.map.component.mapFilterActions
import org.meshtastic.feature.map.layers.MapLayersViewModel
import org.meshtastic.feature.map.maplibre.component.BasemapButton
import org.meshtastic.feature.map.maplibre.component.BasemapSelection
import org.meshtastic.feature.map.maplibre.component.BoxAuthoringBar
import org.meshtastic.feature.map.maplibre.component.CustomTileSourcesMenuItem
import org.meshtastic.feature.map.maplibre.component.MapCannotDraw
import org.meshtastic.feature.map.maplibre.component.MapLayersButton
import org.meshtastic.feature.map.maplibre.component.MapZoom
import org.meshtastic.feature.map.maplibre.component.OfflineMapTarget
import org.meshtastic.feature.map.maplibre.component.WaypointDialogs
import org.meshtastic.feature.map.maplibre.component.WaypointEditing
import org.meshtastic.feature.map.maplibre.component.customRasterBasemaps
import org.meshtastic.feature.map.maplibre.component.rememberBasemapSelection
import org.meshtastic.feature.map.maplibre.component.rememberMapDpadControl
import org.meshtastic.feature.map.maplibre.component.rememberWaypointEditing
import org.meshtastic.feature.map.maplibre.geojson.ClusterMember
import org.meshtastic.feature.map.maplibre.layers.CustomLayer
import org.meshtastic.feature.map.maplibre.style.Basemap
import org.meshtastic.feature.map.maplibre.style.MapOverlay
import org.meshtastic.feature.map.survey.SignalSurveyCellInfo
import org.meshtastic.feature.map.survey.SignalSurveyViewModel

/**
 * MapLibre implementation of [MapViewProvider], shared by the FOSS flavor and the desktop app.
 *
 * Not a DI binding: the two call sites construct it directly, which keeps this module free of any assumption about how
 * the host app wires its graph.
 */
class MapLibreMapViewProvider(
    /**
     * Supplies the user's imported overlays. A composable supplier rather than a value so the host can collect its own
     * state; both hosts read the shared layer store through
     * [rememberRenderableLayers][org.meshtastic.feature.map.maplibre.layers.rememberRenderableLayers].
     */
    private val customLayers: @Composable () -> List<CustomLayer> = { emptyList() },
    /**
     * Supplies the user's own raster tile sources. Composable for the same reason as [customLayers]. The default reads
     * the shared store, so every host gets them; the FOSS app overrides only to add local MBTiles archives, which need
     * a file picker.
     */
    private val customBasemaps: @Composable () -> List<Basemap.Raster> = { customRasterBasemaps() },
    /**
     * Extra content for the foot of the basemap menu. Defaults to the shared tile-source editor, so desktop offers it
     * too; the FOSS app overrides only to add the MBTiles file picker.
     */
    private val basemapMenuExtra: @Composable () -> Unit = { CustomTileSourcesMenuItem() },
    /**
     * Whether this host can actually download offline map packs.
     *
     * Off by default. MapLibre's offline API compiles everywhere and on desktop it creates a pack and reports it
     * without ever downloading a tile, so the control has to be opt-in per host rather than shown wherever it builds.
     */
    private val offlineMapsSupported: Boolean = false,
    /**
     * Presents an editor for the waypoint the map hands over. Defaults to the shared [EditWaypointDialog], so every
     * host gets waypoint creation without wiring anything; a host overrides this only to present its own editor. See
     * [WaypointEditRequest].
     */
    private val waypointEditor: @Composable (WaypointEditRequest) -> Unit = { request ->
        DefaultWaypointEditor(request)
    },
    /**
     * Runs a Site Planner session. Null hides the button entirely. FOSS and desktop compute the estimate on device and
     * draw it on this map. See [SitePlannerSession].
     */
    private val sitePlanner: (@Composable (SitePlannerSession) -> Unit)? = null,
    /** Shows the line of sight sheet until it is dismissed. Null hides the tool: the terrain client is the host's. */
    private val linkProfile: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    /**
     * Extra content for the foot of the layers sheet. Both hosts mount the shared imported-layer manager there — the
     * picker behind its Add button is the platform-specific part, which is why the slot is the host's to fill.
     */
    private val layersSheetExtra: @Composable () -> Unit = {},
) : MapViewProvider {

    @Suppress("LongMethod")
    @Composable
    override fun MapView(
        modifier: Modifier,
        navigateToNodeDetails: (Int) -> Unit,
        onOpenMeshHud: (() -> Unit)?,
        onOpenAlert: ((String?) -> Unit)?,
        waypointId: Int?,
        sitePlannerNodeNum: Int?,
    ) {
        // Guarded here too, or the toolbar and zoom controls float over an empty screen driving a missing map.
        val engineAvailable = LocalMapLibreRuntimeProbe.current()
        val rendererMismatch = LocalMapRendererMismatch.current()
        if (!engineAvailable || rendererMismatch != null) {
            return MapCannotDraw(engineAvailable, rendererMismatch, modifier)
        }

        val viewModel: SharedMapViewModel = metroViewModel()
        // Both are null for the one frame before their stored value has been read from disk: the basemap preference
        // (see rememberBasemapSelection) and the remembered camera (see rememberRestoredCamera). The map must not
        // open on a default and then jump, nor frame the mesh over a view the user chose.
        val basemaps = rememberBasemapSelection(customBasemaps())
        val restored = rememberRestoredCamera()
        if (basemaps == null || restored == null) return

        val location = rememberLocationControls()
        val waypoints = rememberWaypointEditing()
        val screen = rememberMapScreenState(waypointId = waypointId, sitePlannerNodeNum = sitePlannerNodeNum)
        val layers = customLayers()

        val mapState =
            rememberMapScreenMapState(
                basemap = basemaps.current,
                restored = restored,
                screen = screen,
                waypoints = waypoints,
                location = location,
                customLayers = layers,
                navigateToNodeDetails = navigateToNodeDetails,
                onOpenAlert = { key -> onOpenAlert?.invoke(key) },
            )

        SaveCameraPosition(mapState)
        SurveyCellSizeFollowsZoom(mapState)

        val dpad = rememberMapDpadControl(mapState, basemaps.current)

        // Following the user means the screen is the thing being watched — the Google flavor holds it awake for the
        // same reason, and a map that sleeps mid-walk is the one complaint a location-follow feature always draws.
        Box(modifier = modifier.fillMaxSize().then(dpad.map).keepScreenOnWhile(location.following)) {
            MeshMap(
                mapState = mapState,
                modifier = Modifier.fillMaxSize().then(dpad.surface),
                basemap = basemaps.current,
                extraCredits = layers.mapNotNull { it.attributionHtml },
                onMapLongClick = waypoints.onLongPress,
                onMapClick = waypoints.onMapTap,
            )

            // A remote zooms with Select, and focus cannot reach these.
            if (!LocalTvMode.current) MapZoom(mapState = mapState, basemap = basemaps.current)

            OfflineIndicator(viewModel)

            MapToolbar(
                modifier = dpad.toolbar,
                basemaps = basemaps,
                location = location,
                mapState = mapState,
                screen = screen,
                basemapMenuExtra = basemapMenuExtra,
                layersSheetExtra = layersSheetExtra,
                offlineMapsSupported = offlineMapsSupported,
                onOpenMeshHud = onOpenMeshHud,
                onSitePlannerClick = sitePlanner?.let { { screen.plannerOpen = true } },
                onLinkProfileClick = linkProfile?.let { { screen.linkProfileOpen = true } },
            )

            ClusterMembersSlot(screen.clusterMembers, navigateToNodeDetails) { screen.clusterMembers = emptyList() }

            SitePlannerSlot(
                screen = screen,
                nodeNum = sitePlannerNodeNum,
                mapState = mapState,
                planner = sitePlanner,
            )

            if (screen.linkProfileOpen) linkProfile?.invoke { screen.linkProfileOpen = false }

            BoxAuthoringSlot(editing = waypoints, mapState = mapState)

            WaypointDialogs(
                viewModel = viewModel,
                selectedId = screen.infoWaypointId,
                onSelectedIdChange = { screen.infoWaypointId = it },
                editing = waypoints,
                editor = waypointEditor,
            )

            SignalSurveyCellInfo(modifier = Modifier.align(Alignment.BottomStart))
        }
    }
}

/**
 * Keeps the signal survey's squares large enough to see as the map zooms out. MapLibre counts zoom in 512 px tiles, one
 * level below the 256 px convention the survey's sizing uses.
 */
@Composable
private fun SurveyCellSizeFollowsZoom(mapState: MapState, survey: SignalSurveyViewModel = metroViewModel()) {
    LaunchedEffect(mapState, survey) {
        snapshotFlow { mapState.cameraPosition }
            .collect { camera -> survey.setCamera(zoom = camera.zoom + 1, latitude = camera.center.latitude) }
    }
}

/** The mesh map's state, wired to everything this screen feeds into it. */
@Composable
private fun rememberMapScreenMapState(
    basemap: Basemap,
    restored: RestoredCamera,
    screen: MapScreenState,
    waypoints: WaypointEditing,
    location: LocationControls,
    customLayers: List<CustomLayer>,
    navigateToNodeDetails: (Int) -> Unit,
    onOpenAlert: (String) -> Unit,
    viewModel: SharedMapViewModel = metroViewModel(),
    survey: SignalSurveyViewModel = metroViewModel(),
    layers: MapLayersViewModel = metroViewModel(),
    publicAlerts: PublicAlertsViewModel = metroViewModel(),
): MapState {
    val alerts by publicAlerts.alerts.collectAsStateWithLifecycle()
    val layerOpacity by layers.layerOpacity.collectAsStateWithLifecycle()
    val surveyCells by survey.cells.collectAsStateWithLifecycle()
    val surveyHeatPoints by survey.heatPoints.collectAsStateWithLifecycle()
    val surveyLinks by survey.selectedLinks.collectAsStateWithLifecycle()
    val surveyColors = Quality.entries.associateWith { it.color() }
    return rememberMeshMapState(
        surveyCells = surveyCells,
        surveyHeatPoints = surveyHeatPoints,
        surveyLinks = surveyLinks.links,
        surveyColors = surveyColors,
        onSurveyCellClick = survey::selectCell,
        viewModel = viewModel,
        navigateToNodeDetails = navigateToNodeDetails,
        basemap = basemap,
        initialCameraPosition = restored.position ?: CameraPosition(),
        overlays = screen.overlays,
        layerOpacity = layerOpacity,
        customLayers = customLayers,
        onClusterMembers = { screen.clusterMembers = it },
        onWaypointClick = { screen.infoWaypointId = it },
        boxCorner = waypoints.firstCorner,
        locationState = location.state,
        followLocation = location.following,
        bearingUpdate = location.bearingUpdate,
        // Only when there was nothing stored: a remembered view is the user's own and is not yanked away.
        frameOnNodes = restored.position == null,
        alerts = alerts,
        onAlertClick = onOpenAlert.takeIf { waypoints.boxDraft == null },
    )
}

/** The "you're offline" pill, top-start so it never collides with the toolbar's top-center controls. */
@Composable
private fun BoxScope.OfflineIndicator(viewModel: SharedMapViewModel) {
    val networkAvailable by viewModel.mapNetworkAvailable.collectAsStateWithLifecycle()
    OfflineStatusBanner(
        visible = !networkAvailable,
        modifier = Modifier.align(Alignment.TopStart).padding(top = 8.dp, start = 8.dp),
    )
}

/** Everything the main map screen holds open over the map: dialogs, sheets and the chosen overlays. */
@Stable
private class MapScreenState {
    var infoWaypointId by mutableStateOf<Int?>(null)
    var clusterMembers by mutableStateOf(emptyList<ClusterMember>())
    var plannerOpen by mutableStateOf(false)
    var linkProfileOpen by mutableStateOf(false)
    var overlays by mutableStateOf(emptyList<MapOverlay>())
}

/** Holds the screen's open-thing state, and opens whatever the incoming deep link named. */
@Composable
private fun rememberMapScreenState(waypointId: Int?, sitePlannerNodeNum: Int?): MapScreenState {
    val state = remember { MapScreenState() }

    // Both of these this provider used to drop on the floor.
    LaunchedEffect(waypointId, sitePlannerNodeNum) {
        waypointId?.let { state.infoWaypointId = it }
        if (sitePlannerNodeNum != null) state.plannerOpen = true
    }
    return state
}

/**
 * The instruction bar shown while a geofence box is being drawn.
 *
 * While it is up the map itself is the editor, so this sits at the foot of the map rather than alongside the waypoint
 * dialogs — clear of the zoom pair and the attribution row that share that edge.
 */
@Composable
private fun BoxScope.BoxAuthoringSlot(editing: WaypointEditing, mapState: MapState) {
    if (editing.boxDraft == null) return

    BoxAuthoringBar(
        onCancel = editing.onCancelBox,
        onUseVisibleRegion = { mapState.viewport?.visibleBounds()?.toBoundingBox()?.let(editing.onUseVisibleRegion) },
        modifier =
        Modifier.align(Alignment.BottomCenter)
            .padding(start = AUTHORING_BAR_SIDE.dp, end = AUTHORING_BAR_SIDE.dp, bottom = AUTHORING_BAR_BOTTOM.dp),
    )
}

/**
 * The cluster list, which clears the selection whichever way it is dismissed.
 *
 * The members arrive as cluster leaf features, carrying their own names; the node is looked up so the row can draw the
 * chip the rest of the app draws, and stays null for a node the database no longer has.
 */
@Composable
private fun ClusterMembersSlot(
    members: List<ClusterMember>,
    onPick: (Int) -> Unit,
    viewModel: SharedMapViewModel = metroViewModel(),
    onClear: () -> Unit,
) {
    val nodes by viewModel.nodes.collectAsStateWithLifecycle()
    val byNum = remember(nodes) { nodes.associateBy { it.num } }

    ClusterMembersDialog(
        members =
        members.map { member ->
            ClusterMemberEntry(
                nodeNum = member.nodeNum,
                title = member.longName.ifBlank { member.shortName },
                subtitle = if (member.longName.isBlank()) "" else member.shortName,
                node = byNum[member.nodeNum],
            )
        },
        onMemberClick = { nodeNum ->
            onClear()
            onPick(nodeNum)
        },
        onDismissRequest = onClear,
    )
}

/** Runs the host's Site Planner while [screen] has it open, handing it the map centre and a way to move the map. */
@Composable
private fun SitePlannerSlot(
    screen: MapScreenState,
    nodeNum: Int?,
    mapState: MapState,
    planner: (@Composable (SitePlannerSession) -> Unit)?,
) {
    if (!screen.plannerOpen || planner == null) return

    val scope = rememberCoroutineScope()

    planner(
        SitePlannerSession(
            nodeNum = nodeNum,
            mapCenter = { mapState.cameraPosition.center.wrapped() },
            moveTo = { target ->
                scope.launch { mapState.animateCamera(CameraUpdate(center = target), CameraAnimation.Ease.Standard) }
            },
            onDismiss = { screen.plannerOpen = false },
        ),
    )
}

/**
 * The floating map toolbar, centred along the top edge.
 *
 * Centred because that is where the Google flavor and every other MapLibre surface here put it — this one map was flush
 * against the leading edge, which read as a different app on the same phone.
 *
 * Owns the filter menu's open state, which the shared overlay cannot: the button that opens it and the dropdown it
 * opens are separate parameters, so something has to hold the flag between them.
 */
@Composable
private fun BoxScope.MapToolbar(
    basemaps: BasemapSelection,
    location: LocationControls,
    mapState: MapState,
    screen: MapScreenState,
    basemapMenuExtra: @Composable () -> Unit,
    layersSheetExtra: @Composable () -> Unit,
    offlineMapsSupported: Boolean,
    onOpenMeshHud: (() -> Unit)?,
    onSitePlannerClick: (() -> Unit)?,
    onLinkProfileClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    filterViewModel: SharedMapViewModel = metroViewModel(),
) {
    var filterMenuExpanded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Hoisted out of the dropdown slot: the button's badge needs the same state the sheet does.
    val filterState by filterViewModel.mapFilterStateFlow.collectAsStateWithLifecycle()

    MapControlsOverlay(
        modifier = modifier.align(Alignment.TopCenter).padding(top = TOOLBAR_INSET.dp),
        onToggleFilterMenu = { filterMenuExpanded = !filterMenuExpanded },
        filtersActive = filterState.isNarrowing,
        bearing = mapState.cameraPosition.bearing.toFloat(),
        followPhoneBearing = location.followingBearing,
        // Matches the Google flavor: while following, the compass toggles heading-lock; otherwise it straightens
        // the map back to north. Assembled here because it needs both the controls and the map state, and the
        // controls are built before the state exists.
        onCompassClick = {
            if (location.following) {
                location.onToggleBearingLock()
            } else {
                scope.launch { mapState.animateCamera(CameraUpdate(bearing = 0.0), CameraAnimation.Ease.Standard) }
            }
        },
        filterDropdownContent = {
            if (filterMenuExpanded) {
                MapFilterSheet(
                    onDismissRequest = { filterMenuExpanded = false },
                    filterState = filterState,
                    actions = filterViewModel.mapFilterActions(),
                )
            }
        },
        mapTypeContent = { BasemapButton(selection = basemaps, extra = basemapMenuExtra) },
        layersContent = {
            MapLayersButton(
                overlays = screen.overlays,
                onOverlaysChange = { screen.overlays = it },
                offlineTarget =
                OfflineMapTarget(
                    styleUrl = (basemaps.current as? Basemap.Vector)?.styleUri,
                    bounds = { mapState.viewport?.visibleBounds()?.toBoundingBox() },
                    zoom = { mapState.cameraPosition.zoom },
                    showRegion = { box -> scope.launch { mapState.animateCameraToBounds(box) } },
                ),
                offlineMapsSupported = offlineMapsSupported,
                extra = layersSheetExtra,
            )
        },
        onOpenMeshHud = onOpenMeshHud,
        onSitePlannerClick = onSitePlannerClick,
        onLinkProfileClick = onLinkProfileClick,
        isLocationTrackingEnabled = location.following,
        onToggleLocationTracking = location.onToggleFollow,
    )
}

/** State and callbacks backing the locate and compass buttons. */
@Stable
private class LocationControls(
    val state: LocationState,
    val following: Boolean,
    val followingBearing: Boolean,
    val onToggleFollow: () -> Unit,
    val onToggleBearingLock: () -> Unit,
) {
    val bearingUpdate: BearingUpdate
        get() = if (followingBearing) BearingUpdate.TrackHeading else BearingUpdate.Ignore
}

/**
 * Location tracking for the map, driven entirely by the two toolbar buttons.
 *
 * Starts off and stays off until pressed: `rememberLocationState` never requests permission on its own, which is what
 * lets the map open without a permission prompt. The provider is `rememberDefaultLocationProvider`, the GMS-free one —
 * fused location lives behind the separate `location-runtime-gms` artifact and must never enter a FOSS build.
 */
@Composable
private fun rememberLocationControls(): LocationControls {
    var following by remember { mutableStateOf(false) }
    var followingBearing by remember { mutableStateOf(false) }
    var enableAfterPermission by remember { mutableStateOf(false) }

    val state =
        rememberLocationState(
            enabled = following,
            provider = rememberDefaultLocationProvider(),
            headingProvider = rememberDefaultHeadingProvider(),
        )
    val settingsLauncher = rememberSystemSettingsLauncher()

    // The prompt is asynchronous, so a press that only asked for permission has to finish the job when the answer
    // arrives — otherwise the button appears to do nothing and has to be pressed twice.
    LaunchedEffect(state.permission) {
        if (enableAfterPermission && state.permission is LocationPermission.Granted) {
            enableAfterPermission = false
            following = true
        }
    }

    return LocationControls(
        state = state,
        following = following,
        followingBearing = followingBearing,
        onToggleFollow = {
            val permission = state.permission
            when {
                permission is LocationPermission.Granted -> {
                    following = !following
                    if (!following) followingBearing = false
                }

                // Denied for good: the system will not prompt again, so hand the user to app settings instead.
                permission is LocationPermission.NotGranted && permission.canRequest == false -> {
                    settingsLauncher.openApplicationSettings()
                }

                else -> {
                    enableAfterPermission = true
                    state.requestPermission()
                }
            }
        },
        // Only the heading-lock half lives here; straightening the map to north needs the map state, which does
        // not exist yet at this point — see MapToolbar.
        onToggleBearingLock = { followingBearing = !followingBearing },
    )
}

/** Clear of the zoom pair and the attribution row, which share the foot of the map. */
private const val AUTHORING_BAR_BOTTOM = 72
private const val AUTHORING_BAR_SIDE = 16

/**
 * The editor every host gets unless it supplies its own.
 *
 * A default rather than a required argument because there is now one editor that builds everywhere:
 * `EditWaypointDialog` moved out of `androidMain` when its expiry picker stopped depending on
 * `android.app.DatePickerDialog`. While it was Android-only this slot had to be empty by default, and the desktop map —
 * which passed nothing — could not create a waypoint at all: the long press fired and set a pending waypoint that
 * nothing ever rendered.
 */
@Composable
private fun DefaultWaypointEditor(request: WaypointEditRequest, viewModel: SharedMapViewModel = metroViewModel()) {
    val displayUnits by viewModel.displayUnits.collectAsStateWithLifecycle()
    EditWaypointDialog(
        waypoint = request.waypoint,
        displayUnits = displayUnits,
        myNodeNum = viewModel.myNodeNum,
        onSend = request.onSend,
        onDelete = request.onDelete,
        onDismissRequest = request.onDismiss,
        onBeginBoxAuthoring = request.onBeginBoxAuthoring,
    )
}
