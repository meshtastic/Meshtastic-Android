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
@file:OptIn(ExperimentalMaterial3Api::class)

package org.meshtastic.feature.coverage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.util.primaryChannel
import org.meshtastic.core.model.util.toDistanceString
import org.meshtastic.core.model.util.toElevationString
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.loading
import org.meshtastic.core.resources.map_line_of_sight
import org.meshtastic.core.resources.map_line_of_sight_from
import org.meshtastic.core.resources.map_line_of_sight_hint
import org.meshtastic.core.resources.map_line_of_sight_to
import org.meshtastic.core.resources.site_planner_terrain_credit
import org.meshtastic.core.resources.xr_link_blocked
import org.meshtastic.core.resources.xr_link_clear
import org.meshtastic.core.resources.xr_link_details
import org.meshtastic.core.resources.xr_link_marginal
import org.meshtastic.core.resources.xr_link_unknown
import org.meshtastic.core.ui.theme.StatusColors.StatusGreen
import org.meshtastic.core.ui.theme.StatusColors.StatusRed
import org.meshtastic.core.ui.theme.StatusColors.StatusYellow
import org.meshtastic.core.ui.util.LocalMeasurementSystem
import org.meshtastic.feature.map.SharedMapViewModel
import org.meshtastic.feature.map.component.SitePlannerParams
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.LinkChartColors
import org.meshtastic.feature.map.terrain.spatial.LinkChartLabels
import org.meshtastic.feature.map.terrain.spatial.LinkEnd
import org.meshtastic.feature.map.terrain.spatial.LinkProfile
import org.meshtastic.feature.map.terrain.spatial.LinkProfileChart
import org.meshtastic.feature.map.terrain.spatial.LinkVerdict
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.Config
import kotlin.math.roundToInt

/**
 * The line of sight check every map host shares: a sheet that picks two nodes with a position, then shows the ground
 * between them, the line between their antennas and the first Fresnel zone around it, with a verdict.
 *
 * [nodes] are the nodes with a position. [profiler] reads the terrain, as [rememberLinkProfiler] does. Antenna heights
 * are estimates, as a node reports none: a router or a base stands on a taller mast than any other node.
 */
@Composable
fun LinkProfileHost(
    nodes: List<Node>,
    ourNode: Node?,
    channelSet: ChannelSet?,
    profiler: LinkProfiler,
    onDismiss: () -> Unit,
) {
    val placed = remember(nodes) { nodes.sortedBy { it.effectiveLongName.lowercase() } }
    var fromNum by rememberSaveable { mutableStateOf(ourNode?.num) }
    var toNum by rememberSaveable { mutableStateOf<Int?>(null) }
    val from = placed.firstOrNull { it.num == fromNum }
    val to = placed.firstOrNull { it.num == toNum }
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier =
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(SPACING),
        ) {
            Text(
                text = stringResource(Res.string.map_line_of_sight),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            NodeField(Res.string.map_line_of_sight_from, placed, from) { fromNum = it.num }
            NodeField(Res.string.map_line_of_sight_to, placed, to) { toNum = it.num }
            LinkResult(linkBetween(from, to), channelSet.linkFrequencyMHz(), profiler)
            Text(
                text = stringResource(Res.string.site_planner_terrain_credit),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** [LinkProfileHost] between the nodes the shared map holds a position for, with [offlineTerrain] to fall back on. */
@Composable
fun SharedMapLinkProfile(
    offlineTerrain: List<RegionTerrain>,
    onDismiss: () -> Unit,
    viewModel: SharedMapViewModel = metroViewModel(),
) {
    val nodes by viewModel.nodesWithPosition.collectAsStateWithLifecycle()
    val ourNode by viewModel.ourNodeInfo.collectAsStateWithLifecycle()
    val channelSet by viewModel.channelSet.collectAsStateWithLifecycle()
    LinkProfileHost(nodes, ourNode, channelSet, rememberLinkProfiler(offlineTerrain), onDismiss)
}

/** Works out a link's profile over real terrain. */
typealias LinkProfiler = suspend (from: LinkEnd, to: LinkEnd, frequencyMHz: Double) -> LinkProfile

/** The two ends to check, null until two different nodes are chosen. */
internal fun linkBetween(from: Node?, to: Node?): Pair<LinkEnd, LinkEnd>? =
    if (from == null || to == null || from.num == to.num) null else from.linkEnd() to to.linkEnd()

private fun Node.linkEnd(): LinkEnd =
    LinkEnd(LatLon(latitude, longitude), LinkEnd.mastMeters(user.role in INFRASTRUCTURE_ROLES))

/** The frequency the link is checked at: the primary channel's, or the planner's default with no radio connected. */
internal fun ChannelSet?.linkFrequencyMHz(): Double =
    this?.primaryChannel?.frequencyPlan?.frequencyMHz?.toDouble()?.takeIf { it > 0.0 }
        ?: SitePlannerParams.DEFAULT_TX_FREQ_MHZ

private sealed interface LinkState {
    data object Idle : LinkState

    data object Loading : LinkState

    data object Failed : LinkState

    class Ready(val profile: LinkProfile) : LinkState
}

@Composable
private fun LinkResult(ends: Pair<LinkEnd, LinkEnd>?, frequencyMHz: Double, profiler: LinkProfiler) {
    val state by
        produceState<LinkState>(LinkState.Idle, ends, frequencyMHz, profiler) {
            value = if (ends == null) LinkState.Idle else LinkState.Loading
            if (ends != null) {
                value =
                    try {
                        LinkState.Ready(profiler(ends.first, ends.second, frequencyMHz))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                        // Whatever the terrain fetch threw, the sheet says elevation is unavailable. Its message can
                        // name the tile, which is where the nodes are, so only its type is logged.
                        Logger.withTag("LinkProfile").w { "Link profile failed: ${e::class.simpleName}" }
                        LinkState.Failed
                    }
            }
        }
    Column(verticalArrangement = Arrangement.spacedBy(SPACING)) {
        when (val shown = state) {
            LinkState.Idle -> Note(stringResource(Res.string.map_line_of_sight_hint))

            LinkState.Loading -> {
                Note(stringResource(Res.string.loading))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            LinkState.Failed -> Verdict(LinkVerdict.Unknown)

            is LinkState.Ready -> ProfileCard(shown.profile)
        }
    }
}

@Composable
private fun ColumnScope.ProfileCard(profile: LinkProfile) {
    val system = LocalMeasurementSystem.current
    Verdict(profile.verdict)
    Note(
        stringResource(
            Res.string.xr_link_details,
            profile.distanceMeters.roundToInt().toDistanceString(system),
            NumberFormatter.format(profile.frequencyMHz, 0),
        ),
    )
    if (profile.hasTerrain) {
        val scheme = MaterialTheme.colorScheme
        LinkProfileChart(
            profile = profile,
            labels =
            remember(system) {
                LinkChartLabels(
                    height = { it.roundToInt().toElevationString(system) },
                    distance = { it.roundToInt().toDistanceString(system) },
                )
            },
            colors =
            LinkChartColors(
                ground = scheme.outlineVariant,
                zone = scheme.primary.copy(alpha = ZONE_ALPHA),
                line = scheme.onSurface,
                marginal = scheme.StatusYellow,
                blocked = scheme.StatusRed,
            ),
            modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT),
        )
    }
}

@Composable
private fun Verdict(verdict: LinkVerdict) {
    val scheme = MaterialTheme.colorScheme
    val (label, color) =
        when (verdict) {
            LinkVerdict.Clear -> Res.string.xr_link_clear to scheme.StatusGreen
            LinkVerdict.Marginal -> Res.string.xr_link_marginal to scheme.StatusYellow
            LinkVerdict.Blocked -> Res.string.xr_link_blocked to scheme.StatusRed
            LinkVerdict.Unknown -> Res.string.xr_link_unknown to scheme.outline
        }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        VerdictDot(color)
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun VerdictDot(color: Color) {
    Box(Modifier.size(DOT_SIZE).background(color, CircleShape))
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun NodeField(label: StringResource, nodes: List<Node>, chosen: Node?, onChoose: (Node) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = chosen?.effectiveLongName.orEmpty(),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(label)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            nodes.forEach { node ->
                DropdownMenuItem(
                    text = { Text(node.effectiveLongName) },
                    onClick = {
                        onChoose(node)
                        expanded = false
                    },
                )
            }
        }
    }
}

/** The roles taken to stand on a tower's mast, as the spatial map's towers are. */
private val INFRASTRUCTURE_ROLES =
    setOf(
        Config.DeviceConfig.Role.ROUTER,
        Config.DeviceConfig.Role.ROUTER_LATE,
        Config.DeviceConfig.Role.REPEATER,
        Config.DeviceConfig.Role.CLIENT_BASE,
    )

private const val ZONE_ALPHA = 0.25f
private val CHART_HEIGHT = 180.dp
private val DOT_SIZE = 12.dp
private val SPACING = 12.dp
