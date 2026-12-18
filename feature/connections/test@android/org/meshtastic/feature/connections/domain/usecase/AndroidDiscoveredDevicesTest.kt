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

import app.cash.turbine.test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.datastore.model.RecentAddress
import org.meshtastic.core.network.repository.DiscoveredService
import org.meshtastic.core.repository.ConnectionIdentity
import org.meshtastic.core.testing.ble.FakeBleDevice
import org.meshtastic.core.testing.ble.FakeBluetoothRepository
import org.meshtastic.core.testing.database.FakeDatabaseManager
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakeStringResolver
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.feature.connections.FakeUsbRepository
import org.meshtastic.feature.connections.data.RecentAddressesSource
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Drives [CommonGetDiscoveredDevicesUseCase] with Android's scanner and bonded-radio source. Bonded radios come from
 * [FakeBluetoothRepository.state], the seam `AndroidBluetoothRepository` fills from `BluetoothAdapter.bondedDevices`.
 */
class AndroidDiscoveredDevicesTest {
    // Issue #8228: SD7T advertises SD7T_964e, the last two bytes of its MAC. On firmware 2.8 its node number is the
    // crc32 of its public key, while ptzm, another node on the mesh, has an id that happens to end in 964e.
    private val sd7tRadio = FakeBleDevice(address = "AA:BB:CC:DD:96:4E", name = "SD7T_964e")
    private val sd7tAddress = "x${sd7tRadio.address}"
    private val sd7t = TestDataFactory.createTestNode(num = 0x1A2B3C4D, userId = "!1a2b3c4d", longName = "SD7T")
    private val ptzm = TestDataFactory.createTestNode(num = 0x5E6F964E, userId = "!5e6f964e", longName = "ptzm")

    private val bluetoothRepository = FakeBluetoothRepository()
    private val nodeRepository = FakeNodeRepository().apply { setNodes(listOf(sd7t, ptzm)) }
    private val databaseManager = FakeDatabaseManager()
    private val nodeManager = FakeNodeManager()
    private val identityFlow = nodeManager.connectionIdentity
    private val recentAddresses =
        object : RecentAddressesSource {
            override val recentAddresses = MutableStateFlow(emptyList<RecentAddress>())

            override suspend fun add(address: RecentAddress) = Unit

            override suspend fun remove(address: String) = Unit
        }

    private val useCase =
        CommonGetDiscoveredDevicesUseCase(
            recentAddressesDataSource = recentAddresses,
            nodeRepository = nodeRepository,
            databaseManager = databaseManager,
            nodeManager = nodeManager,
            usbScanner =
            AndroidUsbScanner(
                usbRepository = FakeUsbRepository(),
                radioInterfaceService = FakeRadioInterfaceService(CoroutineScope(Job())),
                usbManagerLazy = lazy { error("no USB device is attached, so no permission is checked") },
            ),
            bondedBleSource = AndroidBondedBleSource(bluetoothRepository),
            stringResolver = FakeStringResolver(),
        )

    private val resolved = MutableStateFlow(emptyList<DiscoveredService>())

    @Test
    fun `paired radio shows the node it reported at association never the node sharing its name suffix`() = runTest {
        bluetoothRepository.setBondedDevices(listOf(sd7tRadio))
        databaseManager.switchActiveDatabase(sd7tAddress)
        databaseManager.associateDevice(sd7tAddress, sd7t.num, deviceId = null) { true }

        useCase.invoke(showMock = false, showReplay = false, resolvedList = resolved).test {
            assertEquals(sd7t, awaitItem().bleDevices.single().node)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `paired radio with no recorded node number shows no node even when another node id ends in its suffix`() =
        runTest {
            bluetoothRepository.setBondedDevices(listOf(sd7tRadio))

            useCase.invoke(showMock = false, showReplay = false, resolvedList = resolved).test {
                assertEquals(null, awaitItem().bleDevices.single().node)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `paired radios are listed by name whatever order the platform returns them in`() = runTest {
        bluetoothRepository.setBondedDevices(
            listOf(
                FakeBleDevice(address = "AA:BB:CC:DD:00:01", name = "Zulu_0001"),
                sd7tRadio,
                FakeBleDevice(address = "AA:BB:CC:DD:00:02", name = "Alpha_0002"),
            ),
        )

        useCase.invoke(showMock = false, showReplay = false, resolvedList = resolved).test {
            assertEquals(listOf("Alpha_0002", "SD7T_964e", "Zulu_0001"), awaitItem().bleDevices.map { it.name })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `connected TCP radio whose own node has not arrived shows no node not the node it announces`() = runTest {
        // Handshake done, the radio's own NodeInfo not yet in the node DB; it still announces ptzm's id over mDNS.
        val ownNum = 0x0BADF00D
        databaseManager.existingDatabases += "t192.168.1.50"
        identityFlow.value = ConnectionIdentity(1L, "t192.168.1.50", ownNum, deviceId = null)
        resolved.value = listOf(DiscoveredService("ptzm", "192.168.1.50", 4403, mapOf("id" to "!5e6f964e")))

        useCase.invoke(showMock = false, showReplay = false, resolvedList = resolved).test {
            assertEquals(null, expectMostRecentItem().discoveredTcpDevices.single().node)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `bonded devices that are not Meshtastic radios are not offered`() = runTest {
        bluetoothRepository.setBondedDevices(
            listOf(FakeBleDevice(address = "AA:BB:CC:DD:00:09", name = "Car Stereo"), sd7tRadio),
        )

        useCase.invoke(showMock = false, showReplay = false, resolvedList = resolved).test {
            assertEquals(listOf("SD7T_964e"), awaitItem().bleDevices.map { it.name })
            cancelAndIgnoreRemainingEvents()
        }
    }
}
