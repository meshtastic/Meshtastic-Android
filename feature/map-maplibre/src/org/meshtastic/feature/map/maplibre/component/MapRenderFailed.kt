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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.maplibre.compose.map.MapState
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.map_render_failed
import org.meshtastic.core.resources.map_render_failed_no_vulkan_device
import org.meshtastic.core.resources.map_render_failed_other
import org.meshtastic.core.resources.map_render_failed_renderer
import org.meshtastic.core.resources.map_render_failed_vulkan_import
import org.meshtastic.core.ui.icon.ErrorOutline
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.theme.LocalMonospaceFontFamily
import org.meshtastic.feature.map.component.MapEngineUnavailable
import org.meshtastic.feature.map.maplibre.MapRenderFailureCause
import org.meshtastic.feature.map.maplibre.MapRenderFailures
import org.meshtastic.feature.map.maplibre.mapRenderFailureCause

/**
 * Covers [mapState]'s map with [MapRenderFailed] once its surface has failed.
 *
 * The failure is process-wide, since a renderer failure belongs to the window and not one map, so every map composed
 * before it shows it, and none composed after does. The baseline is read during composition because a host that cannot
 * be created fails while the map attaches, before any effect runs.
 */
@Composable
internal fun BoxScope.MapRenderFailureOverlay(mapState: MapState) {
    val baseline = remember(mapState) { MapRenderFailures.latest.value?.serial ?: 0L }
    val failure by MapRenderFailures.latest.collectAsStateWithLifecycle()
    failure
        ?.takeIf { it.serial > baseline }
        ?.let {
            MapRenderFailed(
                cause = mapRenderFailureCause(it.error),
                report = failureReport(it.error),
                modifier = Modifier.matchParentSize().background(MaterialTheme.colorScheme.surface),
            )
        }
}

/** Why no map can draw here: a missing engine first, since nothing else works without it, then [rendererMismatch]. */
@Composable
internal fun MapCannotDraw(engineAvailable: Boolean, rendererMismatch: String?, modifier: Modifier = Modifier) {
    if (!engineAvailable || rendererMismatch == null) {
        MapEngineUnavailable(modifier)
    } else {
        MapRenderFailed(MapRenderFailureCause.UnexpectedRenderer, rendererMismatch, modifier)
    }
}

/**
 * What stopped the map and the one fix that usually helps. [report] is the raw diagnostic to paste into a bug report,
 * shown untranslated like the library error it usually is.
 */
@Composable
internal fun MapRenderFailed(cause: MapRenderFailureCause, report: String, modifier: Modifier = Modifier) {
    val detail =
        when (cause) {
            MapRenderFailureCause.UnexpectedRenderer -> Res.string.map_render_failed_renderer
            MapRenderFailureCause.NoMatchingVulkanDevice -> Res.string.map_render_failed_no_vulkan_device
            MapRenderFailureCause.VulkanImportUnsupported -> Res.string.map_render_failed_vulkan_import
            MapRenderFailureCause.Other -> Res.string.map_render_failed_other
        }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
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
                text = report,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = LocalMonospaceFontFamily.current,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

private const val MAX_CAUSES_SHOWN = 4

/** The error and its causes, the way a JVM stack trace chains them. */
private fun failureReport(error: Throwable): String =
    generateSequence(error) { it.cause }.take(MAX_CAUSES_SHOWN).joinToString("\ncaused by ")
