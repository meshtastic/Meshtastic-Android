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
package org.meshtastic.feature.map.maplibre.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.filterIsInstance
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.map.MapEvent
import org.maplibre.compose.map.MapState
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.map_render_failed
import org.meshtastic.core.resources.map_render_failed_no_direct3d
import org.meshtastic.core.resources.map_render_failed_no_vulkan_device
import org.meshtastic.core.resources.map_render_failed_other
import org.meshtastic.core.resources.map_render_failed_vulkan_import
import org.meshtastic.core.ui.icon.ErrorOutline
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.map.maplibre.MapRenderFailureCause
import org.meshtastic.feature.map.maplibre.MapRenderFailures
import org.meshtastic.feature.map.maplibre.mapRenderFailureCause

/**
 * Covers [mapState]'s map with [MapRenderFailed] once its surface has failed.
 *
 * The failure is process-wide, so a map clears it when it starts and again when it draws a frame; a later map that
 * renders never shows an earlier map's error.
 */
@Composable
internal fun BoxScope.MapRenderFailureOverlay(mapState: MapState) {
    LaunchedEffect(mapState) {
        MapRenderFailures.clear()
        mapState.events.filterIsInstance<MapEvent.FrameRendered>().collect { MapRenderFailures.clear() }
    }
    val failure by MapRenderFailures.latest.collectAsStateWithLifecycle()
    failure?.let { MapRenderFailed(it, Modifier.matchParentSize().background(MaterialTheme.colorScheme.surface)) }
}

/** What stopped the map, with the one fix that usually helps and the raw error to paste into a report. */
@Composable
internal fun MapRenderFailed(error: Throwable, modifier: Modifier = Modifier) {
    val detail =
        when (mapRenderFailureCause(error)) {
            MapRenderFailureCause.NotDirect3D -> Res.string.map_render_failed_no_direct3d
            MapRenderFailureCause.NoMatchingVulkanDevice -> Res.string.map_render_failed_no_vulkan_device
            MapRenderFailureCause.VulkanImportUnsupported -> Res.string.map_render_failed_vulkan_import
            MapRenderFailureCause.Other -> Res.string.map_render_failed_other
        }
    Column(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = MeshtasticIcons.ErrorOutline,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.outlineVariant,
        )
        Text(
            text = stringResource(Res.string.map_render_failed),
            modifier = Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(detail),
            modifier = Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.outline,
        )
        SelectionContainer(modifier = Modifier.padding(top = 16.dp)) {
            Text(
                text = error.toString(),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}
