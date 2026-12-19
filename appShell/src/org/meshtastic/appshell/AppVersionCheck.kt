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
package org.meshtastic.appshell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
import org.meshtastic.appshell.di.AppShellCommonAccessors
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.app_too_old
import org.meshtastic.core.resources.app_too_old_for_firmware
import org.meshtastic.core.resources.disconnect
import org.meshtastic.core.ui.viewmodel.UIViewModel
import org.meshtastic.sdk.ConnectionState

/**
 * Asks for an update when the connected firmware needs a newer app than this release build, offering to disconnect.
 * Cancel leaves the link up, so the user can still read what the app already shows.
 */
@Composable
fun AppVersionCheck(uiViewModel: UIViewModel) {
    val buildConfig = remember { graphAccessor<AppShellCommonAccessors>().buildConfigProvider }
    val connectionState by uiViewModel.connectionState.collectAsStateWithLifecycle()
    val myNodeInfo by uiViewModel.myNodeInfo.collectAsStateWithLifecycle()

    LaunchedEffect(connectionState, myNodeInfo) {
        val info = myNodeInfo ?: return@LaunchedEffect
        if (connectionState != ConnectionState.Connected || buildConfig.isDebug) return@LaunchedEffect
        if (info.minAppVersion > buildConfig.versionCode) {
            Logger.w { "App ${buildConfig.versionCode} is older than the firmware's minimum ${info.minAppVersion}" }
            uiViewModel.showAlert(
                titleRes = Res.string.app_too_old,
                messageRes = Res.string.app_too_old_for_firmware,
                onConfirm = { uiViewModel.setDeviceAddress("n") },
                confirmTextRes = Res.string.disconnect,
            )
        }
    }
}
