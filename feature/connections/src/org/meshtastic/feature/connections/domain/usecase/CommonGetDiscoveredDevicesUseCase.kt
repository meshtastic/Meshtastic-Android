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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import org.meshtastic.core.common.database.DatabaseManager
import org.meshtastic.core.common.util.safeCatchingAll
import org.meshtastic.core.datastore.model.RecentAddress
import org.meshtastic.core.model.Node
import org.meshtastic.core.network.repository.DiscoveredService
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.StringResolver
import org.meshtastic.core.resources.meshtastic
import org.meshtastic.feature.connections.data.RecentAddressesSource
import org.meshtastic.feature.connections.model.DeviceListEntry
import org.meshtastic.feature.connections.model.DiscoveredDevices
import org.meshtastic.feature.connections.model.GetDiscoveredDevicesUseCase

/**
 * The [GetDiscoveredDevicesUseCase] every platform shares. A platform contributes only what differs: its [UsbScanner]
 * and its [BondedBleSource]; Android's names the bonded radios, and desktop and the browser list none.
 */
@Suppress("LongParameterList")
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CommonGetDiscoveredDevicesUseCase(
    private val recentAddressesDataSource: RecentAddressesSource,
    private val nodeRepository: NodeRepository,
    private val databaseManager: DatabaseManager,
    private val nodeManager: NodeManager,
    private val usbScanner: UsbScanner,
    private val bondedBleSource: BondedBleSource,
    private val stringResolver: StringResolver,
) : GetDiscoveredDevicesUseCase {

    @Suppress("LongMethod")
    override fun invoke(
        showMock: Boolean,
        showReplay: Boolean,
        resolvedList: Flow<List<DiscoveredService>>,
    ): Flow<DiscoveredDevices> {
        val nodeDb = nodeRepository.nodeDBbyNum

        return combine(
            nodeDb,
            resolvedList,
            recentAddressesDataSource.recentAddresses,
            usbScanner.scanUsbDevices(),
            bondedBleSource.bondedBleDevices,
            localNodeNums(databaseManager, nodeManager),
        ) { args: Array<Any> ->
            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val db = args[0] as Map<Int, Node>

            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val resolved = args[1] as List<DiscoveredService>

            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val recentList = args[2] as List<RecentAddress>

            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val usbList = args[3] as List<DeviceListEntry.Usb>

            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val bondedBle = args[4] as List<DeviceListEntry.Ble>

            @Suppress("MagicNumber")
            val nums = args[5] as LocalNodeNums

            val defaultName = safeCatchingAll {
                stringResolver.resolve(Res.string.meshtastic)
            }
                .getOrDefault("Meshtastic")
            val processedTcp = processTcpServices(resolved, recentList, defaultName)
            val discoveredTcpAddresses = processedTcp.mapTo(mutableSetOf()) { it.fullAddress }

            val discoveredTcpForUi = matchDiscoveredTcpNodes(processedTcp, db, resolved, databaseManager, nums)
            val recentTcpForUi = buildRecentTcpEntries(recentList, discoveredTcpAddresses, db, nums)

            DiscoveredDevices(
                bleDevices = bondedBle.withLocalNodes(db, nums).sortedBy { it.name },
                discoveredTcpDevices = discoveredTcpForUi,
                recentTcpDevices = recentTcpForUi,
                usbDevices = usbList.withLocalNodes(db, nums),
                virtualDevices = virtualDeviceEntries(showMock, showReplay).withLocalNodes(db, nums),
            )
        }
    }
}
