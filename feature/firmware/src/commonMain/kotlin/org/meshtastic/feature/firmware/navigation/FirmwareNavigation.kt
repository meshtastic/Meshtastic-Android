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
package org.meshtastic.feature.firmware.navigation

import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.meshtastic.core.navigation.FirmwareRoute
import org.meshtastic.core.navigation.SettingsRoute
import org.meshtastic.feature.firmware.FirmwareUpdateScreen
import org.meshtastic.feature.firmware.FirmwareUpdateViewModel
import org.meshtastic.feature.firmware.game.ChirpyHopScreen
import org.meshtastic.feature.firmware.game.ChirpyHopViewModel

/** Registers the firmware update screen entries into the Navigation 3 entry provider. */
fun EntryProviderScope<NavKey>.firmwareGraph(backStack: NavBackStack<NavKey>) {
    entry<FirmwareRoute.FirmwareGraph> {
        FirmwareUpdateScreen(
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
            onOpenBluetoothSettings = dropUnlessResumed { backStack.add(SettingsRoute.Bluetooth) },
            viewModel = metroViewModel<FirmwareUpdateViewModel>(),
        )
    }
    entry<FirmwareRoute.FirmwareUpdate> {
        FirmwareUpdateScreen(
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
            onOpenBluetoothSettings = dropUnlessResumed { backStack.add(SettingsRoute.Bluetooth) },
            viewModel = metroViewModel<FirmwareUpdateViewModel>(),
        )
    }
    entry<FirmwareRoute.ChirpyHop> {
        ChirpyHopScreen(
            viewModel = metroViewModel<ChirpyHopViewModel>(),
            onNavigateUp = dropUnlessResumed { backStack.removeLastOrNull() },
        )
    }
}
