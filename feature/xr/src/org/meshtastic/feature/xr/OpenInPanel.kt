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

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.xr.compose.platform.LocalSession
import androidx.xr.compose.platform.LocalSpatialCapabilities
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.navigation.DockedPanels
import org.meshtastic.core.navigation.NotificationDeepLinks
import org.meshtastic.core.navigation.PanelHost
import org.meshtastic.core.navigation.PanelTarget
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_panel_open_map
import org.meshtastic.feature.xr.di.rememberXrAccessors

/** Full Space docks every screen; Home Space opens chat in the bubble activity and the rest in the window activity. */
fun placementFor(target: PanelTarget, fullSpace: Boolean): PanelPlacement = when {
    fullSpace -> PanelPlacement.DOCKED_PANEL
    target is PanelTarget.Chat -> PanelPlacement.BUBBLE_WINDOW
    else -> PanelPlacement.APP_WINDOW
}

/** Starts [target] in a new task of its own, which Home Space shows as a window; the deep link restores it. */
fun windowIntent(context: Context, target: PanelTarget, placement: PanelPlacement): Intent {
    val activity = if (placement == PanelPlacement.BUBBLE_WINDOW) BUBBLE_ACTIVITY else WINDOW_ACTIVITY
    return Intent(Intent.ACTION_VIEW, Uri.parse(NotificationDeepLinks.uri(target.deepLinkPath)))
        .setClassName(context, activity)
        .addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
        )
}

/**
 * Whether the app has an XR session and is in Full Space, kept by [TrackXrSpace] for the XR panel opener, which lives
 * outside composition.
 */
@SingleIn(AppScope::class)
@Inject
class XrSpace {
    val session: MutableState<Boolean> = mutableStateOf(false)
    val fullSpace: MutableState<Boolean> = mutableStateOf(false)
}

/** Keeps [XrSpace] current; the spatial shell calls it once. */
@Composable
fun TrackXrSpace() {
    val session = LocalSession.current != null
    val fullSpace = LocalSpatialCapabilities.current.isSpatialUiEnabled
    val space = rememberXrAccessors().xrSpace
    SideEffect {
        space.session.value = session
        space.fullSpace.value = session && fullSpace
    }
}

/** Docks the 2D map beside the table, for the Full Space orbiter. */
@Composable
fun OpenMapPanelButton(modifier: Modifier = Modifier, panels: DockedPanels = PanelHost.docked) {
    FilledTonalButton(onClick = { panels.open(PanelTarget.Map) }, modifier = modifier.heightIn(min = XrTargetSize)) {
        Text(stringResource(Res.string.xr_panel_open_map))
    }
}

internal const val BUBBLE_ACTIVITY = "org.meshtastic.app.BubbleActivity"
internal const val WINDOW_ACTIVITY = "org.meshtastic.app.xr.XrWindowActivity"

/** Where "open in a panel" puts a screen. */
enum class PanelPlacement {
    /** A panel docked around the table, in Full Space. */
    DOCKED_PANEL,

    /** The conversation bubble's activity, its own Home Space window. */
    BUBBLE_WINDOW,

    /** The app's window activity, its own Home Space window. */
    APP_WINDOW,
}
