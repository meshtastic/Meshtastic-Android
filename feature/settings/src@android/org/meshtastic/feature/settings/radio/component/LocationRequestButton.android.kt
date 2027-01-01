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
package org.meshtastic.feature.settings.radio.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.locationbutton.compose.LocationButton
import androidx.core.locationbutton.compose.LocationButtonTextType
import co.touchlab.kermit.Logger
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.position_config_set_fixed_from_device
import org.meshtastic.core.resources.position_config_set_fixed_from_device_summary
import org.meshtastic.core.ui.component.MeshtasticAlertDialog
import org.meshtastic.core.ui.util.rememberPreciseLocationPermissionState

@Composable
internal actual fun LocationRequestButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val permission = rememberPreciseLocationPermissionState()
    var asking by rememberSaveable { mutableStateOf(false) }
    var promptedWithoutButton by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(permission.isGranted) {
        if (promptedWithoutButton && permission.isGranted) {
            promptedWithoutButton = false
            if (enabled) onClick()
        }
    }

    TextButton(
        onClick = { if (permission.isGranted) onClick() else asking = true },
        modifier = modifier,
        enabled = enabled,
    ) {
        Text(text = stringResource(Res.string.position_config_set_fixed_from_device))
    }

    if (asking && !enabled) asking = false

    if (asking) {
        // Android 17 draws the button in a surface above the window, which would cover the bars of a scrolling
        // screen, so it is shown in a dialog.
        MeshtasticAlertDialog(
            onDismissRequest = { asking = false },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(Res.string.cancel)) } },
            title = { Text(stringResource(Res.string.position_config_set_fixed_from_device)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(stringResource(Res.string.position_config_set_fixed_from_device_summary))
                    LocationButton(
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        textType = LocationButtonTextType.UsePreciseLocation,
                        onError = {
                            Logger.w(it) { "The system location button failed, asking with the permission prompt" }
                            asking = false
                            promptedWithoutButton = true
                            permission.request()
                        },
                        onPermissionResult = { granted ->
                            asking = false
                            if (granted && enabled) onClick()
                        },
                    )
                }
            },
        )
    }
}
