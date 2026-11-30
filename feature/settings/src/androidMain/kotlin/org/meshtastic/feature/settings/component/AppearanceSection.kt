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
package org.meshtastic.feature.settings.component

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.net.toUri
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.app_settings
import org.meshtastic.core.resources.preferences_language
import org.meshtastic.core.resources.theme
import org.meshtastic.core.resources.units
import org.meshtastic.core.ui.component.ListItem
import org.meshtastic.core.ui.icon.ChevronRight
import org.meshtastic.core.ui.icon.Distance
import org.meshtastic.core.ui.icon.FormatPaint
import org.meshtastic.core.ui.icon.Language
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.theme.AppTheme

/** Section for app appearance settings like language and theme. */
@Composable
internal fun ColumnScope.AppearanceSettingsContent(
    showFullMessageTimestamps: Boolean,
    onShowFullMessageTimestampsChange: (Boolean) -> Unit,
    allowCustomDurations: Boolean,
    onAllowCustomDurationsChange: (Boolean) -> Unit,
    onShowLanguagePicker: () -> Unit,
    onShowThemePicker: () -> Unit,
    unitsSummary: String,
    onShowUnitsPicker: () -> Unit,
) {
    val context = LocalContext.current
    val settingsLauncher =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.StartActivityForResult()) {}

    // On Android 12 and below, system app settings for language are not available. Use the in-app language
    // picker for these devices.
    val useInAppLangPicker = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU

    ListItem(
        text = stringResource(Res.string.preferences_language),
        leadingIcon = MeshtasticIcons.Language,
        trailingIcon = if (useInAppLangPicker) null else MeshtasticIcons.ChevronRight,
    ) {
        if (useInAppLangPicker) {
            onShowLanguagePicker()
        } else {
            val intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS, "package:${context.packageName}".toUri())
            if (intent.resolveActivity(context.packageManager) != null) {
                settingsLauncher.launch(intent)
            } else {
                // Fall back to the in-app picker
                onShowLanguagePicker()
            }
        }
    }

    ListItem(text = stringResource(Res.string.theme), leadingIcon = MeshtasticIcons.FormatPaint, trailingIcon = null) {
        onShowThemePicker()
    }

    ListItem(
        text = stringResource(Res.string.units),
        supportingText = unitsSummary,
        leadingIcon = MeshtasticIcons.Distance,
        trailingIcon = null,
    ) {
        onShowUnitsPicker()
    }

    FullMessageTimestampsSetting(
        checked = showFullMessageTimestamps,
        onCheckedChange = onShowFullMessageTimestampsChange,
    )

    CustomDurationsSetting(
        checked = allowCustomDurations,
        onCheckedChange = onAllowCustomDurationsChange,
    )
}

@Preview(showBackground = true)
@Composable
fun AppearanceSectionPreview() {
    AppTheme {
        ExpressiveSection(title = stringResource(Res.string.app_settings)) {
            AppearanceSettingsContent(
                showFullMessageTimestamps = false,
                onShowFullMessageTimestampsChange = {},
                allowCustomDurations = false,
                onAllowCustomDurationsChange = {},
                onShowLanguagePicker = {},
                onShowThemePicker = {},
                unitsSummary = "System default",
                onShowUnitsPicker = {},
            )
        }
    }
}
