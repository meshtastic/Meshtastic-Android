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
package org.meshtastic.app.node.component

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MapsComposeExperimentalApi
import com.google.maps.android.compose.MarkerComposable
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import org.meshtastic.app.map.ActivityLifecycle
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.util.precisionRadiusMetersOrNull
import org.meshtastic.core.ui.component.NodeChip
import org.meshtastic.core.ui.util.LocalTvMode

private const val DEFAULT_ZOOM = 15f

@Composable
fun InlineMap(node: Node, modifier: Modifier = Modifier) {
    ActivityLifecycle { InlineGoogleMap(node, modifier) }
}

@OptIn(MapsComposeExperimentalApi::class)
@Composable
private fun InlineGoogleMap(node: Node, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val mapColorScheme =
        when (dark) {
            true -> ComposeMapColorScheme.DARK
            else -> ComposeMapColorScheme.LIGHT
        }
    key(node.num) {
        val location = LatLng(node.latitude, node.longitude)
        val cameraState = rememberCameraPositionState {
            position = CameraPosition.fromLatLngZoom(location, DEFAULT_ZOOM)
        }
        // Follow live position updates. Guarded on the current target so the initial composition, which
        // rememberCameraPositionState has already centred, doesn't animate to where the camera sits.
        LaunchedEffect(node.latitude, node.longitude) {
            if (cameraState.position.target != location) {
                cameraState.animate(CameraUpdateFactory.newLatLng(location))
            }
        }

        GoogleMap(
            mapColorScheme = mapColorScheme,
            modifier = modifier,
            uiSettings =
            MapUiSettings(
                // Native zoom buttons inside the map view are unreachable by D-pad on a TV.
                zoomControlsEnabled = !LocalTvMode.current,
                mapToolbarEnabled = false,
                compassEnabled = false,
                myLocationButtonEnabled = false,
                rotationGesturesEnabled = false,
                scrollGesturesEnabled = false,
                tiltGesturesEnabled = false,
                zoomGesturesEnabled = false,
            ),
            cameraPositionState = cameraState,
        ) {
            // Null when the position is not degraded. This used to call a formula that answers for every input and
            // then guard with `> 0`, which an undegraded position passes — drawing a circle ~23,905 km across.
            val precisionMeters = precisionRadiusMetersOrNull(node.position.precision_bits)
            val latLng = LatLng(node.latitude, node.longitude)
            if (precisionMeters != null) {
                Circle(
                    center = latLng,
                    radius = precisionMeters,
                    fillColor = Color(node.colors.second).copy(alpha = 0.2f),
                    strokeColor = Color(node.colors.second),
                    strokeWidth = 2f,
                )
            }
            MarkerComposable(state = rememberUpdatedMarkerState(position = latLng)) { NodeChip(node = node) }
        }
    }
}
