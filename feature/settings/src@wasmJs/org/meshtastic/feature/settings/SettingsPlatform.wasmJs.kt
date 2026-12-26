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

// webApp registers the discovery, Wi-Fi provisioning, docs and firmware graphs; a page cannot run the TAK server.
actual val settingsPlatform: SettingsPlatform =
    SettingsPlatform(
        localMeshDiscovery = true,
        wifiProvisioning = true,
        helpDocs = true,
        firmware = true,
        tak = false,
        databasePerDevice = false,
        deviceLocation = true,
        keyBackup = false,
        appIntro = true,
        notificationToggles = true,
        browserPermissions = true,
        broadcastSendIntents = false,
        reloadApp = ::reloadPage,
    )

private fun reloadPage(): Unit = js("window.location.reload()")
