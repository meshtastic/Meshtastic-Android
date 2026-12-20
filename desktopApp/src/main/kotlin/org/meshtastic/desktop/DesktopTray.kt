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
package org.meshtastic.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.TrayState
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.repository.Notification
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.desktop_tray_quit
import org.meshtastic.core.resources.desktop_tray_show
import org.meshtastic.core.resources.desktop_update_available_message
import org.meshtastic.core.resources.desktop_update_available_title
import org.meshtastic.core.resources.desktop_update_download
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.ui.util.rememberOpenUrl
import org.meshtastic.desktop.di.DesktopAppAccessors
import org.meshtastic.desktop.notification.DesktopOS
import org.meshtastic.desktop.tray.ROOT_ID
import org.meshtastic.desktop.tray.SniTrayEffect
import org.meshtastic.desktop.tray.TRAY_ICON_DARK
import org.meshtastic.desktop.tray.TRAY_ICON_LIGHT
import org.meshtastic.desktop.tray.TrayMenuItem

/**
 * Checks once per launch whether a newer release is published on GitHub and surfaces it via a native notification.
 * Release builds only — dev builds carry the bare base version and would match or trail every published release.
 * Flatpak installs (FLATPAK_ID is set inside the sandbox) update through Flathub instead, so don't point them at
 * GitHub.
 */
@Composable
internal fun rememberAvailableUpdate(
    notificationManager: DesktopNotificationManager,
    accessors: DesktopAppAccessors,
): UpdateChecker.UpdateInfo? {
    val buildConfig = accessors.buildConfigProvider
    val httpClient = accessors.httpClient
    val updateInfo by
        produceState<UpdateChecker.UpdateInfo?>(initialValue = null) {
            if (!buildConfig.isDebug && System.getenv("FLATPAK_ID") == null) {
                value = UpdateChecker(httpClient).check(buildConfig.versionName)
            }
        }

    LaunchedEffect(updateInfo) {
        updateInfo?.let { update ->
            notificationManager.dispatch(
                Notification(
                    title = getStringSuspend(Res.string.desktop_update_available_title),
                    message = getStringSuspend(Res.string.desktop_update_available_message, update.versionName),
                    category = Notification.Category.Service,
                ),
            )
        }
    }
    return updateInfo
}

/** The tray menu rows, one model for both tray backends so they cannot drift apart between platforms. */
@Composable
internal fun rememberTrayMenuItems(
    statusLine: String?,
    updateInfo: UpdateChecker.UpdateInfo?,
    onShow: () -> Unit,
    onQuit: () -> Unit,
): List<TrayMenuItem> {
    val openUrl = rememberOpenUrl()
    val updateLabel = updateInfo?.let { stringResource(Res.string.desktop_update_download, it.versionName) }
    val showLabel = stringResource(Res.string.desktop_tray_show)
    val quitLabel = stringResource(Res.string.desktop_tray_quit)
    return buildList {
        if (statusLine != null) add(TrayMenuItem(statusLine, TRAY_STATUS_ID, onShow))
        if (updateInfo != null && updateLabel != null) {
            add(TrayMenuItem(updateLabel, TRAY_UPDATE_ID) { openUrl(updateInfo.releaseUrl) })
        }
        add(TrayMenuItem(showLabel, TRAY_SHOW_ID, onShow))
        add(TrayMenuItem(quitLabel, TRAY_QUIT_ID, onQuit))
    }
}

private const val TRAY_STATUS_ID = ROOT_ID + 1
private const val TRAY_UPDATE_ID = ROOT_ID + 2
private const val TRAY_SHOW_ID = ROOT_ID + 3
private const val TRAY_QUIT_ID = ROOT_ID + 4

/** The tray icon: StatusNotifierItem on Linux, Compose's AWT tray elsewhere. */
@Composable
internal fun ApplicationScope.DesktopTray(
    trayState: TrayState,
    tooltip: String,
    menuItems: List<TrayMenuItem>,
    onShow: () -> Unit,
    onSniRegistrationChange: (Boolean) -> Unit,
) {
    if (DesktopOS.current() == DesktopOS.Linux) {
        // AWT's tray is XEmbed, which GNOME and Plasma only proxy — and the proxy drops clicks. Speak
        // StatusNotifierItem directly instead; Compose's Tray would just plant an inert icon here.
        SniTrayEffect(
            isDarkTheme = isSystemInDarkTheme(),
            title = APP_WINDOW_TITLE,
            tooltip = tooltip,
            menuItems = menuItems,
            onActivate = onShow,
            onRegistrationChange = onSniRegistrationChange,
        )
    } else {
        val icon = if (isSystemInDarkTheme()) TRAY_ICON_LIGHT else TRAY_ICON_DARK
        Tray(
            state = trayState,
            icon = svgPainterResource(icon, LocalDensity.current),
            tooltip = tooltip,
            onAction = onShow,
            menu = { menuItems.forEach { item -> Item(item.label, onClick = item.onClick) } },
        )
    }
}
