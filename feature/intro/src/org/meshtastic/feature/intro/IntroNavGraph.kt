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
package org.meshtastic.feature.intro

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import org.meshtastic.core.ui.util.PermissionStatus
import org.meshtastic.core.ui.util.PermissionUiState

/** Navigation graph for the application introduction / onboarding flow. */
@Suppress("LongMethod")
internal fun EntryProviderScope<NavKey>.introGraph(
    backStack: NavBackStack<NavKey>,
    viewModel: IntroViewModel,
    onDone: () -> Unit,
    tvMode: Boolean = false,
) {
    fun navigateToNext(current: NavKey, permissions: IntroPermissions, permissionsGranted: Boolean = true) {
        val next =
            viewModel.getNextKey(
                currentKey = current,
                allPermissionsGranted = permissionsGranted,
                bluetoothRequiresLocation = permissions.bluetoothRequiresLocation,
                bluetoothSupported = permissions.bluetoothSupported,
                criticalAlertsConfigurable = permissions.criticalAlertsConfigurable,
                locationSupported = permissions.locationSupported,
                tvMode = tvMode,
            )
        if (next != null) {
            backStack.add(next)
        } else {
            onDone()
        }
    }

    /** The one action behind every permission screen's primary button, resolved by [introPermissionAction]. */
    fun onPrimaryAction(state: PermissionUiState, current: NavKey, permissions: IntroPermissions) {
        when (introPermissionAction(state.status)) {
            IntroPermissionAction.ADVANCE -> navigateToNext(current, permissions)

            // A page cannot open the browser's site settings; the notice says where to go, and the flow moves on.
            IntroPermissionAction.OPEN_SETTINGS ->
                if (permissions.inBrowser) navigateToNext(current, permissions) else state.openAppSettings()

            IntroPermissionAction.REQUEST -> state.request()
        }
    }

    entry<Welcome> {
        val permissions = LocalIntroPermissions.current
        WelcomeScreen(onGetStarted = { navigateToNext(Welcome, permissions) })
    }

    entry<Bluetooth> {
        val permissions = LocalIntroPermissions.current
        BluetoothScreen(
            status = permissions.bluetooth.status,
            requiresLocation = permissions.bluetoothRequiresLocation,
            inBrowser = permissions.inBrowser,
            runtimeGated = permissions.bluetooth.isRuntimeGated,
            onSkip = { navigateToNext(Bluetooth, permissions) },
            onPrimaryAction = { onPrimaryAction(permissions.bluetooth, Bluetooth, permissions) },
        )
    }

    entry<Location> {
        val permissions = LocalIntroPermissions.current
        LocationScreen(
            status = permissions.location.status,
            inBrowser = permissions.inBrowser,
            onSkip = { navigateToNext(Location, permissions) },
            onPrimaryAction = { onPrimaryAction(permissions.location, Location, permissions) },
        )
    }

    entry<Notifications> {
        val permissions = LocalIntroPermissions.current
        val notificationPermission = permissions.notification
        // Null means the platform doesn't gate notifications at runtime, so there is nothing to configure here.
        val status = notificationPermission?.status ?: PermissionStatus.GRANTED
        NotificationsScreen(
            status = status,
            inBrowser = permissions.inBrowser,
            onSkip = onDone,
            onPrimaryAction = {
                if (notificationPermission == null) {
                    navigateToNext(Notifications, permissions, permissionsGranted = true)
                } else {
                    onPrimaryAction(notificationPermission, Notifications, permissions)
                }
            },
        )
    }

    entry<CriticalAlerts> {
        val settingsNavigator = LocalIntroSettingsNavigator.current
        CriticalAlertsScreen(
            onSkip = onDone,
            onConfigure = {
                settingsNavigator.openCriticalAlertsSettings()
                onDone()
            },
        )
    }
}
