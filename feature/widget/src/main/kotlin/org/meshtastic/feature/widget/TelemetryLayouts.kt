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

import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.semantics.testTag
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.widget_telemetry_next_page
import org.meshtastic.core.resources.widget_telemetry_no_readings
import org.meshtastic.core.resources.widget_telemetry_page
import androidx.glance.color.ColorProvider as DayNightColorProvider

private const val GRID_COLUMNS = 2

@Composable
internal fun TelemetryContent(plan: TelemetryPlan, modifier: GlanceModifier = GlanceModifier) {
    // The body sits directly in this column, weighted: Glance's unit-test harness caps nesting at ten levels.
    Column(modifier = modifier) {
        if (plan.chipOnTop) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                WidgetNodeChip(shortName = plan.chip.shortName, colors = plan.chip.colors)
                Spacer(GlanceModifier.defaultWeight())
                WidgetMark(16.dp)
            }
            Spacer(GlanceModifier.height(6.dp))
        }
        val body = GlanceModifier.fillMaxWidth().defaultWeight()
        when (val content = plan.body) {
            is TelemetryBody.Empty ->
                Box(modifier = body) {
                    StatusBody(
                        stringResource(Res.string.widget_telemetry_no_readings),
                        connecting = false,
                        oneRow = content.oneRow,
                    )
                }

            is TelemetryBody.One -> TileView(content.tile, compact = content.compact, body)

            is TelemetryBody.Row ->
                Row(modifier = body) {
                    content.tiles.forEachIndexed { index, tile ->
                        if (index > 0) Spacer(GlanceModifier.width(TILE_GAP))
                        TileView(tile, compact = content.compact, GlanceModifier.defaultWeight().fillMaxHeight())
                    }
                }

            is TelemetryBody.Grid -> Grid(content.tiles, content.shortTiles, body)
        }
        Spacer(GlanceModifier.height(4.dp))
        plan.footer?.let { Footer(it, plan.chip) }
    }
}

/** Four tiles a page; a short last page keeps empty cells, so its tiles stay the size of a full page's. */
@Composable
private fun Grid(onPage: List<TelemetryTile?>, shortTiles: Boolean, modifier: GlanceModifier = GlanceModifier) {
    Column(modifier = modifier) {
        repeat(TELEMETRY_PAGE_SIZE / GRID_COLUMNS) { row ->
            if (row > 0) Spacer(GlanceModifier.height(TILE_GAP))
            Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                repeat(GRID_COLUMNS) { column ->
                    if (column > 0) Spacer(GlanceModifier.width(TILE_GAP))
                    val tile = onPage[row * GRID_COLUMNS + column]
                    if (tile == null) {
                        Spacer(GlanceModifier.defaultWeight().fillMaxHeight())
                    } else {
                        TileView(
                            tile,
                            compact = false,
                            GlanceModifier.defaultWeight().fillMaxHeight(),
                            tightPadding = shortTiles,
                        )
                    }
                }
            }
        }
    }
}

/**
 * One reading as node details shows it: icon and name, the value in its unit, and the tile's own line. A reading the
 * node has stopped sending shows [MISSING_VALUE]. [compact] (a one-row cell) keeps the icon and value only.
 */
@SuppressLint("RestrictedApi")
@Composable
private fun TileView(
    tile: TelemetryTile,
    compact: Boolean,
    modifier: GlanceModifier = GlanceModifier,
    tightPadding: Boolean = compact,
) {
    val value = tile.shownValue().resolve()
    val description = tile.description().resolve()
    val label = tile.label.resolve()
    val detail = tile.detail?.resolve()
    Column(
        modifier =
        modifier
            .roundedBackground(GlanceTheme.colors.secondaryContainer, WidgetCorner.Tile)
            .padding(horizontal = 6.dp, vertical = if (tightPadding) 2.dp else 6.dp)
            .semantics {
                contentDescription = description
                testTag = TelemetryWidget.TILE_TEST_TAG
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TileIcon(tile)
            if (compact) {
                Spacer(GlanceModifier.width(4.dp))
                TileValue(value, WidgetSizes.Type.value)
            } else {
                Spacer(GlanceModifier.width(4.dp))
                Text(
                    text = label,
                    maxLines = 1,
                    style =
                    TextStyle(
                        color = GlanceTheme.colors.onSecondaryContainer,
                        fontSize = WidgetSizes.Type.footnote,
                    ),
                )
            }
        }
        if (!compact) {
            // A narrow tile clips "1,016 hPa" at the value's size, so the unit moves to the smaller second line.
            val (number, unit) = splitUnit(value)
            TileValue(number, TILE_VALUE_SIZE)
            if (unit != null || detail != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    unitLine(unit, hasDetail = detail != null)?.let { SecondaryText(it) }
                    tile.band?.let { band ->
                        Text(
                            text = "●",
                            style =
                            TextStyle(
                                color = DayNightColorProvider(day = band, night = tile.bandNight ?: band),
                                fontSize = WidgetSizes.Type.footnote,
                            ),
                        )
                        Spacer(GlanceModifier.width(3.dp))
                    }
                    detail?.let { SecondaryText(it) }
                }
            }
            tile.index
                ?.takeIf { !compact }
                ?.let { index ->
                    val bar = remember(index) { indexBarBitmap(index.scale, index.value) }
                    Spacer(GlanceModifier.height(2.dp))
                    Image(
                        provider = ImageProvider(bar),
                        contentDescription = null,
                        modifier = GlanceModifier.fillMaxWidth().height(INDEX_BAR_HEIGHT),
                        contentScale = ContentScale.Fit,
                    )
                }
        }
    }
}

private val INDEX_BAR_HEIGHT = 8.dp

@Composable
private fun SecondaryText(text: String) {
    Text(
        text = text,
        maxLines = 1,
        style = TextStyle(color = GlanceTheme.colors.onSecondaryContainer, fontSize = WidgetSizes.Type.footnote),
    )
}

@Composable
private fun TileIcon(tile: TelemetryTile) {
    Image(
        provider = ImageProvider(tile.icon),
        contentDescription = null,
        modifier = GlanceModifier.size(14.dp),
        colorFilter = ColorFilter.tint(GlanceTheme.colors.onSecondaryContainer),
    )
}

@Composable
private fun TileValue(value: String, fontSize: TextUnit) {
    Text(
        text = value,
        maxLines = 1,
        style =
        TextStyle(
            color = GlanceTheme.colors.onSecondaryContainer,
            fontSize = fontSize,
            fontWeight = FontWeight.Medium,
        ),
    )
}

/**
 * The age of the newest reading, and the page button when there is more than one page. Once the newest reading is over
 * [STALE_AFTER] old the line says so in the error color; the tiles stay at full strength (meshtastic/design#179).
 */
@Composable
private fun Footer(footer: FooterSpec, chip: ChipSpec) {
    // With pages, the whole row flips them, so the pill needn't grow to a full touch target.
    // No label of its own: TalkBack reads the age line, and the pill carries the next-page label.
    val flip = footer.pageButton?.let { GlanceModifier.clickable(nextPageAction(it.pageCount)) } ?: GlanceModifier
    Row(modifier = GlanceModifier.fillMaxWidth().then(flip), verticalAlignment = Alignment.CenterVertically) {
        if (footer.showChip) {
            WidgetNodeChip(shortName = chip.shortName, colors = chip.colors)
            Spacer(GlanceModifier.width(8.dp))
        }
        Text(
            text = footer.age?.resolve().orEmpty(),
            maxLines = 1,
            style =
            TextStyle(
                color = if (footer.stale) GlanceTheme.colors.error else GlanceTheme.colors.onSurfaceVariant,
                fontSize = WidgetSizes.Type.footnote,
                fontWeight = if (footer.stale) FontWeight.Medium else FontWeight.Normal,
            ),
            modifier =
            GlanceModifier.defaultWeight().let {
                if (footer.stale) it.semantics { testTag = TelemetryWidget.STALE_TEST_TAG } else it
            },
        )
        footer.pageButton?.let { PageButton(it.page, it.pageCount) }
        if (footer.showMark) {
            Spacer(GlanceModifier.width(6.dp))
            WidgetMark(12.dp)
        }
    }
}

private fun nextPageAction(pageCount: Int) =
    actionRunCallback<TelemetryPageAction>(actionParametersOf(TelemetryPageAction.PAGE_COUNT_KEY to pageCount))

/** Flips to the next four readings without opening the app; the footer row around it widens the touch target. */
@Composable
private fun PageButton(page: Int, pageCount: Int) {
    val description = stringResource(Res.string.widget_telemetry_next_page, page + 1, pageCount)
    Box(
        modifier =
        GlanceModifier.width(48.dp)
            .height(32.dp)
            .roundedBackground(GlanceTheme.colors.primaryContainer, WidgetCorner.Pill)
            .clickable(nextPageAction(pageCount))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(Res.string.widget_telemetry_page, page + 1, pageCount),
            maxLines = 1,
            style =
            TextStyle(
                color = GlanceTheme.colors.onPrimaryContainer,
                fontSize = WidgetSizes.Type.label,
                fontWeight = FontWeight.Medium,
            ),
        )
    }
}

private val TILE_GAP = 6.dp
private val TILE_VALUE_SIZE = 18.sp
