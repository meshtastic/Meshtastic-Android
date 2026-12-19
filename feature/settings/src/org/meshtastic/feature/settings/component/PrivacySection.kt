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

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.analytics_okay
import org.meshtastic.core.resources.location_disabled
import org.meshtastic.core.resources.location_permission
import org.meshtastic.core.resources.location_precise_blocked_toast
import org.meshtastic.core.resources.location_precise_rationale
import org.meshtastic.core.resources.provide_device_location_to_mesh
import org.meshtastic.core.ui.component.PermissionRationaleDialog
import org.meshtastic.core.ui.component.SwitchListItem
import org.meshtastic.core.ui.icon.BugReport
import org.meshtastic.core.ui.icon.LocationOn
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.util.PermissionGateAction
import org.meshtastic.core.ui.util.isGpsDisabled
import org.meshtastic.core.ui.util.permissionGateAction
import org.meshtastic.core.ui.util.rememberPreciseLocationPermissionState
import org.meshtastic.core.ui.util.rememberShowToastResource

/** Section managing privacy settings like analytics and location sharing. */
@Composable
internal fun ColumnScope.PrivacySettingsContent(
    analyticsAvailable: Boolean,
    analyticsEnabled: Boolean,
    onToggleAnalytics: () -> Unit,
    locationAvailable: Boolean,
    provideLocation: Boolean,
    onToggleLocation: (Boolean) -> Unit,
    homoglyphEnabled: Boolean,
    onToggleHomoglyph: () -> Unit,
    startProvideLocation: () -> Unit,
    stopProvideLocation: () -> Unit,
    locationBlockedToast: StringResource = Res.string.location_precise_blocked_toast,
) {
    if (analyticsAvailable) {
        SwitchListItem(
            text = stringResource(Res.string.analytics_okay),
            checked = analyticsEnabled,
            leadingIcon = MeshtasticIcons.BugReport,
            onClick = onToggleAnalytics,
        )
    }

    if (locationAvailable) {
        ProvideLocationSetting(
            provideLocation = provideLocation,
            onToggleLocation = onToggleLocation,
            startProvideLocation = startProvideLocation,
            stopProvideLocation = stopProvideLocation,
            locationBlockedToast = locationBlockedToast,
        )
    }

    HomoglyphSetting(homoglyphEncodingEnabled = homoglyphEnabled, onToggle = onToggleHomoglyph)
}

/** The mesh location-sharing switch, with the permission flow that has to back it. */
@Composable
private fun ColumnScope.ProvideLocationSetting(
    provideLocation: Boolean,
    onToggleLocation: (Boolean) -> Unit,
    startProvideLocation: () -> Unit,
    stopProvideLocation: () -> Unit,
    locationBlockedToast: StringResource,
) {
    val showToast = rememberShowToastResource()
    // Mesh sharing needs precise location: the service drops an approximate-only grant, so this toggle asks for fine.
    val locationPermission = rememberPreciseLocationPermissionState()
    val isGpsOff = isGpsDisabled()

    // Captured through rememberUpdatedState: the effect below restarts on every status change, and reading the
    // caller's lambdas directly would pin a restarting effect to whichever instances existed when it first ran.
    val currentToggleLocation by rememberUpdatedState(onToggleLocation)
    val currentStartProvideLocation by rememberUpdatedState(startProvideLocation)
    val currentStopProvideLocation by rememberUpdatedState(stopProvideLocation)
    val currentShowToast by rememberUpdatedState(showToast)

    var showLocationRationale by remember { mutableStateOf(false) }

    if (showLocationRationale) {
        PermissionRationaleDialog(
            titleRes = Res.string.location_permission,
            rationaleRes = Res.string.location_precise_rationale,
            icon = MeshtasticIcons.LocationOn,
            onConfirm = {
                showLocationRationale = false
                locationPermission.request()
            },
            onDismiss = {
                showLocationRationale = false
                // The user declined again, so the toggle must not stay on describing something that is not happening.
                currentToggleLocation(false)
            },
        )
    }

    // Keyed on the full status, not just the grant. The previous version called request() for every not-granted case
    // and noted in a comment that it was "a harmless no-op once permanently denied" — but a no-op is the whole control
    // when it is the only thing the switch does: it flipped, nothing happened, and nothing said why.
    LaunchedEffect(provideLocation, locationPermission.status, isGpsOff) {
        if (!provideLocation) {
            currentStopProvideLocation()
            return@LaunchedEffect
        }
        when (permissionGateAction(locationPermission.status)) {
            PermissionGateAction.PROCEED ->
                if (!isGpsOff) currentStartProvideLocation() else currentShowToast(Res.string.location_disabled)

            PermissionGateAction.REQUEST -> locationPermission.request()

            PermissionGateAction.SHOW_RATIONALE -> showLocationRationale = true

            // Requesting here would do nothing at all, so send the user where the switch can actually be honoured and
            // put it back until it can be.
            PermissionGateAction.OPEN_SETTINGS -> {
                currentToggleLocation(false)
                currentShowToast(locationBlockedToast)
                locationPermission.openAppSettings()
            }
        }
    }

    SwitchListItem(
        text = stringResource(Res.string.provide_device_location_to_mesh),
        leadingIcon = MeshtasticIcons.LocationOn,
        enabled = !isGpsOff,
        checked = provideLocation,
        onClick = { onToggleLocation(!provideLocation) },
    )
}
