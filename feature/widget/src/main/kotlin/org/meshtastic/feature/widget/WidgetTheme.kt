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

import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.components.Scaffold
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.color.DynamicThemeColorProviders
import androidx.glance.layout.Box
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.material3.ColorProviders
import androidx.glance.unit.ColorProvider
import org.meshtastic.app.R
import org.meshtastic.core.common.util.PendingIntents
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.unknown_error
import org.meshtastic.core.ui.theme.MeshtasticDarkColorScheme
import org.meshtastic.core.ui.theme.MeshtasticLightColorScheme
import kotlin.math.roundToInt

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

/**
 * Glance's Scaffold, with its rounded background drawn by hand below API 31, where Scaffold's cornerRadius is dropped.
 */
@Composable
internal fun WidgetScaffold(modifier: GlanceModifier = GlanceModifier, content: @Composable () -> Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Scaffold(modifier = modifier, content = content)
    } else {
        Box(modifier.roundedBackground(GlanceTheme.colors.widgetBackground, WidgetCorner.Root)) {
            Scaffold(backgroundColor = TRANSPARENT, content = content)
        }
    }
}

private val TRANSPARENT = ColorProvider(day = Color.Transparent, night = Color.Transparent)

/**
 * The last-resort layout the widgets show when their composition throws: the message, and a tap that opens the app. The
 * message comes from the Compose-resources catalog through the blocking [getString], so it stays translated.
 */
internal fun compositionErrorViews(context: Context): RemoteViews {
    val launch =
        context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent().setClassName(context.packageName, MAIN_ACTIVITY_CLASS)
    return RemoteViews(context.packageName, R.layout.widget_composition_error).apply {
        setTextViewText(R.id.widget_composition_error_text, getString(Res.string.unknown_error))
        setOnClickPendingIntent(
            android.R.id.background,
            PendingIntents.activity(context, 0, launch, updateCurrent = true),
        )
    }
}

/**
 * A 4dp bar in the theme's primary over surfaceVariant. Glance tints its bar only from API 31, so below it an XML one.
 */
@Composable
internal fun WidgetProgressBar(progress: Float) {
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
