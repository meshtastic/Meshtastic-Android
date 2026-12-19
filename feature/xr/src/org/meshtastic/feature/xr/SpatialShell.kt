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

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.xr.compose.platform.LocalSession
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.compose.spatial.Orbiter
import androidx.xr.compose.spatial.OrbiterPosition
import androidx.xr.compose.spatial.SpatialDialog
import androidx.xr.compose.spatial.SpatialDialogProperties
import androidx.xr.runtime.Session

import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import com.google.ar.core.ArCoreApk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_full_space
import org.meshtastic.core.resources.xr_home_space
import org.meshtastic.core.resources.xr_terrain_map
import org.meshtastic.core.ui.icon.CloseFullscreen
import org.meshtastic.core.ui.icon.Map
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.OpenInFull
import org.meshtastic.core.ui.util.DialogHost
import org.meshtastic.core.ui.util.LocalDialogHost
import org.meshtastic.core.ui.util.LocalShowNodeIn3d
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialSignal
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot

/** The orbiter under the main panel in Full Space: back to Home Space, and the terrain map. */
@Composable
private fun FullSpaceOrbiter(onToggleMap: () -> Unit, extra: @Composable () -> Unit) {
    // The main panel keeps its Home Space size; sizing it resizes the window and recreates the activity.
    Orbiter(position = OrbiterPosition.BottomCenter()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SpaceToggle(inFullSpace = true)
            // XrTargetSize: Android XR's pointer target, above Material's 48dp.
            FilledTonalIconButton(onClick = onToggleMap, modifier = Modifier.size(XrTargetSize)) {
                Icon(MeshtasticIcons.Map, contentDescription = stringResource(Res.string.xr_terrain_map))
            }
            extra()
        }
    }
}

/**
 * Hosts the app on Android XR. In Full Space the activity's window is the main panel, with an orbiter below it to go
 * back, and a message that arrives sounds a cue; in Home Space it draws as usual with a button to enter Full Space. Off
 * XR it is just [content].
 */
@Composable
fun SpatialShell(
    nodes: List<SpatialNodeSnapshot>,
    waypoints: List<SpatialWaypointSnapshot>,
    imagery: List<TerrainImagery>,
    buildings: TerrainBuildingSource?,
    route: TerrainRoute?,
    contourUnits: ContourUnits,
    buildDispatcher: CoroutineDispatcher,
    ioDispatcher: CoroutineDispatcher,
    terrainRegions: suspend () -> List<RegionTerrain>,
    frequencyMHz: Double,
    unreadMessages: UnreadMessages?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val spatial = LocalSpatialCapabilities.current.isSpatialUiEnabled
    val context = LocalContext.current
    val session = LocalSession.current
    val openAtLaunch = remember(context) { opensMapAtLaunch(context) }
    var mapShown by rememberSaveable { mutableStateOf(openAtLaunch) }
    if (openAtLaunch && session != null) RequestFullSpace(session)
    val tableAvailable by rememberArTableAvailable(context, spatial)
    var table by remember { mutableStateOf<Entity?>(null) }
    var tableShown by rememberSaveable { mutableStateOf(opensArTableAtLaunch(context)) }
    val rooms = remember(context, session) { if (session == null) emptyList() else cinemaRooms(cinemaDir(context)) }
    var roomIndex by rememberSaveable { mutableIntStateOf(NO_ROOM) }
    val focus = rememberNodeFocus(session) { mapShown = true }
    val openDeskTable = if (tableAvailable) ({ tableShown = true }) else null
    Box(modifier.fillMaxSize()) {
        // Off XR, the map's toolbar opens the table on the camera through this.
        CompositionLocalProvider(
            LocalOpenDeskTable provides openDeskTable,
            LocalDialogHost provides if (session != null) SpatialDialogHost else null,
            LocalShowNodeIn3d provides focus.show,
        ) {
            content()
        }
        // Outside the Full Space branch: its rooms stay loaded while the app is in Home Space.
        if (session != null) CinemaEnvironment(session, rooms.getOrNull(roomIndex))
        if (spatial) {
            FullSpaceOrbiter(onToggleMap = { mapShown = !mapShown }) {
                if (rooms.isNotEmpty()) CinemaButton(rooms.size, roomIndex) { roomIndex = it }
            }
            if (mapShown) {
                val made = if (openAtLaunch) debugNodes() else null
                SpatialTerrainMap(
                    made ?: nodes,
                    waypoints,
                    imagery,
                    buildings,
                    if (made === CITY) CITY_ROUTE else route,
                    contourUnits,
                    buildDispatcher,
                    terrainRegions,
                    focusNodeId = focus.nodeId,
                    onFocus = focus::clear,
                    onTable = { table = it },
                )
            }
            MessageCue(unreadMessages, ioDispatcher) { table }
        } else {
            HomeSpaceToggle()
            // On a phone the same table stands on a real surface, through the camera.
            if (tableShown && tableAvailable) {
                LockOrientationWhileShown()
                val made =
                    if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) debugNodes() else null
                ArTerrainTable(
                    made ?: nodes,
                    waypoints,
                    imagery,
                    buildings,
                    if (made === CITY) CITY_ROUTE else route,
                    contourUnits,
                    buildDispatcher,
                    terrainRegions,
                    frequencyMHz = frequencyMHz,
                    demo = made != null,
                    onDismiss = { tableShown = false },
                )
            }
        }
    }
}

/** The node "Show in 3D" asked for, until the map has centered on it. [show] is null without an XR session. */
@Stable
private class NodeFocus(private val state: MutableState<Long?>, val show: ((Int) -> Unit)?) {
    val nodeId: Long?
        get() = state.value

    fun clear() {
        state.value = null
    }
}

/** [NodeFocus.show] keeps the node asked for, calls [onShow] to open the map and enters Full Space. */
@Composable
private fun rememberNodeFocus(session: Session?, onShow: () -> Unit): NodeFocus {
    val state = rememberSaveable { mutableStateOf<Long?>(null) }
    val shown by rememberUpdatedState(onShow)
    return remember(session) {
        val show = session?.let { xr ->
            { nodeNum: Int ->
                state.value = nodeNum.toLong()
                shown()
                xr.scene.requestFullSpace()
            }
        }
        NodeFocus(state, show)
    }
}

/**
 * Whether the table can stand on the camera: off Android XR, on a device ARCore does not rule out. Stays false while
 * ARCore is still checking the device, and asks again until it knows.
 */
@Composable
private fun rememberArTableAvailable(context: Context, spatial: Boolean): State<Boolean> =
    produceState(initialValue = false, context, spatial) {
        if (spatial) return@produceState
        val arCore = ArCoreApk.getInstance()
        var availability = arCore.checkAvailability(context)
        while (availability.isTransient) {
            delay(ARCORE_RECHECK_MILLIS)
            availability = arCore.checkAvailability(context)
        }
        value = !availability.isUnsupported
    }

private const val ARCORE_RECHECK_MILLIS = 200L
internal const val NO_ROOM = -1

/** The button that enters Full Space, in the window's bottom start corner. */
@Composable
private fun BoxScope.HomeSpaceToggle() {
    SpaceToggle(inFullSpace = false, modifier = Modifier.align(Alignment.BottomStart).safeDrawingPadding().padding(16.dp))
}

/** Enters Full Space once for [session]. */
@Composable
private fun RequestFullSpace(session: Session) {
    DisposableEffect(session) {
        session.scene.requestFullSpace()
        onDispose {}
    }
}

/** Keeps the AR session on screen when the phone turns, and restores the host's orientation on exit. */
@Composable
private fun LockOrientationWhileShown() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val activity = context.findActivity()
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        onDispose { if (activity != null && previous != null) activity.requestedOrientation = previous }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Opens the terrain table on the camera, for a phone's map toolbar: null on Android XR, where the orbiter's map button
 * opens it beside the panel, on unsupported ARCore devices, and outside [SpatialShell].
 */
@Suppress("CompositionLocalAllowlist") // Platform capability, matching core:ui map providers.
val LocalOpenDeskTable = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Elevates dialogs in Full Space; [SpatialDialog] opens a plain window in Home Space. */
private val SpatialDialogHost: DialogHost = { onDismissRequest, properties, content ->
    // SpatialDialog remembers its first content lambda with no key; read the latest through state.
    val currentContent by rememberUpdatedState(content)
    SpatialDialog(
        onDismissRequest = onDismissRequest,
        properties =
        SpatialDialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            usePlatformDefaultWidth = properties.usePlatformDefaultWidth,
        ),
        content = { currentContent() },
    )
}

/** Draws nothing without an XR session, so phones and tablets never see it. */
@Composable
private fun SpaceToggle(inFullSpace: Boolean, modifier: Modifier = Modifier) {
    val session = LocalSession.current ?: return
    val label = stringResource(if (inFullSpace) Res.string.xr_home_space else Res.string.xr_full_space)
    FilledTonalIconButton(
        onClick = { if (inFullSpace) session.scene.requestHomeSpace() else session.scene.requestFullSpace() },
        // XrTargetSize: Android XR's pointer target, above Material's 48dp.
        modifier = modifier.size(XrTargetSize),
    ) {
        Icon(
            imageVector = if (inFullSpace) MeshtasticIcons.CloseFullscreen else MeshtasticIcons.OpenInFull,
            contentDescription = label,
        )
    }
}

/**
 * For emulator checks, where nothing can press an orbiter: on a debuggable build, `adb shell setprop log.tag.MeshXrMap
 * DEBUG` opens the terrain map in Full Space at launch.
 */
internal fun opensMapAtLaunch(context: Context): Boolean =
    context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 && Log.isLoggable("MeshXrMap", Log.DEBUG)

/** Made-up nodes in place of the mesh, when one of the switches below is set on top of the map hook. */
internal fun debugNodes(): List<SpatialNodeSnapshot>? = when {
    Log.isLoggable("MeshXrPeaks", Log.DEBUG) -> PEAKS
    Log.isLoggable("MeshXrCity", Log.DEBUG) -> CITY
    else -> null
}

private val GOOD = SpatialSignal.GOOD
private val BAD = SpatialSignal.BAD

/** `log.tag.MeshXrCity DEBUG`: downtown Seattle, a circle small enough for a downloaded basemap's buildings. */
internal val CITY =
    listOf(
        city(1, 47.6062, -122.3321, "DOWN", 0xFF7886EE).copy(isConnectedRadio = true),
        city(2, 47.6205, -122.3493, "NDL", 0xFFF2C14E).copy(hopsAway = 0, signal = GOOD),
        city(3, 47.5952, -122.3316, "STA", 0xFF2A9D8F).copy(hopsAway = 0, signal = BAD),
        city(4, 47.6131, -122.3166, "CAPH", 0xFF8E3B8C).copy(hopsAway = 1, isInfrastructure = true),
    )

/** A made-up node in a color of its own, as a real node's number gives it one. */
private fun city(id: Long, latitude: Double, longitude: Double, name: String, color: Long) =
    SpatialNodeSnapshot(id, LatLon(latitude, longitude), shortName = name, color = color.toInt())

/** A trace route over [CITY]: out by way of NDL to CAPH, and straight back. */
internal val CITY_ROUTE = TerrainRoute(forward = listOf(1, 2, 4), back = listOf(4, 1))

/** `log.tag.MeshXrPeaks DEBUG`: around Mount Rainier, to check relief, towers and links on ground that has some. */
private val PEAKS =
    listOf(
        SpatialNodeSnapshot(1, LatLon(46.786, -121.735), isConnectedRadio = true, shortName = "PARA"),
        SpatialNodeSnapshot(2, LatLon(46.835, -121.731), shortName = "MUIR", hopsAway = 0, signal = SpatialSignal.GOOD),
        SpatialNodeSnapshot(3, LatLon(46.914, -121.642), shortName = "SUNR", hopsAway = 0, signal = SpatialSignal.FAIR),
        SpatialNodeSnapshot(
            4,
            LatLon(46.935, -121.474),
            shortName = "CRYS",
            hopsAway = 0,
            signal = SpatialSignal.BAD,
            isInfrastructure = true,
        ),
        SpatialNodeSnapshot(5, LatLon(46.759, -122.031), shortName = "ASHF", hopsAway = 1, color = 0xFF3D7BE0.toInt()),
        SpatialNodeSnapshot(6, LatLon(46.606, -121.671), shortName = "PACK", hopsAway = 2, isOnline = false),
        SpatialNodeSnapshot(7, LatLon(47.204, -121.991), shortName = "ENUM", hopsAway = 1, isInfrastructure = true),
        SpatialNodeSnapshot(8, LatLon(46.867, -122.266), shortName = "EATN", hopsAway = 2, color = 0xFFB04CD9.toInt()),
    )

/** The pointer target Android XR recommends, above Material's 48 dp minimum. */
internal val XrTargetSize = 56.dp
