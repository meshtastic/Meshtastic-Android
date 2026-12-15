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
package org.meshtastic.feature.settings.radio

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.domain.usecase.settings.AdminActionsUseCase
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.Node
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.not_connected
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.ModuleConfig.MeshBeaconConfig
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RadioConfigViewModelRestartTest : RadioConfigViewModelTestBase() {
    @Test
    fun rebootRouteCallsUseCaseAfterMetadataPreflight() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        val preflight = stubAdminPreflight()

        viewModel = createViewModel()

        viewModel.setResponseStateLoading(AdminRoute.REBOOT)
        runCurrent()
        // The destructive action fires only once the metadata preflight answers.
        assertEquals(0, adminActionsUseCase.callsTo(AdminActionsUseCase::reboot).size)

        preflight.complete(AdminResult.Success(DeviceMetadata.Builder().build()))
        runCurrent()

        assertContains(adminActionsUseCase.callsTo(AdminActionsUseCase::reboot), listOf(123))
    }

    @Test
    fun rebootDfuRouteCallsUseCaseAfterMetadataPreflight() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        val preflight = stubAdminPreflight()

        viewModel = createViewModel()

        viewModel.setResponseStateLoading(AdminRoute.REBOOT_DFU)
        runCurrent()
        assertEquals(0, adminActionsUseCase.callsTo(AdminActionsUseCase::rebootToDfu).size)

        preflight.complete(AdminResult.Success(DeviceMetadata.Builder().build()))
        runCurrent()

        assertContains(adminActionsUseCase.callsTo(AdminActionsUseCase::rebootToDfu), listOf(123))
    }

    @Test
    fun `an unacknowledged DFU request settles as success instead of a timeout error`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        adminController.onGetDeviceMetadata = { AdminResult.Success(DeviceMetadata.Builder().build()) }

        viewModel = createViewModel()

        viewModel.setResponseStateLoading(AdminRoute.REBOOT_DFU)
        runCurrent()
        assertContains(adminActionsUseCase.callsTo(AdminActionsUseCase::rebootToDfu), listOf(123))
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        advanceTimeBy(31_000)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    // Guards that the unsent-save check does not outrank the DFU rule at the deadline.
    @Test
    fun `a local DFU request answered with a lost link settles as success at the deadline`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        adminController.onGetDeviceMetadata = { AdminResult.Success(DeviceMetadata.Builder().build()) }
        adminActionsUseCase.onRebootToDfu = { AdminResult.NodeUnreachable }
        viewModel = createViewModel()
        runCurrent()

        viewModel.setResponseStateLoading(AdminRoute.REBOOT_DFU)
        runCurrent()
        assertTrue(nodeRestartTracker.restartExpected.value)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        advanceTimeBy(31_000)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    @Test
    fun `canRebootToDfu is true only for nRF52 hardware`() = runTest {
        val node =
            Node(
                num = 123,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!123"
                        wb.hw_model = HardwareModel.RAK4631
                    }
                    .build(),
            )
        nodeRepository.setNodes(listOf(node))
        deviceHardwareRepository.setHardwareForModel(
            HardwareModel.RAK4631.value,
            DeviceHardware(architecture = "nrf52840"),
        )

        viewModel = createViewModel(destNum = 123)
        advanceUntilIdle()
        assertTrue(viewModel.radioConfigState.value.canRebootToDfu)

        deviceHardwareRepository.setHardwareForModel(
            HardwareModel.RAK4631.value,
            DeviceHardware(architecture = "esp32-s3"),
        )

        viewModel = createViewModel(destNum = 123)
        advanceUntilIdle()
        assertFalse(viewModel.radioConfigState.value.canRebootToDfu)
    }

    @Test
    fun factoryResetRouteCallsUseCaseAfterMetadataPreflight() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        val preflight = stubAdminPreflight()

        viewModel = createViewModel()

        viewModel.setResponseStateLoading(AdminRoute.FACTORY_RESET)
        runCurrent()
        assertEquals(0, adminActionsUseCase.callsTo(AdminActionsUseCase::factoryReset).size)

        preflight.complete(AdminResult.Success(DeviceMetadata.Builder().build()))
        runCurrent()

        assertTrue(adminActionsUseCase.callsTo(AdminActionsUseCase::factoryReset).any { it[0] == 123 })
    }

    @Test
    fun `NODEDB_RESET marks an expected local restart`() = runTest {
        // Firmware reboots after a nodedb reset, so a local reset must open the restart window (like FACTORY_RESET)
        // or the ensuing transport drop surfaces as a surprise disconnect instead of "restarting".
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        adminController.onGetDeviceMetadata = { AdminResult.Success(DeviceMetadata.Builder().build()) }

        viewModel = createViewModel()
        runCurrent()

        viewModel.setResponseStateLoading(AdminRoute.NODEDB_RESET)
        runCurrent()

        assertTrue(adminActionsUseCase.callsTo(AdminActionsUseCase::nodedbReset).any { it[0] == 123 })
        assertTrue(nodeRestartTracker.restartExpected.value)
    }

    // Catches: the DFU half of the deadline rule lost; a remote request never sets restartExpected, so only the DFU
    // clause can settle it as success.
    @Test
    fun `a remote DFU request with no answer settles as success at the deadline`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        adminController.onGetDeviceMetadata = { AdminResult.Success(DeviceMetadata.Builder().build()) }
        viewModel = createViewModel(destNum = 456)

        viewModel.setResponseStateLoading(AdminRoute.REBOOT_DFU)
        runCurrent()
        assertContains(adminActionsUseCase.callsTo(AdminActionsUseCase::rebootToDfu), listOf(456))
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)
        assertFalse(nodeRestartTracker.restartExpected.value)

        advanceTimeBy(31_000)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    @Test
    fun nodeUnreachableDuringAnExpectedRestartLeavesTheSavePending() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        adminController.onSetConfig = { _, _ -> AdminResult.NodeUnreachable }
        viewModel = createViewModel()
        runCurrent()

        nodeRestartTracker.onConnected()
        viewModel.setConfig(
            Config.Builder()
                .also { wb ->
                    wb.network = Config.NetworkConfig.Builder().also { wb -> wb.wifi_enabled = true }.build()
                }
                .build(),
        )
        runCurrent()

        assertTrue(nodeRestartTracker.restartExpected.value)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)
    }

    @Test
    fun `Admin actions call correct useCases`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        // The metadata preflight both gates the action and tells the shutdown branch the node can shut down.
        adminController.onGetDeviceMetadata = {
            AdminResult.Success(DeviceMetadata.Builder().also { wb -> wb.canShutdown = true }.build())
        }

        viewModel = createViewModel()

        // SHUTDOWN
        viewModel.setResponseStateLoading(AdminRoute.SHUTDOWN)
        runCurrent()
        assertContains(adminActionsUseCase.callsTo(AdminActionsUseCase::shutdown), listOf(123))

        // NODEDB_RESET
        viewModel.setResponseStateLoading(AdminRoute.NODEDB_RESET)
        runCurrent()
        assertTrue(adminActionsUseCase.callsTo(AdminActionsUseCase::nodedbReset).any { it[0] == 123 })
    }

    // Regression: the restart-won branch of the request deadline lost or inverted, so a save whose ACK the reboot ate
    // ends in a timeout error instead of restarting.
    @Test
    fun `a reboot-applying save with no answer settles as restarting at the deadline`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel()
        runCurrent()

        nodeRestartTracker.onConnected()
        viewModel.setConfig(
            Config.Builder()
                .also { wb ->
                    wb.network = Config.NetworkConfig.Builder().also { wb -> wb.wifi_enabled = true }.build()
                }
                .build(),
        )
        runCurrent()
        assertTrue(nodeRestartTracker.restartExpected.value)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        advanceTimeBy(31_000)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    // Regression: a save the app never sent, because the link was already down, settled as restarting at the deadline
    // just because a restart window was open.
    @Test
    fun `a save never sent while the node is restarting ends in not connected at the deadline`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        adminController.onSetConfig = { _, _ -> AdminResult.NodeUnreachable }
        viewModel = createViewModel()
        runCurrent()

        // An earlier reboot-applying save opened the window and the node has dropped the link to restart.
        nodeRestartTracker.expectRestart()
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        runCurrent()

        viewModel.setConfig(
            Config.Builder()
                .also { wb ->
                    wb.network = Config.NetworkConfig.Builder().also { wb -> wb.wifi_enabled = true }.build()
                }
                .build(),
        )
        runCurrent()
        assertTrue(nodeRestartTracker.restartExpected.value)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        advanceTimeBy(31_000)
        runCurrent()

        assertEquals(
            ResponseState.Error(UiText.Resource(Res.string.not_connected)),
            viewModel.radioConfigState.value.responseState,
        )
    }

    @Test
    fun `an unsent save stays not connected when the link drops during the restart window`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        adminController.onSetConfig = { _, _ -> AdminResult.NodeUnreachable }
        viewModel = createViewModel()
        runCurrent()

        nodeRestartTracker.expectRestart()
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        runCurrent()
        viewModel.setConfig(
            Config.Builder()
                .also { wb ->
                    wb.network = Config.NetworkConfig.Builder().also { wb -> wb.wifi_enabled = true }.build()
                }
                .build(),
        )
        runCurrent()

        // The link comes back briefly and drops again before the save's deadline.
        serviceRepository.setConnectionState(ConnectionState.Connected)
        runCurrent()
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        runCurrent()
        assertFalse(viewModel.radioConfigState.value.responseState is ResponseState.Success)

        advanceTimeBy(31_000)
        runCurrent()

        assertEquals(
            ResponseState.Error(UiText.Resource(Res.string.not_connected)),
            viewModel.radioConfigState.value.responseState,
        )
    }

    // Guards that only an unsent save fails at the deadline; a sent one keeps the restarting-success.
    @Test
    fun `a sent reboot-applying save answered with a lost link settles as restarting at the deadline`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        adminController.onSetConfig = { _, _ -> AdminResult.NodeUnreachable }
        viewModel = createViewModel()
        runCurrent()

        nodeRestartTracker.onConnected()
        viewModel.setConfig(
            Config.Builder()
                .also { wb ->
                    wb.network = Config.NetworkConfig.Builder().also { wb -> wb.wifi_enabled = true }.build()
                }
                .build(),
        )
        runCurrent()
        assertTrue(nodeRestartTracker.restartExpected.value)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        advanceTimeBy(31_000)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    @Test
    fun `local reboot-applying config save opens the restart window`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel()
        runCurrent()

        nodeRestartTracker.onConnected()
        viewModel.setConfig(
            Config.Builder()
                .also { wb ->
                    wb.network = Config.NetworkConfig.Builder().also { wb -> wb.wifi_enabled = true }.build()
                }
                .build(),
        )
        runCurrent()

        assertTrue(nodeRestartTracker.restartExpected.value)
    }

    @Test
    fun `reboot-applying save resolves to restarting-success when the node drops`() = runTest {
        // The reboot the save triggers eats the routing ACK; the transport-drop during the restart window is the
        // real confirmation, so the save dialog must show success ("restarting") rather than a 30s timeout error.
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel()
        runCurrent()

        nodeRestartTracker.onConnected()
        viewModel.setConfig(
            Config.Builder()
                .also { wb ->
                    wb.network = Config.NetworkConfig.Builder().also { wb -> wb.wifi_enabled = true }.build()
                }
                .build(),
        )
        runCurrent()
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        // The node reboots and the transport drops.
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    @Test
    fun `remote config save does not open the restart window`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)
        runCurrent()

        nodeRestartTracker.onConnected()
        viewModel.setConfig(
            Config.Builder()
                .also { wb ->
                    wb.network = Config.NetworkConfig.Builder().also { wb -> wb.wifi_enabled = true }.build()
                }
                .build(),
        )
        runCurrent()

        assertFalse(nodeRestartTracker.restartExpected.value)
    }

    @Test
    fun `local module save that reboots opens the restart window`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel()
        runCurrent()

        nodeRestartTracker.onConnected()
        viewModel.setModuleConfig(
            ModuleConfig.Builder()
                .also { wb -> wb.mqtt = ModuleConfig.MQTTConfig.Builder().also { wb -> wb.enabled = true }.build() }
                .build(),
        )
        runCurrent()

        assertTrue(nodeRestartTracker.restartExpected.value)
    }

    @Test
    fun `local Mesh Beacon save does not open the restart window`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel()
        runCurrent()

        nodeRestartTracker.onConnected()
        viewModel.setModuleConfig(
            ModuleConfig.Builder()
                .also { wb ->
                    wb.mesh_beacon = MeshBeaconConfig.Builder().also { wb -> wb.broadcast_message = "hi" }.build()
                }
                .build(),
        )
        runCurrent()

        assertFalse(nodeRestartTracker.restartExpected.value)
    }
}
