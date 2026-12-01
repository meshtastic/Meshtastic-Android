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
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.NeighborInfoResponseProvider
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.ServiceStateWriter
import org.meshtastic.core.repository.TracerouteResponseProvider

/** Android DI binding of the shared [ServiceRepositoryImpl]. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<ServiceRepository>())
@ContributesBinding(AppScope::class, binding = binding<ConnectionStateProvider>())
@ContributesBinding(AppScope::class, binding = binding<TracerouteResponseProvider>())
@ContributesBinding(AppScope::class, binding = binding<NeighborInfoResponseProvider>())
@ContributesBinding(AppScope::class, binding = binding<ServiceStateWriter>())
class AndroidServiceRepository : ServiceRepositoryImpl()
