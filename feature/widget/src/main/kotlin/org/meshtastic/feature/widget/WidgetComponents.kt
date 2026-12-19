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

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.background
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.CircularProgressIndicator
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.components.Scaffold
import androidx.glance.appwidget.cornerRadius
import androidx.glance.color.DynamicThemeColorProviders
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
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
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.glance.material3.ColorProviders
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.unknown_error
import kotlin.math.roundToInt
import org.meshtastic.app.R
import org.meshtastic.core.ui.theme.MeshtasticDarkColorScheme
import org.meshtastic.core.ui.theme.MeshtasticLightColorScheme

private val brandColors = ColorProviders(light = MeshtasticLightColorScheme, dark = MeshtasticDarkColorScheme)

/** Wallpaper colors where the system has them (API 31+), the app's own palette below that. */
@Composable
internal fun MeshtasticWidgetTheme(content: @Composable () -> Unit) {
    val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) DynamicThemeColorProviders else brandColors
    GlanceTheme(colors = colors, content = content)
}

/** Corner radii for fills inside a widget, each with the drawable that draws it below API 31. */
internal enum class WidgetCorner(val radius: Dp, @DrawableRes val drawable: Int) {
    Tile(12.dp, R.drawable.widget_bg_rounded_12),
    Pill(16.dp, R.drawable.widget_bg_rounded_16),
    Root(16.dp, R.drawable.widget_bg_rounded_16),
}

/** A rounded fill: Glance's cornerRadius from API 31, where it starts to apply, a tinted drawable below it. */
internal fun GlanceModifier.roundedBackground(color: ColorProvider, corner: WidgetCorner): GlanceModifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        background(color).cornerRadius(corner.radius)
    } else {
        background(ImageProvider(corner.drawable), colorFilter = ColorFilter.tint(color))
    }

/** Glance's Scaffold, with its rounded background drawn by hand below API 31, where Scaffold's cornerRadius is dropped. */
@Composable
internal fun WidgetScaffold(modifier: GlanceModifier, content: @Composable () -> Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Scaffold(modifier = modifier, content = content)
    } else {
        Box(GlanceModifier.fillMaxSize().roundedBackground(GlanceTheme.colors.widgetBackground, WidgetCorner.Root)) {
            Scaffold(
                modifier = modifier,
                backgroundColor = ColorProvider(android.R.color.transparent),
                content = content,
            )
        }
    }
}

/**
 * The last-resort layout the widgets show when their composition throws: the message, and a tap that opens the app. The
 * message comes from the Compose-resources catalog through the blocking [getString], so it stays translated.
 */
internal fun compositionErrorViews(context: Context): RemoteViews {
    val launch =
        context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent().setClassName(context.packageName, "org.meshtastic.app.MainActivity")
    return RemoteViews(context.packageName, R.layout.widget_composition_error).apply {
        setTextViewText(R.id.widget_composition_error_text, getString(Res.string.unknown_error))
        setOnClickPendingIntent(
            android.R.id.background,
            PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
    }
}

/** The Meshtastic mark, tinted to the theme so it reads on any wallpaper-derived background. */
@Composable
internal fun WidgetMark(size: Dp) {
    Image(
        provider = ImageProvider(R.drawable.widget_app_icon),
        contentDescription = null,
        modifier = GlanceModifier.size(size).semantics { testTag = WIDGET_MARK_TEST_TAG },
        colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface),
    )
}

internal const val WIDGET_MARK_TEST_TAG = "widget_mark"

/**
 * The brand header both widgets carry from two cells tall up: the mark and the widget's name, with an optional trailing
 * action. One-row sizes have no header; they lead their first row with the mark instead.
 */
@Composable
internal fun WidgetHeader(title: String, compact: Boolean, action: (@Composable () -> Unit)? = null) {
    // Padding rather than a fixed height, so a large font scale grows the header instead of clipping the title.
    val padding =
        when {
            action != null -> 0.dp
            compact -> 4.dp
            else -> 6.dp
        }
    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = padding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WidgetMark(if (compact) 16.dp else 20.dp)
        Spacer(GlanceModifier.width(6.dp))
        Text(
            text = title,
            maxLines = 1,
            style =
            TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = if (compact) WidgetSizes.Type.compactTitle else WidgetSizes.Type.title,
                fontWeight = FontWeight.Medium,
            ),
            modifier = GlanceModifier.defaultWeight(),
        )
        action?.invoke()
    }
}

/**
 * The node chip with the battery as the widget's hero value. With a [trailing] pair the hero sits beside the chip and
 * the pair takes the right edge; without one the hero takes the right edge. The hero carries no visible label, so
 * [heroDescription] is what a screen reader announces for it.
 */
@Composable
internal fun IdentityRow(
    chip: @Composable () -> Unit,
    hero: String?,
    heroIsWord: Boolean,
    heroDescription: String?,
    isStale: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chip()
        if (trailing != null) {
            Spacer(GlanceModifier.width(8.dp))
            hero?.let { HeroText(it, heroIsWord, heroDescription, isStale) }
            Spacer(GlanceModifier.defaultWeight())
            trailing()
        } else {
            Spacer(GlanceModifier.defaultWeight())
            hero?.let { HeroText(it, heroIsWord, heroDescription, isStale) }
        }
    }
}

@Composable
private fun HeroText(text: String, isWord: Boolean, description: String?, isStale: Boolean) {
    Text(
        text = text,
        maxLines = 1,
        style =
        TextStyle(
            color = valueColor(isStale),
            fontSize = if (isWord) WidgetSizes.Type.heroWord else WidgetSizes.Type.hero,
            fontWeight = FontWeight.Medium,
        ),
        modifier = description?.let { GlanceModifier.semantics { contentDescription = it } } ?: GlanceModifier,
    )
}

/** A label on the left and its value on the right, the one reading row both widgets use. */
@Composable
internal fun StatRow(
    label: String,
    value: String,
    modifier: GlanceModifier = GlanceModifier.fillMaxWidth(),
    isStale: Boolean = false,
) {
    Row(modifier = modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            maxLines = 1,
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = WidgetSizes.Type.label),
            modifier = GlanceModifier.defaultWeight(),
        )
        Spacer(GlanceModifier.width(4.dp))
        ValueText(value, isStale)
    }
}

/**
 * [readings] as [StatRow]s, up to [columns] to a line, in reading order across then down. A short last line keeps its
 * cells the width of the others. Readings that all fit in one column of [lines] take one, so a tall cell fills with
 * lines rather than with gaps between sections. Lines keep their own height from the top, so lines left over leave
 * space under the grid, never between its lines.
 */
@Composable
internal fun StatGrid(
    readings: List<ReadingSpec>,
    columns: Int,
    lines: Int,
    modifier: GlanceModifier = GlanceModifier,
    isStale: Boolean = false,
) {
    val perLine = if (readings.size <= lines) 1 else columns
    Column(modifier = modifier.fillMaxWidth()) {
        readings.chunked(perLine).forEach { line ->
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                repeat(perLine) { index ->
                    if (index > 0) Spacer(GlanceModifier.width(GRID_GUTTER))
                    val reading = line.getOrNull(index)
                    if (reading == null) {
                        Spacer(GlanceModifier.defaultWeight())
                    } else {
                        StatRow(
                            stringResource(reading.label),
                            reading.value.resolve(),
                            GlanceModifier.defaultWeight(),
                            isStale,
                        )
                    }
                }
            }
        }
    }
}

private val GRID_GUTTER = 12.dp

/** A [StatRow] over a 0..1 bar, for utilization. */
@Composable
internal fun BarRow(label: String, value: String, progress: Float, modifier: GlanceModifier = GlanceModifier) {
    Column(modifier = modifier) {
        StatRow(label, value)
        Spacer(GlanceModifier.height(2.dp))
        WidgetProgressBar(progress)
    }
}

/** A 4dp bar in the theme's primary over surfaceVariant. Glance tints its bar only from API 31, so below it an XML one. */
@Composable
private fun WidgetProgressBar(progress: Float) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        LinearProgressIndicator(
            progress = progress,
            modifier = GlanceModifier.fillMaxWidth().height(4.dp).cornerRadius(2.dp),
            color = GlanceTheme.colors.primary,
            backgroundColor = GlanceTheme.colors.surfaceVariant,
        )
    } else {
        val packageName = LocalContext.current.packageName
        val percent = (progress.coerceIn(0f, 1f) * PERCENT).roundToInt()
        AndroidRemoteViews(
            remoteViews =
            RemoteViews(packageName, R.layout.widget_progress).apply {
                setProgressBar(R.id.widget_progress, PERCENT, percent, false)
            },
            modifier = GlanceModifier.fillMaxWidth().height(4.dp),
        )
    }
}

private const val PERCENT = 100

/**
 * An inline label and value that size to their text, for rows that hold two readings; [label] null shows the value
 * alone.
 */
@Composable
internal fun PairText(label: String?, value: String, isStale: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (label != null) {
            Text(
                text = label,
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = WidgetSizes.Type.label),
            )
            Spacer(GlanceModifier.width(4.dp))
        }
        ValueText(value, isStale)
    }
}

@Composable
internal fun ValueText(value: String, isStale: Boolean = false, contentDescription: String? = null) {
    Text(
        text = value,
        maxLines = 1,
        style =
        TextStyle(color = valueColor(isStale), fontSize = WidgetSizes.Type.value, fontWeight = FontWeight.Medium),
        modifier =
        contentDescription?.let { description ->
            GlanceModifier.semantics { this.contentDescription = description }
        } ?: GlanceModifier,
    )
}

/** A centered line of small print, such as when the readings were last updated. */
@Composable
internal fun Footnote(text: String) {
    Text(
        text = text,
        maxLines = 1,
        style =
        TextStyle(
            color = GlanceTheme.colors.onSurfaceVariant,
            fontSize = WidgetSizes.Type.footnote,
            textAlign = TextAlign.Center,
        ),
        modifier = GlanceModifier.fillMaxWidth(),
    )
}

/**
 * The body when there is nothing to read: disconnected, connecting, sleeping or an unknown node. At one row it sits
 * beside the mark, since that size has no header.
 */
@Composable
internal fun StatusBody(text: String, connecting: Boolean, oneRow: Boolean) {
    Row(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = if (oneRow) Alignment.Start else Alignment.CenterHorizontally,
    ) {
        if (oneRow) {
            WidgetMark(16.dp)
            Spacer(GlanceModifier.width(8.dp))
        }
        if (connecting) {
            CircularProgressIndicator(modifier = GlanceModifier.size(16.dp))
            Spacer(GlanceModifier.width(8.dp))
        }
        Text(
            text = text,
            maxLines = 2,
            style =
            TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = WidgetSizes.Type.value,
                fontWeight = FontWeight.Medium,
                textAlign = if (oneRow) TextAlign.Start else TextAlign.Center,
            ),
        )
    }
}
