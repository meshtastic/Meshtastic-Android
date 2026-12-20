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

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import org.meshtastic.feature.xr.di.rememberXrAccessors

/** The palm-up status card in the Full Space scene, fed by [PalmStatusSource]; draws nothing without hand tracking. */
@Composable
internal fun FullSpacePalmCard(permission: HandTrackingPermission, onLeaveRoom: (() -> Unit)? = null) {
    val status = rememberXrAccessors().palmStatusSource.status.collectAsStateWithLifecycle().value ?: return
    PalmStatusCard(status, permission, onLeaveRoom)
}

/** The palm card's contents, kept current by the app; null while it has none to show. */
@SingleIn(AppScope::class)
@Inject
class PalmStatusSource {
    val status = MutableStateFlow<PalmStatus?>(null)
}
