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

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex

/**
 * Serializes device-activation workflows so one selection's activation cannot interleave with another's mid-way: the
 * explicit switch ([RadioControllerImpl]) holds it across its disconnect, database switch, admission claim and
 * transport selection, and the service startup and mid-session database sync ([MeshServiceOrchestrator]) hold it across
 * the same kinds of steps for the selection they captured. App-scoped: every injector shares one instance.
 */
@SingleIn(AppScope::class)
@Inject
class DeviceSwitchMutex {
    val mutex = Mutex()
}
