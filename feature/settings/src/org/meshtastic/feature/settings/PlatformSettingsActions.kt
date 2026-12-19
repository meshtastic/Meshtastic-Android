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

import androidx.compose.runtime.Composable

/**
 * Settings rows that hand off to the operating system, plus the platform's own locale switch.
 *
 * @property analyticsAvailable the build ships analytics the user can opt out of.
 * @property appFunctionsAvailable the build exposes App Functions to the system assistant.
 * @property openSystemLanguageSettings opens the system's per-app language screen, or null to use the in-app picker.
 * @property openAppNotificationSettings opens the system's notification settings for this app, or null where there are
 *   none.
 * @property openSystemSettings opens the system's settings page for this app, or null where there is none.
 * @property applyLocale applies a language tag picked in the app; empty means the system default.
 */
class PlatformSettingsActions(
    val analyticsAvailable: Boolean = false,
    val appFunctionsAvailable: Boolean = false,
    val openSystemLanguageSettings: (() -> Unit)? = null,
    val openAppNotificationSettings: (() -> Unit)? = null,
    val openSystemSettings: (() -> Unit)? = null,
    val applyLocale: (String) -> Unit = {},
)

@Composable internal expect fun rememberPlatformSettingsActions(): PlatformSettingsActions
