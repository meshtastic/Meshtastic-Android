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
 * JVM/Desktop binding for [org.meshtastic.feature.connections.model.GetDiscoveredDevicesUseCase].
 *
 * The common use-case body lives in [CommonGetDiscoveredDevicesUseCase] (un-annotated, so it does not collide with the
 * Android impl). This thin subclass contributes it only for JVM/Desktop targets, where [JvmUsbScanner] supplies the USB
 * data source.
 *
 * The explicit `binding` is required because the [GetDiscoveredDevicesUseCase] interface is implemented on the parent
 * [CommonGetDiscoveredDevicesUseCase], not directly.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<GetDiscoveredDevicesUseCase>())
class JvmGetDiscoveredDevicesUseCase(
    recentAddressesDataSource: RecentAddressesSource,
    nodeRepository: NodeRepository,
    databaseManager: DatabaseManager,
    nodeManager: NodeManager,
    usbScanner: UsbScanner,
) : CommonGetDiscoveredDevicesUseCase(
    recentAddressesDataSource,
    nodeRepository,
    databaseManager,
    nodeManager,
    usbScanner,
)
