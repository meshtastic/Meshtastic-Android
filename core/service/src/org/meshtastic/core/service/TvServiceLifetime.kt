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
package org.meshtastic.core.service

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

/**
 * Suspends until the app is off screen with no radio operation in flight. A TV has no notification shade to show that a
 * service is running, so it must not outlive the app there; a firmware update still finishes first.
 */
internal suspend fun awaitAppLeft(appState: Flow<Lifecycle.State>, operationActive: Flow<Boolean>) {
    combine(appState, operationActive) { state, busy -> !state.isAtLeast(Lifecycle.State.STARTED) && !busy }
        .first { it }
}
