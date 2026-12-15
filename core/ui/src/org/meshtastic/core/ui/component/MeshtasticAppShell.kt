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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.meshtastic.core.navigation.FirmwareRoute
import org.meshtastic.core.navigation.MultiBackstack
import org.meshtastic.core.navigation.NodeDetailRoute
import org.meshtastic.core.navigation.NodesRoute
import org.meshtastic.core.ui.util.LocalMeasurementSystem
import org.meshtastic.core.ui.util.LocalMeshActivity
import org.meshtastic.core.ui.util.LocalNoiseFloor
import org.meshtastic.core.ui.util.LocalSnrLimit
import org.meshtastic.core.ui.viewmodel.UIViewModel

/**
 * Shared shell for setting up global UI logic across platforms (Android, Desktop).
 *
 * This component handles deep linking, shared dialogs (via [MeshtasticCommonAppSetup]), and provides the global
 * [MeshtasticSnackbarProvider]. Platform entry points should wrap their navigation layout inside this shell.
 */
@Suppress("ViewModelForwarding")
@Composable
fun MeshtasticAppShell(
    multiBackstack: MultiBackstack,
    uiViewModel: UIViewModel,
    hostModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    LaunchedEffect(uiViewModel) {
        uiViewModel.navigationDeepLink.collect { navKeys ->
            multiBackstack.handleDeepLink(navKeys)
            uiViewModel.onDeepLinkHandled()
        }
    }

    MeshtasticCommonAppSetup(
        uiViewModel = uiViewModel,
        isFirmwareUpdateOpen = multiBackstack.activeBackStack.lastOrNull() is FirmwareRoute,
        onUpdateFirmware = { multiBackstack.handleDeepLink(listOf(FirmwareRoute.FirmwareGraph)) },
        onNavigateToTracerouteMap = { destNum, requestId, logUuid ->
            multiBackstack.handleDeepLink(
                listOf(
                    NodesRoute.Nodes,
                    NodeDetailRoute.TracerouteMap(destNum = destNum, requestId = requestId, logUuid = logUuid),
                ),
            )
        },
    )

    // Provided once here so signal-quality rating is relative to the radio's demodulation floor (and blends in the
    // noise floor, design#15) and units follow the locale across all screens without per-screen plumbing.
    val snrLimit by uiViewModel.snrLimit.collectAsStateWithLifecycle()
    val noiseFloor by uiViewModel.noiseFloor.collectAsStateWithLifecycle()
    val measurementSystem by uiViewModel.measurementSystem.collectAsStateWithLifecycle()

    MeshtasticSnackbarProvider(snackbarManager = uiViewModel.snackbarManager, hostModifier = hostModifier) {
        // Provide the activity FLOW (stable ref) — not a collected value — so it costs no recomposition; only the
        // local-node connection badge collects it, animating in the draw phase. See LocalMeshActivity.
        CompositionLocalProvider(
            LocalSnrLimit provides snrLimit,
            LocalNoiseFloor provides noiseFloor,
            LocalMeasurementSystem provides measurementSystem,
            LocalMeshActivity provides uiViewModel.meshActivity,
        ) {
            content()
        }
    }
}
