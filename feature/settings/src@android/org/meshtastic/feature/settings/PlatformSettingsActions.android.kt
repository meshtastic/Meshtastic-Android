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
package org.meshtastic.feature.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.core.os.LocaleListCompat
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.feature.settings.di.FeatureSettingsAndroidAccessors

@Composable
internal actual fun rememberPlatformSettingsActions(): PlatformSettingsActions {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val googleServices = remember { graphAccessor<FeatureSettingsAndroidAccessors>().booleanGoogleServicesAvailable }
    return remember(context, launcher, googleServices) {
        val appDetails =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        PlatformSettingsActions(
            analyticsAvailable = googleServices,
            appFunctionsAvailable = googleServices,
            openSystemLanguageSettings = systemLocaleSettings(context)?.let { intent -> { launcher.launch(intent) } },
            openAppNotificationSettings = {
                val intent =
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                // Google TV has no per-app notification screen; the app's details page is the nearest one.
                try {
                    launcher.launch(intent)
                } catch (ignored: ActivityNotFoundException) {
                    launcher.launch(appDetails)
                }
            },
            openSystemSettings = { launcher.launch(appDetails) },
            applyLocale = { tag ->
                // "zz" is the system-default tag older builds stored.
                AppCompatDelegate.setApplicationLocales(
                    if (tag.isEmpty() || tag == "zz") {
                        LocaleListCompat.getEmptyLocaleList()
                    } else {
                        LocaleListCompat.forLanguageTags(tag)
                    },
                )
            },
        )
    }
}

/** The per-app language screen exists from Android 13; before that, or where a vendor dropped it, the in-app picker. */
private fun systemLocaleSettings(context: Context): Intent? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS, "package:${context.packageName}".toUri())
    return intent.takeIf { it.resolveActivity(context.packageManager) != null }
}
