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
package org.meshtastic.feature.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.width
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.nodes

/** One row: the mark, node and battery over channel utilization, with nodes online when wide. */
@Composable
internal fun StatsRow(body: StatsBody.Row) {
    val identity = body.identity
    Column(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WidgetMark(16.dp)
            Spacer(GlanceModifier.width(6.dp))
            NodeChip(identity.chip)
            Spacer(GlanceModifier.defaultWeight())
            identity.battery?.let {
                ValueText(it.resolve(), contentDescription = identity.batteryDescription?.resolve())
            }
        }
        Spacer(GlanceModifier.height(2.dp))
        val chUtil = body.channelUtilization
        if (body.wide) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PairText(stringResource(chUtil.label), chUtil.value)
                Spacer(GlanceModifier.defaultWeight())
                PairText(stringResource(Res.string.nodes), identity.nodes.orEmpty())
            }
        } else {
            // StatRow, so a long translated label gives way before the value does.
            StatRow(stringResource(chUtil.label), chUtil.value)
        }
    }
}

/** Under the compact header: identity, then channel utilization, or both bars side by side when wide. */
@Composable
internal fun StatsSquare(body: StatsBody.Square) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Identity(body.identity)
        Spacer(GlanceModifier.height(2.dp))
        if (body.wide) BarPair(body.bars) else Bar(body.bars.first())
    }
}

/**
 * Under the header: identity, utilization, then as many readings as the height holds, in columns, most glanced-at
 * first. Height left over spreads the lines when the readings run out, and sits under them otherwise.
 */
@Composable
internal fun StatsTall(body: StatsBody.Tall) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Identity(body.identity)
        Spacer(GlanceModifier.height(4.dp))
        if (body.wide) {
            BarPair(body.bars)
        } else {
            body.bars.forEachIndexed { index, bar ->
                if (index > 0) Spacer(GlanceModifier.height(BAR_SPACING))
                Bar(bar)
            }
        }
        Spacer(GlanceModifier.height(4.dp))
        StatGrid(body.readings, body.columns, body.lines, GlanceModifier.defaultWeight())
        body.footnote?.let { Footnote(it.resolve()) }
    }
}

@Composable
private fun Identity(identity: StatsIdentity) {
    IdentityRow(
        chip = { NodeChip(identity.chip) },
        hero = identity.battery?.resolve(),
        heroIsWord = identity.batteryIsWord,
        heroDescription = identity.batteryDescription?.resolve(),
        trailing = identity.nodes?.let { nodes -> { PairText(stringResource(Res.string.nodes), nodes) } },
    )
}

@Composable
private fun BarPair(bars: List<BarSpec>) {
    Row(modifier = GlanceModifier.fillMaxWidth()) {
        Bar(bars[0], GlanceModifier.defaultWeight())
        Spacer(GlanceModifier.width(8.dp))
        Bar(bars[1], GlanceModifier.defaultWeight())
    }
}

@Composable
private fun Bar(bar: BarSpec, modifier: GlanceModifier = GlanceModifier) {
    BarRow(stringResource(bar.label), bar.value, bar.progress, modifier)
}

@Composable
private fun NodeChip(chip: ChipSpec?) {
    chip?.let { WidgetNodeChip(shortName = it.shortName, colors = it.colors) }
}
