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

import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.FakeNodeRepository
import org.meshtastic.core.testing.FakeNotificationPrefs
import org.meshtastic.core.testing.FakeRadioConfigRepository
import org.meshtastic.core.testing.FakeRadioInterfaceService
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
import kotlin.test.assertTrue
import org.meshtastic.proto.MyNodeInfo as ProtoMyNodeInfo

@OptIn(ExperimentalCoroutinesApi::class)
class MeshConfigFlowManagerImplTest {

    private val nodeManager = mock<NodeManager>(MockMode.autofill)
    private val nodeRepository = FakeNodeRepository()
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val analytics = mock<PlatformAnalytics>(MockMode.autofill)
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
        every { nodeManager.nodeDBbyNodeNum } returns emptyMap()
        every { nodeManager.myNodeNum } returns MutableStateFlow(null)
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
        verify { nodeManager.setMyNodeNum(myNodeNum) }
        verify { nodeManager.setMyDeviceId(protoMyNodeInfo.device_id.hex()) }
        verify { nodeManager.setFirmwareVersion(metadata.firmware_version, activeSession) }
        assertEquals(listOf(false), notificationPrefs.eventFirmwareDefaults)
        assertEquals(listOf(myNodeNum to metadata), nodeRepository.insertedMetadata)
        verify { nodeManager.setNodeDbReady(true) }
    }

    @Test
    fun `SDK snapshot applies trusted migrations before publishing readiness`() = testScope.runTest {
        val callOrder = mutableListOf<String>()
        nodeRepository.onInstallConfig = { _, _ ->
            callOrder.add("install")
            listOf(456)
        }
        every { nodeManager.applyTrustedIdentityMigrations(listOf(456)) } calls
            {
                callOrder.add("migrate")
            }
        every { nodeManager.setNodeDbReady(true) } calls
            {
                callOrder.add("ready")
            }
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
        everySuspend { nodeManager.updateNodeStatusAndPersist(any(), any()) } calls
            { call ->
                callOrder.add("status ${call.args[0]} ${call.args[1]}")
            }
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
        every { nodeManager.installNodeInfo(firstNode) } calls { radioInterfaceService.setActiveSession(null) }

        assertFalse(manager.installRadioSnapshot(activeSession, snapshot(listOf(firstNode, secondNode))))

        verify(VerifyMode.exactly(1)) { nodeManager.installNodeInfo(any()) }
        assertTrue(nodeRepository.installedConfigs.isEmpty())
        verify(VerifyMode.exactly(0)) { nodeManager.setNodeDbReady(true) }
    }

    @Test
    fun `a stale session cannot project identity or configuration`() = testScope.runTest {
        radioInterfaceService.setActiveSession(activeSession.copy(generation = 2))
        assertFalse(manager.installRadioSnapshot(activeSession, snapshot()))
        verify(VerifyMode.exactly(0)) { nodeManager.setMyNodeNum(any()) }
        assertEquals(0, radioConfigRepository.clearLocalConfigCount)
    }

    @Test
    fun `a snapshot without my_info installs nothing and reports not installed`() = testScope.runTest {
        assertFalse(manager.installRadioSnapshot(activeSession, snapshot(myInfo = null)))
        verify(VerifyMode.exactly(0)) { nodeManager.setMyNodeNum(any()) }
        assertEquals(0, radioConfigRepository.clearLocalConfigCount)
        verify(VerifyMode.exactly(0)) { nodeManager.setNodeDbReady(true) }
    }

    @Test
    fun `SDK node refresh reinstalls the list without clearing config or publishing readiness again`() =
        testScope.runTest {
            assertTrue(manager.installRadioSnapshot(activeSession, snapshot()))
            manager.installRefreshedNodes(activeSession, emptyList())

            assertEquals(2, nodeRepository.installedConfigs.size)
            assertEquals(1, radioConfigRepository.clearLocalConfigCount)
            verify(VerifyMode.exactly(1)) { nodeManager.setNodeDbReady(true) }
        }
}
