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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.withContext
import org.meshtastic.appshell.di.AppShellCommonAccessors
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.service.MeshServiceOrchestrator

/**
 * Starts [MeshServiceOrchestrator] on composition and stops it on disposal, for a host with no platform service. Such a
 * host has no WorkManager either, so the hourly mesh log cleanup runs for as long as this composition does.
 */
@Composable
fun MeshServiceLifecycle() {
    val orchestrator = remember { graphAccessor<AppShellCommonAccessors>().meshServiceOrchestrator }
    DisposableEffect(Unit) {
        orchestrator.start()
        onDispose { orchestrator.stop() }
    }
    val meshLogCleanup = remember { graphAccessor<AppShellCommonAccessors>().meshLogCleanup }
    LaunchedEffect(meshLogCleanup) { withContext(ioDispatcher) { meshLogCleanup.runHourly() } }
}
