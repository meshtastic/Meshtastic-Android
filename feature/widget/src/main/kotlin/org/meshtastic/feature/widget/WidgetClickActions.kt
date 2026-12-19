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

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.action.actionStartActivity
import org.meshtastic.core.navigation.DEEP_LINK_BASE_URI

internal const val MAIN_ACTIVITY_CLASS = "org.meshtastic.app.MainActivity"

internal fun WidgetClick.toAction(context: Context): Action = when (this) {
    is WidgetClick.OpenDeepLink ->
        actionStartActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("$DEEP_LINK_BASE_URI/$path"))
                .setClassName(context.packageName, MAIN_ACTIVITY_CLASS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )

    is WidgetClick.ChooseTrackedNode ->
        actionStartActivity(NodeTrackerConfigActivity::class.java, widgetIdParameters(appWidgetId))

    is WidgetClick.ChooseTelemetryNode ->
        actionStartActivity(TelemetryConfigActivity::class.java, widgetIdParameters(appWidgetId))
}

private fun widgetIdParameters(appWidgetId: Int) =
    actionParametersOf(ActionParameters.Key<Int>(AppWidgetManager.EXTRA_APPWIDGET_ID) to appWidgetId)
