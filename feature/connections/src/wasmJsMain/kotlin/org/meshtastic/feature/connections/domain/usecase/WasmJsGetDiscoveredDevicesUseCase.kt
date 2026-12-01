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
package org.meshtastic.feature.connections.domain.usecase

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import org.meshtastic.core.common.database.DatabaseManager
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.feature.connections.data.RecentAddressesSource
import org.meshtastic.feature.connections.model.GetDiscoveredDevicesUseCase

/**
 * wasmJs binding for [GetDiscoveredDevicesUseCase] — same shape as [JvmGetDiscoveredDevicesUseCase], with
 * [WasmJsUsbScanner] providing real Web Serial-backed USB discovery. Found via an actual browser load
 * (`NoDefinitionFoundException` for [GetDiscoveredDevicesUseCase], since [CommonGetDiscoveredDevicesUseCase] is
 * deliberately un-annotated in commonMain — see its own KDoc), not a compile-time check.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<GetDiscoveredDevicesUseCase>())
class WasmJsGetDiscoveredDevicesUseCase(
    recentAddressesDataSource: RecentAddressesSource,
    nodeRepository: NodeRepository,
    databaseManager: DatabaseManager,
    nodeManager: NodeManager,
    usbScanner: WasmJsUsbScanner,
) : CommonGetDiscoveredDevicesUseCase(
    recentAddressesDataSource,
    nodeRepository,
    databaseManager,
    nodeManager,
    usbScanner,
)
