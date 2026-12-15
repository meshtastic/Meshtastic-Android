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

import android.hardware.usb.UsbManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.meshtastic.core.ble.BluetoothRepository
import org.meshtastic.core.common.database.DatabaseManager
import org.meshtastic.core.datastore.model.RecentAddress
import org.meshtastic.core.model.Node
import org.meshtastic.core.network.repository.DiscoveredService
import org.meshtastic.core.network.repository.UsbRepository
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.StringResolver
import org.meshtastic.core.resources.meshtastic
import org.meshtastic.feature.connections.data.RecentAddressesSource
import org.meshtastic.feature.connections.model.AndroidUsbDeviceData
import org.meshtastic.feature.connections.model.DeviceListEntry
import org.meshtastic.feature.connections.model.DiscoveredDevices
import org.meshtastic.feature.connections.model.GetDiscoveredDevicesUseCase
import org.meshtastic.feature.connections.model.getMeshtasticShortName

@Suppress("LongParameterList")
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidGetDiscoveredDevicesUseCase(
    private val bluetoothRepository: BluetoothRepository,
    private val recentAddressesDataSource: RecentAddressesSource,
    private val nodeRepository: NodeRepository,
    private val databaseManager: DatabaseManager,
    private val nodeManager: NodeManager,
    private val usbRepository: UsbRepository,
    private val radioInterfaceService: RadioInterfaceService,
    private val usbManagerLazy: Lazy<UsbManager?>,
    private val stringResolver: StringResolver,
) : GetDiscoveredDevicesUseCase {
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    override fun invoke(
        showMock: Boolean,
        showReplay: Boolean,
        resolvedList: Flow<List<DiscoveredService>>,
    ): Flow<DiscoveredDevices> {
        val nodeDb = nodeRepository.nodeDBbyNum

        // Filter out non-Meshtastic peripherals (headphones, cars, watches, etc.).
        // BluetoothAdapter.bondedDevices returns every bonded device on the phone, so we
        // must restrict the picker to entries whose advertised name matches the
        // Meshtastic firmware pattern (see MeshtasticBleConstants.BLE_NAME_PATTERN).
        val bondedBleFlow =
            bluetoothRepository.state.map { ble ->
                ble.bondedDevices.filter { it.getMeshtasticShortName() != null }.map { DeviceListEntry.Ble(it) }
            }

        val processedTcpFlow =
            combine(resolvedList, recentAddressesDataSource.recentAddresses) { tcpServices, recentList ->
                val defaultName = stringResolver.resolve(Res.string.meshtastic)
                processTcpServices(tcpServices, recentList, defaultName)
            }

        val usbDevicesFlow =
            usbRepository.serialDevices.map { usb ->
                usb.map { (stableKey, d) ->
                    DeviceListEntry.Usb(
                        usbData = AndroidUsbDeviceData(d),
                        name = d.device.deviceName,
                        // Address must be the stable map key, not the device path: the path (deviceName) is reassigned
                        // on every re-enumeration, so a path-based saved address can't survive a reboot/replug.
                        fullAddress =
                        radioInterfaceService.toInterfaceAddress(
                            org.meshtastic.core.model.InterfaceId.SERIAL,
                            stableKey,
                        ),
                        bonded = usbManagerLazy.value?.hasPermission(d.device) == true,
                    )
                }
            }

        return combine(
            nodeDb,
            bondedBleFlow,
            processedTcpFlow,
            usbDevicesFlow,
            resolvedList,
            recentAddressesDataSource.recentAddresses,
            localNodeNums(databaseManager, nodeManager),
        ) { args: Array<Any> ->
            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val db = args[0] as Map<Int, Node>

            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val bondedBle = args[1] as List<DeviceListEntry.Ble>

            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val processedTcp = args[2] as List<DeviceListEntry.Tcp>

            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val usbDevices = args[3] as List<DeviceListEntry.Usb>

            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val resolved = args[4] as List<DiscoveredService>

            @Suppress("UNCHECKED_CAST", "MagicNumber")
            val recentList = args[5] as List<RecentAddress>

            @Suppress("MagicNumber")
            val nums = args[6] as LocalNodeNums

            val bleForUi = bondedBle.withLocalNodes(db, nums).sortedBy { it.name }
            val usbForUi = usbDevices.withLocalNodes(db, nums)
            val virtualForUi = virtualDeviceEntries(showMock, showReplay).withLocalNodes(db, nums)

            val discoveredTcpForUi = matchDiscoveredTcpNodes(processedTcp, db, resolved, databaseManager, nums)
            val discoveredTcpAddresses = processedTcp.map { it.fullAddress }.toSet()
            val recentTcpForUi = buildRecentTcpEntries(recentList, discoveredTcpAddresses, db, nums)

            DiscoveredDevices(
                bleDevices = bleForUi,
                usbDevices = usbForUi,
                discoveredTcpDevices = discoveredTcpForUi,
                recentTcpDevices = recentTcpForUi,
                virtualDevices = virtualForUi,
            )
        }
    }
}
