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
package org.meshtastic.core.data.manager

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeNotificationPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.NodeInfo
import org.meshtastic.sdk.ConfigBundle
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.RadioSessionEvent
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.meshtastic.proto.MyNodeInfo as ProtoMyNodeInfo

@OptIn(ExperimentalCoroutinesApi::class)
class MeshConfigFlowManagerImplTest {

    private val nodeManager = FakeNodeManager()
    private val nodeRepository = FakeNodeRepository()
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val analytics = FakePlatformAnalytics()
    private val notificationPrefs = FakeNotificationPrefs()
    private val radioInterfaceService = FakeRadioInterfaceService()

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var manager: MeshConfigFlowManagerImpl

    private val myNodeNum = 12345
    private val activeSession = RadioSessionContext(generation = 0L, address = "tcp:test-node")

    private val protoMyNodeInfo =
        ProtoMyNodeInfo.Builder()
            .also { wb ->
                wb.my_node_num = myNodeNum
                wb.min_app_version = 30000
                wb.device_id = "test-device".encodeUtf8()
                wb.pio_env = ""
            }
            .build()

    private val metadata =
        DeviceMetadata.Builder()
            .also { wb ->
                wb.firmware_version = "2.6.0"
                wb.hw_model = HardwareModel.HELTEC_V3
                wb.hasWifi = false
            }
            .build()

    @BeforeTest
    fun setUp() {
        radioInterfaceService.setActiveSession(activeSession)
        radioInterfaceService.sessionActiveResolver = { radioInterfaceService.activeSession.value == it }

        manager =
            MeshConfigFlowManagerImpl(
                nodeManager = nodeManager,
                nodeRepository = nodeRepository,
                radioConfigRepository = radioConfigRepository,
                analytics = analytics,
                notificationPrefs = notificationPrefs,
                radioInterfaceService = radioInterfaceService,
            )
    }

    private fun snapshot(
        nodes: List<NodeInfo> = emptyList(),
        moduleConfigs: List<ModuleConfig> = emptyList(),
        myInfo: ProtoMyNodeInfo? = protoMyNodeInfo,
        metadata: DeviceMetadata = this.metadata,
    ) = RadioSessionEvent.Ready(
        sessionId = 1L,
        myInfo = myInfo,
        configBundle =
        ConfigBundle(
            myInfo = protoMyNodeInfo,
            metadata = metadata,
            configs = emptyList(),
            moduleConfigs = moduleConfigs,
        ),
        channels = emptyList(),
        nodes = nodes.associateBy { NodeId(it.num) },
    )

    @Test
    fun `SDK snapshot projects identity and capabilities`() = testScope.runTest {
        assertTrue(manager.installRadioSnapshot(activeSession, snapshot()))
        assertEquals(listOf<Int?>(myNodeNum), nodeManager.myNodeNumCalls)
        assertEquals(protoMyNodeInfo.device_id.hex(), nodeManager.myDeviceId.value)
        assertEquals(
            listOf<Pair<String?, RadioSessionContext?>>(metadata.firmware_version to activeSession),
            nodeManager.firmwareVersions,
        )
        assertEquals(listOf(false), notificationPrefs.eventFirmwareDefaults)
        assertEquals(listOf(myNodeNum to metadata), nodeRepository.insertedMetadata)
        assertTrue(true in nodeManager.nodeDbReadyCalls)
    }

    @Test
    fun `SDK snapshot publishes the handshake firmware version as the connection identity`() = testScope.runTest {
        assertTrue(manager.installRadioSnapshot(activeSession, snapshot()))

        val identity =
            checkNotNull(nodeManager.connectionIdentity.value) { "the snapshot publishes the identity first" }
        assertEquals(metadata.firmware_version, identity.firmwareVersion)
        assertEquals(myNodeNum, identity.nodeNum)
        assertEquals(activeSession.generation, identity.sessionGeneration)
        assertEquals(activeSession.address, identity.address)
    }

    @Test
    fun `a blank snapshot firmware version publishes an identity without a version`() = testScope.runTest {
        val blank =
            DeviceMetadata.Builder()
                .also { wb ->
                    wb.firmware_version = " "
                    wb.hw_model = HardwareModel.HELTEC_V3
                    wb.hasWifi = false
                }
                .build()

        assertTrue(manager.installRadioSnapshot(activeSession, snapshot(metadata = blank)))

        val identity =
            checkNotNull(nodeManager.connectionIdentity.value) { "the snapshot publishes the identity first" }
        assertNull(identity.firmwareVersion, "a blank reported version is not a usable identity version")
        assertEquals(myNodeNum, identity.nodeNum)
    }

    @Test
    fun `SDK snapshot applies trusted migrations before publishing readiness`() = testScope.runTest {
        val callOrder = mutableListOf<String>()
        nodeRepository.onInstallConfig = { _, _ ->
            callOrder.add("install")
            listOf(456)
        }
        nodeManager.onApplyTrustedIdentityMigrations = { removed ->
            assertEquals(listOf(456), removed.toList())
            callOrder.add("migrate")
        }
        nodeManager.onSetNodeDbReady = { ready -> if (ready) callOrder.add("ready") }
        assertTrue(manager.installRadioSnapshot(activeSession, snapshot()))
        assertEquals(listOf("install", "migrate", "ready"), callOrder)
    }

    @Test
    fun `SDK snapshot applies the local node status before installing the node list`() = testScope.runTest {
        val status =
            ModuleConfig.Builder()
                .also {
                    it.statusmessage =
                        ModuleConfig.StatusMessageConfig.Builder().also { s -> s.node_status = "On duty" }.build()
                }
                .build()
        val callOrder = mutableListOf<String>()
        nodeManager.onUpdateNodeStatusAndPersist = { num, status -> callOrder.add("status $num $status") }
        nodeRepository.onInstallConfig = { _, _ ->
            callOrder.add("install")
            emptyList()
        }

        assertTrue(manager.installRadioSnapshot(activeSession, snapshot(moduleConfigs = listOf(status))))
        assertEquals(listOf("status $myNodeNum On duty", "install"), callOrder)
    }

    @Test
    fun `session revocation during a snapshot stops remaining persistence and readiness`() = testScope.runTest {
        val firstNode = NodeInfo.Builder().also { it.num = 100 }.build()
        val secondNode = NodeInfo.Builder().also { it.num = 200 }.build()
        nodeManager.onInstallNodeInfo = { if (it == firstNode) radioInterfaceService.setActiveSession(null) }

        assertFalse(manager.installRadioSnapshot(activeSession, snapshot(listOf(firstNode, secondNode))))

        assertEquals(listOf(firstNode), nodeManager.installedNodeInfos)
        assertTrue(nodeRepository.installedConfigs.isEmpty())
        assertFalse(true in nodeManager.nodeDbReadyCalls)
    }

    @Test
    fun `a stale session cannot project identity or configuration`() = testScope.runTest {
        radioInterfaceService.setActiveSession(activeSession.copy(generation = 2))
        assertFalse(manager.installRadioSnapshot(activeSession, snapshot()))
        assertTrue(nodeManager.myNodeNumCalls.isEmpty())
        assertEquals(0, radioConfigRepository.clearLocalConfigCount)
    }

    @Test
    fun `a snapshot without my_info installs nothing and reports not installed`() = testScope.runTest {
        assertFalse(manager.installRadioSnapshot(activeSession, snapshot(myInfo = null)))
        assertTrue(nodeManager.myNodeNumCalls.isEmpty())
        assertEquals(0, radioConfigRepository.clearLocalConfigCount)
        assertFalse(true in nodeManager.nodeDbReadyCalls)
    }

    @Test
    fun `SDK node refresh reinstalls the list without clearing config or publishing readiness again`() =
        testScope.runTest {
            assertTrue(manager.installRadioSnapshot(activeSession, snapshot()))
            manager.installRefreshedNodes(activeSession, emptyList())

            assertEquals(2, nodeRepository.installedConfigs.size)
            assertEquals(1, radioConfigRepository.clearLocalConfigCount)
            assertEquals(1, nodeManager.nodeDbReadyCalls.count { it })
        }
}
