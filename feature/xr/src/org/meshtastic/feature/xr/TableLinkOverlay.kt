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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.MeshEntity
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.common.util.formatString
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.map_line_of_sight
import org.meshtastic.core.resources.xr_table_link_hint
import org.meshtastic.core.resources.xr_table_link_hint_second
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.map.terrain.spatial.LinkChartColors
import org.meshtastic.feature.map.terrain.spatial.LinkChartLabels
import org.meshtastic.feature.map.terrain.spatial.LinkEnd
import org.meshtastic.feature.map.terrain.spatial.LinkProfile
import org.meshtastic.feature.map.terrain.spatial.LinkProfileChart
import org.meshtastic.feature.map.terrain.spatial.LinkVerdict
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.xr.di.rememberXrDispatchers

/**
 * Line of sight between two nodes picked on the table: a rod between their antennas in each stretch's verdict color,
 * and on the control panel the side view of the ground under it.
 */
internal object TableLinkOverlay : TableOverlay {
    @Composable override fun parts(): TableOverlayParts = parts(null)

    @Composable
    override fun parts(input: TableInput?): TableOverlayParts {
        val picks = input?.selection?.linkPicks
        // A new pair starts with no result. The same pair keeps its last one until it is read again, so the card does
        // not blink each time a node moves.
        var checked by remember(picks) { mutableStateOf<PlacedLink?>(null) }
        val nodes = input?.nodes.orEmpty()
        val ends = remember(picks, nodes) { linkEnds(picks, nodes) }
        val first = picks?.singleOrNull()?.let { id -> nodes.firstOrNull { it.id == id } }
        return TableOverlayParts(
            chip = {
                if (input != null) {
                    ToggleChip(stringResource(Res.string.map_line_of_sight), picks != null, input.selection::toggleLink)
                    if (picks != null) LinkPopup(first, ends, checked, input.units, input.selection::toggleLink)
                }
            },
            entities = { stage, ground ->
                if (stage != null && ground != null && input != null) {
                    LinkRod(stage, ground, ends?.takeIf { it.standOn(ground.circle) }, input.frequencyMHz) {
                        checked = it
                    }
                }
            },
        )
    }
}

/** The two picked nodes. */
internal class LinkEnds(val from: SpatialNodeSnapshot, val to: SpatialNodeSnapshot) {
    /** Whether both are inside [circle], the part of the map the table shows. */
    fun standOn(circle: SpatialCircle): Boolean = circle.contains(from.coordinate) && circle.contains(to.coordinate)
}

internal fun linkEnds(picks: List<Long>?, nodes: List<SpatialNodeSnapshot>): LinkEnds? {
    val found = picks.orEmpty().mapNotNull { id -> nodes.firstOrNull { it.id == id } }
    return if (found.size == 2) LinkEnds(found[0], found[1]) else null
}

private fun SpatialNodeSnapshot.linkEnd() = LinkEnd(coordinate, LinkEnd.mastMeters(isInfrastructure))

/** The rod between [ends] over [ground], rebuilt when an end moves or the ground is; [onLink] is told what it found. */
@Composable
private fun LinkRod(
    stage: TableStage,
    ground: Ground,
    ends: LinkEnds?,
    frequencyMHz: Double,
    onLink: (PlacedLink?) -> Unit,
) {
    val session = LocalSession.current ?: return
    val compute = rememberXrDispatchers().default
    val report by rememberUpdatedState(onLink)
    // Keyed on where the ends stand, not on the snapshots: a node heard again does not rebuild the rod.
    val from = ends?.from?.linkEnd()
    val to = ends?.to?.linkEnd()
    LaunchedEffect(session, stage, ground, from, to, frequencyMHz) {
        val built =
            if (from != null && to != null) {
                withContext(compute) {
                    val link = placedLink(ground.geometry, from, to, frequencyMHz)
                    link to linkMeshData(link)
                }
            } else {
                null
            }
        report(built?.first)
        val data = built?.second
        if (data != null && !stage.isGone) {
            // Nothing suspends between the mesh and the try: a cancel in between would leave nothing to close it.
            val mesh = createMesh(session, data)
            val rod = MeshEntity.create(session, mesh, listOf(stage.material), 0, Pose.Identity, stage.wheel)
            stage.hang(rod)
            try {
                awaitCancellation()
            } finally {
                stage.letGo(rod)
                destroy(emptyList(), listOf(mesh))
            }
        }
    }
}

/**
 * The check's card over the controls: what is left to pick after [first], then the verdict and the side view, which
 * wait while either end is off the table. That one covers the chip the check was started with, so it brings its own way
 * to [onClose] it.
 */
@Composable
private fun LinkPopup(
    first: SpatialNodeSnapshot?,
    ends: LinkEnds?,
    link: PlacedLink?,
    units: ContourUnits,
    onClose: () -> Unit,
) {
    Popup(alignment = Alignment.BottomCenter) {
        Surface(Modifier.widthIn(max = CARD_WIDTH), shape = MaterialTheme.shapes.extraLarge, tonalElevation = 3.dp) {
            Column(Modifier.padding(CARD_PADDING), verticalArrangement = Arrangement.spacedBy(CARD_SPACING)) {
                if (ends == null || link == null) {
                    val from = ends?.from ?: first
                    if (from != null) {
                        val to = ends?.to?.shortName ?: UNPICKED
                        Text(
                            formatString(linkPanelText(units).linkTitle, from.shortName, to),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    val hint =
                        if (first == null) Res.string.xr_table_link_hint else Res.string.xr_table_link_hint_second
                    Text(stringResource(hint))
                } else {
                    LinkCard(ends, link.profile, linkPanelText(units), onClose)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.LinkCard(ends: LinkEnds, profile: LinkProfile, labels: LinkPanelText, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(CARD_SPACING)) {
            Text(
                formatString(labels.linkTitle, ends.from.shortName, ends.to.shortName),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                labels.verdicts[profile.verdict.ordinal],
                style = MaterialTheme.typography.titleSmall,
                color = verdictColor(profile.verdict).toColor(),
            )
        }
        FilledTonalIconButton(onClick = onClose, modifier = Modifier.size(XrTargetSize)) {
            Icon(MeshtasticIcons.Close, contentDescription = stringResource(Res.string.close))
        }
    }
    Text(
        formatString(
            labels.linkDetails,
            labels.distance(profile.distanceMeters),
            NumberFormatter.format(profile.frequencyMHz, 0),
        ),
        style = MaterialTheme.typography.bodySmall,
        color = scheme.onSurfaceVariant,
    )
    // Made-up ground where the terrain did not load cannot hold up a side view.
    if (profile.hasTerrain) {
        LinkProfileChart(
            profile = profile,
            labels = remember(labels) { LinkChartLabels(labels::height, labels::distance) },
            colors =
            LinkChartColors(
                ground = scheme.outlineVariant,
                zone = scheme.primary.copy(alpha = ZONE_ALPHA),
                line = scheme.onSurface,
                marginal = verdictColor(LinkVerdict.Marginal).toColor(),
                blocked = verdictColor(LinkVerdict.Blocked).toColor(),
            ),
            modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT),
        )
    }
}

private fun Rgb.toColor() = Color(r, g, b)

/** Stands in for the end still to pick. */
private const val UNPICKED = "…"

private val CARD_PADDING = 16.dp
private val CARD_SPACING = 8.dp
private val CHART_HEIGHT = 180.dp
private const val ZONE_ALPHA = 0.25f
