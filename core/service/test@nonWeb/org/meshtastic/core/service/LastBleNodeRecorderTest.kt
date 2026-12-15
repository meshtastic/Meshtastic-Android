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

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.datastore.FirmwareRecoveryDataSource
import org.meshtastic.core.datastore.di.CorePreferencesDataStore
import org.meshtastic.core.datastore.model.PendingFirmwareRecovery
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.ConnectionIdentity
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals

class LastBleNodeRecorderTest {
    private val serviceRepository = FakeServiceRepository()
    private val nodeRepository = FakeNodeRepository()
    private val nodeManager = FakeNodeManager()
    private val dataSource = RecordingFirmwareRecoveryDataSource()

    private fun recorder() = DefaultLastBleNodeRecorder(serviceRepository, nodeRepository, nodeManager, dataSource)

    private fun handshake(address: String, pioEnv: String? = "rak4631", identityNodeNum: Int = 1) {
        nodeManager.connectionIdentity.value =
            ConnectionIdentity(sessionGeneration = 1, address = address, nodeNum = identityNodeNum, deviceId = null)
        nodeRepository.setMyNodeInfo(myNodeInfo(pioEnv))
        nodeRepository.setOurNode(
            Node(
                num = 1,
                user =
                User.Builder()
                    .also {
                        it.hw_model = HardwareModel.RAK4631
                        it.long_name = "Base"
                    }
                    .build(),
            ),
        )
        serviceRepository.setConnectionState(ConnectionState.Connected)
    }

    @Test
    fun `a completed BLE handshake records the node`() = runTest(UnconfinedTestDispatcher()) {
        recorder().start(backgroundScope)

        handshake("xAA:BB:CC:00:00:01")

        assertEquals(
            listOf(
                PendingFirmwareRecovery(
                    fullAddress = "xAA:BB:CC:00:00:01",
                    hwModel = HardwareModel.RAK4631.value,
                    pioEnv = "rak4631",
                    releaseType = "STABLE",
                    deviceName = "Base",
                ),
            ),
            dataSource.recorded,
        )
    }

    @Test
    fun `a reconnect to the same node records it again`() = runTest(UnconfinedTestDispatcher()) {
        recorder().start(backgroundScope)
        handshake("xAA:BB:CC:00:00:01")

        // A dismiss in between deletes the record, so the reconnect must write it back.
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        serviceRepository.setConnectionState(ConnectionState.Connected)

        assertEquals(2, dataSource.recorded.size)
    }

    @Test
    fun `an identity change within one connection is not recorded`() = runTest(UnconfinedTestDispatcher()) {
        recorder().start(backgroundScope)
        handshake("xAA:BB:CC:00:00:01")

        nodeManager.connectionIdentity.value =
            ConnectionIdentity(sessionGeneration = 2, address = "xAA:BB:CC:00:00:05", nodeNum = 1, deviceId = null)

        assertEquals(1, dataSource.recorded.size)
    }

    @Test
    fun `cached records from another node are not recorded`() = runTest(UnconfinedTestDispatcher()) {
        recorder().start(backgroundScope)

        // The handshake is with node 2 while the repository still holds node 1 from an earlier device.
        handshake("xAA:BB:CC:00:00:05", identityNodeNum = 2)

        assertEquals(0, dataSource.recorded.size)
    }

    @Test
    fun `a USB node is not recorded`() = runTest(UnconfinedTestDispatcher()) {
        recorder().start(backgroundScope)

        handshake("s/dev/ttyACM0")

        assertEquals(0, dataSource.recorded.size)
    }

    @Test
    fun `a node with no firmware build is not recorded`() = runTest(UnconfinedTestDispatcher()) {
        recorder().start(backgroundScope)

        handshake("xAA:BB:CC:00:00:01", pioEnv = null)

        assertEquals(0, dataSource.recorded.size)
    }

    private fun myNodeInfo(pioEnv: String?) = MyNodeInfo(
        myNodeNum = 1,
        hasGPS = false,
        model = null,
        firmwareVersion = null,
        minAppVersion = 0,
        hasWifi = false,
        deviceId = null,
        pioEnv = pioEnv,
    )
}

private class RecordingFirmwareRecoveryDataSource :
    FirmwareRecoveryDataSource(
        object : CorePreferencesDataStore {
            override val data = flowOf<Preferences>(emptyPreferences())

            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                error("the recorder never writes through the store")
        },
    ) {
    val recorded = mutableListOf<PendingFirmwareRecovery>()

    override suspend fun setLastBleNode(node: PendingFirmwareRecovery) {
        recorded += node
    }
}
