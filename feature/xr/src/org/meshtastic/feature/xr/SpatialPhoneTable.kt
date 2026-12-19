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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.google.ar.core.ArCoreApk
import kotlinx.coroutines.delay

/** On a phone, the terrain table on a real surface through the camera, on made-up nodes in a debuggable build. */
@Composable
internal fun SpatialPhoneTable(inputs: SpatialShellInputs, onDismiss: () -> Unit) {
    val context = LocalContext.current
    LockOrientationWhileShown()
    val made = if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) debugNodes() else null
    ArTerrainTable(
        made ?: inputs.nodes,
        inputs.waypoints,
        inputs.imagery,
        inputs.buildings,
        if (made === CITY) CITY_ROUTE else inputs.route,
        inputs.contourUnits,
        inputs.buildDispatcher,
        inputs.terrainRegions,
        if (made == null) inputs.meshLinks else emptyList(),
        frequencyMHz = inputs.frequencyMHz,
        demo = made != null,
        onDismiss = onDismiss,
    )
}

/**
 * Whether the table can stand on the camera: off Android XR, on a device ARCore does not rule out. Stays false while
 * ARCore is still checking the device, and asks again until it knows.
 */
@Composable
internal fun rememberArTableAvailable(context: Context, spatial: Boolean): State<Boolean> =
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
