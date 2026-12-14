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
import androidx.glance.GlanceTheme
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.width
import androidx.glance.semantics.semantics
import androidx.glance.semantics.testTag
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.hops_away
import org.meshtastic.core.resources.node_sort_last_heard

/** The tracker body for the tier the plan picked, under the header the widget draws above it. */
@Composable
internal fun TrackerContent(body: TrackerBody.Tracking) {
    Column(modifier = GlanceModifier.fillMaxSize().staleTag(body.stale)) {
        when (val layout = body.layout) {
            is TrackerLayout.Row -> TrackerRow(body, layout)
            is TrackerLayout.Square -> TrackerSquare(body, layout)
            is TrackerLayout.Tall -> TrackerTall(body, layout)
        }
    }
}

@Composable
private fun TrackerRow(body: TrackerBody.Tracking, layout: TrackerLayout.Row) {
    Column(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WidgetMark(16.dp)
            Spacer(GlanceModifier.width(6.dp))
            WidgetNodeChip(shortName = body.chip.shortName, colors = body.chip.colors)
            layout.hops?.let {
                Spacer(GlanceModifier.width(8.dp))
                PairText(stringResource(Res.string.hops_away), it.resolve(), body.stale)
            }
            Spacer(GlanceModifier.defaultWeight())
            body.battery?.let { ValueText(it.resolve(), body.stale, body.batteryDescription?.resolve()) }
        }
        Spacer(GlanceModifier.height(2.dp))
        NameAndLastHeard(body, hops = null, layout.lastHeard, layout.lastHeardLabel)
    }
}

/** Header, identity, then the name and last heard sharing one line so a portrait 2x1 cell holds it. */
@Composable
private fun TrackerSquare(body: TrackerBody.Tracking, layout: TrackerLayout.Square) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Identity(body)
        Spacer(GlanceModifier.height(2.dp))
        NameAndLastHeard(body, layout.hops, layout.lastHeard, lastHeardLabel = false)
    }
}

/**
 * Identity, the name, then the readings that fit in the columns. Height left over spreads the lines when the node has
 * fewer readings than lines, and sits under them otherwise.
 */
@Composable
private fun TrackerTall(body: TrackerBody.Tracking, layout: TrackerLayout.Tall) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Identity(body)
        Spacer(GlanceModifier.height(2.dp))
        LongName(body, maxLines = layout.longNameMaxLines)
        Spacer(GlanceModifier.height(4.dp))
        StatGrid(layout.readings, layout.columns, layout.lines, GlanceModifier.defaultWeight(), body.stale)
    }
}

@Composable
private fun NameAndLastHeard(
    body: TrackerBody.Tracking,
    hops: WidgetText?,
    lastHeard: WidgetText,
    lastHeardLabel: Boolean,
) {
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LongName(body, modifier = GlanceModifier.defaultWeight())
        hops?.let {
            Spacer(GlanceModifier.width(8.dp))
            PairText(stringResource(Res.string.hops_away), it.resolve(), body.stale)
        }
        Spacer(GlanceModifier.width(8.dp))
        PairText(
            if (lastHeardLabel) stringResource(Res.string.node_sort_last_heard) else null,
            lastHeard.resolve(),
            body.stale,
        )
    }
}

@Composable
private fun Identity(body: TrackerBody.Tracking) {
    IdentityRow(
        chip = { WidgetNodeChip(shortName = body.chip.shortName, colors = body.chip.colors) },
        hero = body.battery?.resolve(),
        heroIsWord = body.batteryIsWord,
        heroDescription = body.batteryDescription?.resolve(),
        isStale = body.stale,
    )
}

@Composable
private fun LongName(body: TrackerBody.Tracking, modifier: GlanceModifier = GlanceModifier, maxLines: Int = 1) {
    Text(
        text = body.longName,
        maxLines = maxLines,
        style =
        TextStyle(
            color = if (body.stale) GlanceTheme.colors.outline else GlanceTheme.colors.onSurfaceVariant,
            fontSize = WidgetSizes.Type.label,
            fontWeight = FontWeight.Medium,
        ),
        modifier = modifier,
    )
}

private fun GlanceModifier.staleTag(stale: Boolean): GlanceModifier =
    if (stale) semantics { testTag = NodeTrackerWidget.STALE_TEST_TAG } else this
