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

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent

/**
 * Asks for a redraw of widget [appWidgetId] when its AQI lapses at [lapseAt] (epoch seconds), so the tile and the PM
 * tiles it hides swap within minutes rather than at the next 30-minute update. Null cancels a pending request.
 */
internal fun scheduleAqiLapseRefresh(context: Context, appWidgetId: Int, lapseAt: Long?) {
    val alarms = context.getSystemService(AlarmManager::class.java) ?: return
    val intent =
        Intent(context, TelemetryWidgetReceiver::class.java)
            .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(appWidgetId))
    val pending =
        PendingIntent.getBroadcast(
            context,
            appWidgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    if (lapseAt == null) {
        alarms.cancel(pending)
    } else {
        // An inexact window needs no exact-alarm permission and the platform floor is 10 minutes.
        alarms.setWindow(AlarmManager.RTC, lapseAt * MILLIS_PER_SECOND, LAPSE_WINDOW_MILLIS, pending)
    }
}

private const val MILLIS_PER_SECOND = 1000L
private const val LAPSE_WINDOW_MILLIS = 10 * 60 * 1000L
