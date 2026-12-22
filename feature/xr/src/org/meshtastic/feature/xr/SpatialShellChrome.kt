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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.xr.compose.platform.LocalSession
import androidx.xr.compose.spatial.Orbiter
import androidx.xr.compose.spatial.OrbiterPosition
import androidx.xr.runtime.Session
import androidx.xr.scenecore.scene
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_full_space
import org.meshtastic.core.resources.xr_home_space
import org.meshtastic.core.resources.xr_terrain_map
import org.meshtastic.core.ui.icon.CloseFullscreen
import org.meshtastic.core.ui.icon.Map
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.OpenInFull

/** [controls] in the orbiter under the main panel in Full Space. */
@Composable
internal fun FullSpaceOrbiter(controls: @Composable () -> Unit) {
    // The main panel keeps its Home Space size; sizing it resizes the window and recreates the activity.
    Orbiter(position = OrbiterPosition.BottomCenter()) { controls() }
}

/** The Full Space controls: back to Home Space, the terrain map, then [extra]. */
@Composable
internal fun FullSpaceControls(onToggleMap: () -> Unit, extra: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SpaceToggle(inFullSpace = true)
        // XrTargetSize: Android XR's pointer target, above Material's 48dp.
        FilledTonalIconButton(onClick = onToggleMap, modifier = Modifier.size(XrTargetSize)) {
            Icon(MeshtasticIcons.Map, contentDescription = stringResource(Res.string.xr_terrain_map))
        }
        extra()
    }
}

/** The button that enters Full Space, in the window's bottom start corner. */
@Composable
internal fun BoxScope.HomeSpaceToggle() {
    LocalSession.current?.let { XrDebugHomeSpace(it) }
    SpaceToggle(
        inFullSpace = false,
        modifier = Modifier.align(Alignment.BottomStart).safeDrawingPadding().padding(16.dp),
    )
}

/** Enters Full Space once for [session]. */
@Composable
internal fun RequestFullSpace(session: Session) {
    DisposableEffect(session) {
        session.scene.requestFullSpace()
        onDispose {}
    }
}

/** Draws nothing without an XR session, so phones and tablets never see it. */
@Composable
internal fun SpaceToggle(inFullSpace: Boolean, modifier: Modifier = Modifier) {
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
