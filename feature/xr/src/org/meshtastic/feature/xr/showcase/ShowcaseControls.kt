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
package org.meshtastic.feature.xr.showcase

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.xr_showcase_allow_surfaces
import org.meshtastic.core.resources.xr_showcase_dim
import org.meshtastic.core.resources.xr_showcase_hide_app
import org.meshtastic.core.resources.xr_showcase_leave
import org.meshtastic.core.resources.xr_showcase_next_page
import org.meshtastic.core.resources.xr_showcase_not_shown
import org.meshtastic.core.resources.xr_showcase_offline
import org.meshtastic.core.resources.xr_showcase_online
import org.meshtastic.core.resources.xr_showcase_open_in_app
import org.meshtastic.core.resources.xr_showcase_previous_page
import org.meshtastic.core.resources.xr_showcase_rack_page
import org.meshtastic.core.resources.xr_showcase_radios
import org.meshtastic.core.resources.xr_showcase_seated
import org.meshtastic.core.resources.xr_showcase_show_app
import org.meshtastic.core.resources.xr_showcase_standing
import org.meshtastic.core.resources.xr_showcase_surfaces_denied
import org.meshtastic.core.resources.xr_showcase_title
import org.meshtastic.core.ui.icon.KeyboardArrowLeft
import org.meshtastic.core.ui.icon.KeyboardArrowRight
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.showcase.ShowcaseModelCard
import org.meshtastic.core.ui.showcase.ShowcaseModelCardState
import org.meshtastic.feature.xr.rememberFollowingSliderState

/** The node picked on the rack, as its card shows it. */
internal data class ShowcaseNodeCard(val id: Long, val name: String, val isOnline: Boolean)

/** What the control panel shows. */
internal data class ShowcaseControlsModel(
    val radios: Int,
    val notShown: Int,
    val page: Int,
    val pageCount: Int,
    /** Null when the room is on real surfaces, which a setback would pull the pieces off. */
    val seated: Boolean?,
    val appShown: Boolean,
    /** Null when the system does not let the app set passthrough. */
    val dim: Float?,
    /** The room permission was refused, so the fallback room stands in; offers a way to ask again. */
    val surfacesDenied: Boolean,
    val node: ShowcaseNodeCard?,
    val model: ShowcaseModelCardState?,
)

/** The actions behind the control panel. */
internal class ShowcaseControlsActions(
    val onPage: (Int) -> Unit,
    val onSeated: (Boolean) -> Unit,
    val onAppShown: (Boolean) -> Unit,
    val onDim: (Float) -> Unit,
    val onAskSurfaces: () -> Unit,
    val onOpenNode: (Long) -> Unit,
    val onCloseCards: () -> Unit,
    val onLeave: () -> Unit,
)

/**
 * The control panel by the front table: the radio count, rack pages, posture, the app window, dimming and the cards.
 */
@Composable
internal fun ShowcaseControls(model: ShowcaseControlsModel, actions: ShowcaseControlsActions) {
    Surface(Modifier.fillMaxSize(), shape = MaterialTheme.shapes.large) {
        Column(
            Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.xr_showcase_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextButton(onClick = actions.onLeave, modifier = Modifier.heightIn(min = TARGET)) {
                    Text(stringResource(Res.string.xr_showcase_leave))
                }
            }
            RadioCount(model.radios, model.notShown)
            if (model.pageCount > 1) RackPager(model.page, model.pageCount, actions.onPage)
            Settings(model, actions)
            if (model.surfacesDenied) SurfacesDenied(actions.onAskSurfaces)
            model.node?.let { NodeCard(it, actions) }
            model.model?.let { ShowcaseModelCard(it, onClose = actions.onCloseCards) }
        }
    }
}

@Composable
private fun RadioCount(radios: Int, notShown: Int) {
    val count = stringResource(Res.string.xr_showcase_radios, radios)
    val text = if (notShown > 0) count + " · " + stringResource(Res.string.xr_showcase_not_shown, notShown) else count
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun RackPager(page: Int, pageCount: Int, onPage: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onPage(page - 1) }, enabled = page > 0, modifier = Modifier.size(TARGET)) {
            Icon(MeshtasticIcons.KeyboardArrowLeft, stringResource(Res.string.xr_showcase_previous_page))
        }
        Text(stringResource(Res.string.xr_showcase_rack_page, page + 1, pageCount))
        IconButton(onClick = { onPage(page + 1) }, enabled = page < pageCount - 1, modifier = Modifier.size(TARGET)) {
            Icon(MeshtasticIcons.KeyboardArrowRight, stringResource(Res.string.xr_showcase_next_page))
        }
    }
}

@Composable
private fun Settings(model: ShowcaseControlsModel, actions: ShowcaseControlsActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsRow(model, actions)
        model.dim?.let { dim ->
            Text(stringResource(Res.string.xr_showcase_dim), style = MaterialTheme.typography.labelLarge)
            val state = rememberFollowingSliderState(value = dim)
            Slider(state = state, onValueChange = actions.onDim, modifier = Modifier.heightIn(min = TARGET))
        }
    }
}

@Composable
private fun SettingsRow(model: ShowcaseControlsModel, actions: ShowcaseControlsActions) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        model.seated?.let { seated ->
            FilterChip(
                selected = seated,
                onClick = { actions.onSeated(true) },
                label = { Text(stringResource(Res.string.xr_showcase_seated)) },
                modifier = Modifier.heightIn(min = TARGET),
            )
            FilterChip(
                selected = !seated,
                onClick = { actions.onSeated(false) },
                label = { Text(stringResource(Res.string.xr_showcase_standing)) },
                modifier = Modifier.heightIn(min = TARGET),
            )
        }
        TextButton(onClick = { actions.onAppShown(!model.appShown) }, modifier = Modifier.heightIn(min = TARGET)) {
            val label = if (model.appShown) Res.string.xr_showcase_hide_app else Res.string.xr_showcase_show_app
            Text(stringResource(label))
        }
    }
}

@Composable
private fun SurfacesDenied(onAsk: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.xr_showcase_surfaces_denied), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = onAsk, modifier = Modifier.heightIn(min = TARGET)) {
            Text(stringResource(Res.string.xr_showcase_allow_surfaces))
        }
    }
}

@Composable
private fun NodeCard(node: ShowcaseNodeCard, actions: ShowcaseControlsActions) {
    Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(node.name, style = MaterialTheme.typography.titleMedium)
            val status = if (node.isOnline) Res.string.xr_showcase_online else Res.string.xr_showcase_offline
            Text(stringResource(status), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { actions.onOpenNode(node.id) }, modifier = Modifier.heightIn(min = TARGET)) {
                    Text(stringResource(Res.string.xr_showcase_open_in_app))
                }
                TextButton(onClick = actions.onCloseCards, modifier = Modifier.heightIn(min = TARGET)) {
                    Text(stringResource(Res.string.close))
                }
            }
        }
    }
}

private val TARGET = 56.dp
