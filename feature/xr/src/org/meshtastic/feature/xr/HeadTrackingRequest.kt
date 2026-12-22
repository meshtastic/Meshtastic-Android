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
package org.meshtastic.feature.xr

import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * Asks for head tracking once each time Full Space opens without it, so the room frame can stand under the head;
 * [onGrant] runs when the user allows it. Refused, the frame keeps standing at the session's origin.
 */
@Composable
internal fun HeadTrackingRequest(onGrant: () -> Unit) {
    val context = LocalContext.current
    val granted by rememberUpdatedState(onGrant)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) granted() }
    LaunchedEffect(context) {
        val held = ContextCompat.checkSelfPermission(context, HEAD_TRACKING) == PackageManager.PERMISSION_GRANTED
        roomLog.i { "Head tracking held on entering Full Space: $held" }
        if (!held) launcher.launch(HEAD_TRACKING)
    }
}

/** androidx.xr.runtime.manifest.ManifestPermission.HEAD_TRACKING. */
private const val HEAD_TRACKING = "android.permission.HEAD_TRACKING"
