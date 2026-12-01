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
package org.meshtastic.feature.intro

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import org.meshtastic.core.service.NotificationChannels

internal class AndroidIntroSettingsNavigator(private val context: Context) : IntroSettingsNavigator {
    override fun openAppSettings() {
        startFirstResolvable(appDetailsIntent())
    }

    override fun openCriticalAlertsSettings() {
        // Google TV and some OEM builds ship no per-channel or per-app notification settings screen.
        startFirstResolvable(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, NotificationChannels.ALERTS)
            },
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            },
            appDetailsIntent(),
        )
    }

    private fun appDetailsIntent() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }

    private fun startFirstResolvable(vararg intents: Intent) {
        for (intent in intents) {
            val started =
                try {
                    context.startActivity(intent)
                    true
                } catch (ignored: ActivityNotFoundException) {
                    false
                }
            if (started) return
        }
    }
}
