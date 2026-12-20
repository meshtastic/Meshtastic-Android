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
package org.meshtastic.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.meshtastic.core.ui.qr.ScannedQrCodeDialog
import org.meshtastic.core.ui.share.SharedContactImportDialog
import org.meshtastic.core.ui.viewmodel.UIViewModel
import org.meshtastic.sdk.ConnectionState

/**
 * Shared composable that renders [SharedContactImportDialog] while connected and [ScannedQrCodeDialog] whenever a
 * request is pending; the channel dialog applies only once a radio is connected, and dismissing it while disconnected
 * sets it aside until the radio connects rather than discarding the import.
 *
 * This eliminates identical boilerplate from Android `MainScreen` and Desktop `DesktopMainScreen`.
 */
@Composable
fun SharedDialogs(uiViewModel: UIViewModel) {
    val connectionState by uiViewModel.connectionState.collectAsStateWithLifecycle()
    val sharedContactRequested by uiViewModel.sharedContactRequested.collectAsStateWithLifecycle()
    val requestChannelSet by uiViewModel.requestChannelSet.collectAsStateWithLifecycle()
    val requestChannelId by uiViewModel.requestChannelId.collectAsStateWithLifecycle()

    val connected = connectionState == ConnectionState.Connected
    if (connected) {
        sharedContactRequested?.let {
            SharedContactImportDialog(sharedContact = it, onDismiss = { uiViewModel.clearSharedContactRequested() })
        }
    }

    requestChannelSet?.let { newChannelSet ->
        var setAside by rememberSaveable(requestChannelId) { mutableStateOf(false) }
        if (connected || !setAside) {
            ScannedQrCodeDialog(
                newChannelSet,
                onDismiss = { if (connected) uiViewModel.clearRequestChannelUrl() else setAside = true },
                connected = connected,
            )
        }
    }
}
