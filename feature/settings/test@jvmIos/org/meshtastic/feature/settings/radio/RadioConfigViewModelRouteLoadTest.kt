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

import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.AdminController
import org.meshtastic.core.testing.radio.FakeStaticRadioConfigRepository
import org.meshtastic.feature.settings.navigation.ConfigRoute
import org.meshtastic.feature.settings.navigation.ModuleRoute
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceConnectionStatus
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.ExcludedModules
import org.meshtastic.proto.LoRaPresetGroup
import org.meshtastic.proto.LoRaRegionPresetMap
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.ModuleConfig.MeshBeaconConfig
import org.meshtastic.proto.Routing
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RadioConfigViewModelRouteLoadTest : RadioConfigViewModelTestBase() {
    @Test
    fun `route read fan-out flags match multi-request loaders`() {
        assertEquals(
            setOf(ConfigRoute.CHANNELS, ConfigRoute.LORA, ConfigRoute.NETWORK, ConfigRoute.USER),
            ConfigRoute.entries.filter(ConfigRoute::hasReadFanOut).toSet(),
        )
        assertEquals(
            setOf(ModuleRoute.CANNED_MESSAGE, ModuleRoute.EXT_NOTIFICATION, ModuleRoute.MESH_BEACON),
            ModuleRoute.entries.filter(ModuleRoute::hasReadFanOut).toSet(),
        )
    }

    @Test
    fun `USER route reads the status message config on capable firmware`() = runTest {
        val node =
            Node(
                num = 123,
                user = User.Builder().also { wb -> wb.id = "!123" }.build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.8.0" }.build(),
            )
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel(destNum = 123)

        viewModel.setResponseStateLoading(ConfigRoute.USER)
        advanceUntilIdle()

        assertContains(
            adminController.callsTo(AdminController::getModuleConfig),
            listOf(123, AdminMessage.ModuleConfigType.STATUSMESSAGE_CONFIG.value),
        )
    }

    @Test
    fun `USER route skips the status message config on firmware without the module`() = runTest {
        val node =
            Node(
                num = 123,
                user = User.Builder().also { wb -> wb.id = "!123" }.build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.7.19" }.build(),
            )
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel(destNum = 123)

        viewModel.setResponseStateLoading(ConfigRoute.USER)
        advanceUntilIdle()

        assertEquals(0, adminController.callsTo(AdminController::getModuleConfig).size)
    }

    @Test
    fun `USER route skips the status message config when the firmware compiled the module out`() = runTest {
        val metadata =
            DeviceMetadata.Builder()
                .also { wb ->
                    wb.firmware_version = "2.8.0"
                    wb.excluded_modules = ExcludedModules.STATUSMESSAGE_CONFIG.value
                }
                .build()
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build(), metadata = metadata)
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel(destNum = 123)

        viewModel.setResponseStateLoading(ConfigRoute.USER)
        advanceUntilIdle()

        assertContains(adminController.callsTo(AdminController::getOwner), listOf(123))
        assertEquals(0, adminController.callsTo(AdminController::getModuleConfig).size)
    }

    @Test
    fun `MESH_BEACON route on a remote node reads the beacon module config plus LoRa config and channel 0`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode =
            Node(
                num = 456,
                user = User.Builder().also { wb -> wb.id = "!456" }.build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.8.0" }.build(),
            )
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.setResponseStateLoading(ModuleRoute.MESH_BEACON)
        advanceUntilIdle()

        // Pins ModuleRoute.MESH_BEACON.type: the default (0) would fetch MQTT_CONFIG instead.
        assertContains(
            adminController.callsTo(AdminController::getModuleConfig),
            listOf(456, AdminMessage.ModuleConfigType.MESHBEACON_CONFIG.value),
        )
        assertEquals(
            0,
            adminController.callsTo(AdminController::getModuleConfig).count {
                it[0] == 456 && it[1] == AdminMessage.ModuleConfigType.MQTT_CONFIG.value
            },
        )
        // Pins the loadModuleRoute fan-out that fills the editor's region gate and channel picker.
        assertContains(adminController.callsTo(AdminController::getChannel), listOf(456, 0))
        assertContains(
            adminController.callsTo(AdminController::getConfig),
            listOf(456, AdminMessage.ConfigType.LORA_CONFIG.value),
        )
    }

    @Test
    fun `MESH_BEACON route skips the module get on firmware without the module but still reads LoRa and channel 0`() =
        runTest {
            val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
            val remoteNode =
                Node(
                    num = 456,
                    user = User.Builder().also { wb -> wb.id = "!456" }.build(),
                    metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.7.19" }.build(),
                )
            nodeRepository.setNodes(listOf(localNode, remoteNode))
            nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
            viewModel = createViewModel(destNum = 456)

            viewModel.setResponseStateLoading(ModuleRoute.MESH_BEACON)
            advanceUntilIdle()

            // Pins the supportsMeshBeacon gate: firmware without the module never answers, so no get is issued. The
            // module list already hides the route on such firmware; this keeps the view model safe if reached directly.
            assertEquals(0, adminController.callsTo(AdminController::getModuleConfig).size)
            assertContains(adminController.callsTo(AdminController::getChannel), listOf(456, 0))
            assertContains(
                adminController.callsTo(AdminController::getConfig),
                listOf(456, AdminMessage.ConfigType.LORA_CONFIG.value),
            )
        }

    @Test
    fun `MESH_BEACON remote read completes only after all three responses land`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode =
            Node(
                num = 456,
                user = User.Builder().also { wb -> wb.id = "!456" }.build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.8.0" }.build(),
            )
        val beacon =
            MeshBeaconConfig.Builder()
                .also { wb ->
                    wb.broadcast_offer_region = Config.LoRaConfig.RegionCode.US
                    wb.broadcast_message = "join us"
                }
                .build()
        val channelReply = CompletableDeferred<AdminResult<Channel>>()
        val loraReply = CompletableDeferred<AdminResult<Config>>()
        val beaconReply = CompletableDeferred<AdminResult<ModuleConfig>>()
        adminController.onGetChannel = { _, _ -> channelReply.await() }
        adminController.onGetConfig = { _, _ -> loraReply.await() }
        adminController.onGetModuleConfig = { _, _ -> beaconReply.await() }
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.setResponseStateLoading(ModuleRoute.MESH_BEACON)
        runCurrent()
        assertEquals(3, (viewModel.radioConfigState.value.responseState as ResponseState.Loading).total)

        channelReply.complete(
            AdminResult.Success(
                Channel.Builder()
                    .also { wb ->
                        wb.index = 0
                        wb.role = Channel.Role.PRIMARY
                        wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "LongFast" }.build()
                    }
                    .build(),
            ),
        )
        loraReply.complete(
            AdminResult.Success(
                Config.Builder()
                    .also { wb ->
                        wb.lora =
                            Config.LoRaConfig.Builder()
                                .also { wb -> wb.region = Config.LoRaConfig.RegionCode.US }
                                .build()
                    }
                    .build(),
            ),
        )
        runCurrent()
        assertTrue(
            viewModel.radioConfigState.value.responseState is ResponseState.Loading,
            "two of three responses must not complete the read",
        )
        assertEquals(3, (viewModel.radioConfigState.value.responseState as ResponseState.Loading).total)

        beaconReply.complete(AdminResult.Success(ModuleConfig.Builder().also { wb -> wb.mesh_beacon = beacon }.build()))
        runCurrent()

        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
        assertEquals(beacon, viewModel.radioConfigState.value.moduleConfig.mesh_beacon)
        assertEquals(Config.LoRaConfig.RegionCode.US, viewModel.radioConfigState.value.radioConfig.lora?.region)
        // Pins the getChannel(0) half of the fan-out: the primary channel is what the offer picker renders.
        assertEquals(listOf("LongFast"), viewModel.radioConfigState.value.channelList.map { it.name })
    }

    @Test
    fun `module config read carrying mesh_beacon is merged and survives a later read without it`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val beacon =
            MeshBeaconConfig.Builder()
                .also { wb ->
                    wb.broadcast_offer_region = Config.LoRaConfig.RegionCode.EU_868
                    wb.broadcast_message = "hi"
                }
                .build()
        adminController.onGetModuleConfig = { _, _ ->
            AdminResult.Success(ModuleConfig.Builder().also { wb -> wb.mesh_beacon = beacon }.build())
        }
        viewModel.setResponseStateLoading(ModuleRoute.TELEMETRY)
        runCurrent()
        // Pins the mesh_beacon merge line: without it the reply is dropped and the editor renders defaults.
        assertEquals(beacon, viewModel.radioConfigState.value.moduleConfig.mesh_beacon)

        adminController.onGetModuleConfig = { _, _ ->
            AdminResult.Success(
                ModuleConfig.Builder()
                    .also { wb ->
                        wb.telemetry =
                            ModuleConfig.TelemetryConfig.Builder()
                                .also { wb -> wb.device_update_interval = 300 }
                                .build()
                    }
                    .build(),
            )
        }
        viewModel.setResponseStateLoading(ModuleRoute.TELEMETRY)
        runCurrent()
        // Pins the `?: state.moduleConfig.mesh_beacon` fallback: a reply for another module keeps the beacon config.
        assertEquals(beacon, viewModel.radioConfigState.value.moduleConfig.mesh_beacon)
        assertEquals(300, viewModel.radioConfigState.value.moduleConfig.telemetry?.device_update_interval)
    }

    @Test
    fun adminPreflightStoresTheDeviceMetadata() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))

        val metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "3.0.0" }.build()
        adminController.onGetDeviceMetadata = { AdminResult.Success(metadata) }

        viewModel = createViewModel()

        viewModel.setResponseStateLoading(AdminRoute.SET_TIME)
        runCurrent()

        viewModel.radioConfigState.test {
            val state = awaitItem()
            assertEquals("3.0.0", state.metadata?.firmware_version)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun readResponsesUpdateStateForEachResultType() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        // ConfigResponse
        val configResponse =
            Config.Builder()
                .also { wb -> wb.lora = Config.LoRaConfig.Builder().also { wb -> wb.hop_limit = 5 }.build() }
                .build()
        adminController.onGetConfig = { _, _ -> AdminResult.Success(configResponse) }
        viewModel.setResponseStateLoading(ConfigRoute.DEVICE)
        runCurrent()
        assertEquals(5, viewModel.radioConfigState.value.radioConfig.lora?.hop_limit)

        // ModuleConfigResponse
        val moduleResponse =
            ModuleConfig.Builder()
                .also { wb ->
                    wb.telemetry =
                        ModuleConfig.TelemetryConfig.Builder().also { wb -> wb.device_update_interval = 300 }.build()
                }
                .build()
        adminController.onGetModuleConfig = { _, _ -> AdminResult.Success(moduleResponse) }
        viewModel.setResponseStateLoading(ModuleRoute.TELEMETRY)
        runCurrent()
        assertEquals(300, viewModel.radioConfigState.value.moduleConfig.telemetry?.device_update_interval)

        // Owner
        val user = User.Builder().also { wb -> wb.long_name = "New Name" }.build()
        adminController.onGetOwner = { AdminResult.Success(user) }
        viewModel.setResponseStateLoading(ConfigRoute.USER)
        runCurrent()
        assertEquals("New Name", viewModel.radioConfigState.value.userConfig.long_name)

        // Ringtone
        adminController.onGetRingtone = { AdminResult.Success("bell.mp3") }
        viewModel.setResponseStateLoading(ModuleRoute.EXT_NOTIFICATION)
        runCurrent()
        assertEquals("bell.mp3", viewModel.radioConfigState.value.ringtone)

        // Error
        adminController.onGetConfig = { _, _ -> AdminResult.Failed(Routing.Error.NO_RESPONSE) }
        viewModel.setResponseStateLoading(ConfigRoute.DEVICE)
        runCurrent()
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Error)
    }

    // Catches: the next-channel chain in applyChannel dropped, wrong index, or stopping early.
    @Test
    fun `channels route reads channels in order until the first disabled one`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        adminController.onGetChannel = { _, index ->
            AdminResult.Success(
                Channel.Builder()
                    .also { wb ->
                        wb.index = index
                        wb.role =
                            when (index) {
                                0 -> Channel.Role.PRIMARY
                                1 -> Channel.Role.SECONDARY
                                else -> Channel.Role.DISABLED
                            }
                        wb.settings =
                            ChannelSettings.Builder()
                                .also { s -> s.name = listOf("Primary", "Second").getOrElse(index) { "" } }
                                .build()
                    }
                    .build(),
            )
        }
        adminController.onGetConfig = { _, _ -> AdminResult.Success(Config.Builder().build()) }
        viewModel = createViewModel()

        viewModel.setResponseStateLoading(ConfigRoute.CHANNELS)
        runCurrent()

        assertEquals(listOf("Primary", "Second"), viewModel.radioConfigState.value.channelList.map { it.name })
        assertContains(adminController.callsTo(AdminController::getChannel), listOf(123, 2))
        assertEquals(0, adminController.callsTo(AdminController::getChannel).count { it[0] == 123 && it[1] == 3 })
    }

    // Catches: applyConnectionStatus writing the wrong field or being unwired.
    @Test
    fun `network route stores the connection status`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        val status = DeviceConnectionStatus.Builder().build()
        adminController.onGetDeviceConnectionStatus = { AdminResult.Success(status) }
        adminController.onGetConfig = { _, _ -> AdminResult.Success(Config.Builder().build()) }
        viewModel = createViewModel()

        viewModel.setResponseStateLoading(ConfigRoute.NETWORK)
        runCurrent()

        assertEquals(status, viewModel.radioConfigState.value.deviceConnectionStatus)
    }

    // Catches: applyCannedMessages unwired.
    @Test
    fun `canned message route stores the canned messages`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        adminController.onGetCannedMessages = { AdminResult.Success("Hello|World") }
        adminController.onGetModuleConfig = { _, _ -> AdminResult.Success(ModuleConfig.Builder().build()) }
        viewModel = createViewModel()

        viewModel.setResponseStateLoading(ModuleRoute.CANNED_MESSAGE)
        runCurrent()

        assertEquals("Hello|World", viewModel.radioConfigState.value.cannedMessageMessages)
    }

    @Test
    fun `setResponseStateLoading reads each route from the controller`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        // USER
        viewModel.setResponseStateLoading(ConfigRoute.USER)
        assertContains(adminController.callsTo(AdminController::getOwner), listOf(123))
        assertTrue((viewModel.radioConfigState.value.responseState as ResponseState.Loading).showOverlay)

        // CHANNELS
        viewModel.setResponseStateLoading(ConfigRoute.CHANNELS)
        assertContains(adminController.callsTo(AdminController::getChannel), listOf(123, 0))
        assertContains(
            adminController.callsTo(AdminController::getConfig),
            listOf(123, org.meshtastic.proto.AdminMessage.ConfigType.LORA_CONFIG.value),
        )

        // LORA
        viewModel.setResponseStateLoading(ConfigRoute.LORA)
        assertContains(adminController.callsTo(AdminController::getConfig), listOf(123, ConfigRoute.LORA.type))
    }

    @Test
    fun `loadConfigRoute hides progress overlay for local settings refresh`() = runTest {
        val localNode = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(localNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel(destNum = null)

        viewModel.loadConfigRoute(ConfigRoute.USER)
        runCurrent()

        val loading = viewModel.radioConfigState.value.responseState as ResponseState.Loading
        assertFalse(loading.showOverlay)
        assertContains(adminController.callsTo(AdminController::getOwner), listOf(123))
    }

    @Test
    fun `loadConfigRoute skips the fetch for local settings while disconnected`() = runTest {
        val localNode = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(localNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        viewModel = createViewModel(destNum = null)

        viewModel.loadConfigRoute(ConfigRoute.USER)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Empty)
        assertEquals(0, adminController.callsTo(AdminController::getOwner).size)
    }

    @Test
    fun `loadConfigRoute shows progress overlay for remote settings refresh`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.loadConfigRoute(ConfigRoute.USER)
        runCurrent()

        val loading = viewModel.radioConfigState.value.responseState as ResponseState.Loading
        assertTrue(loading.showOverlay)
        assertContains(adminController.callsTo(AdminController::getOwner), listOf(456))
    }

    @Test
    fun `ensureLoadingForRemote sets loading state for remote nodes`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))

        val remoteVm = createViewModel(destNum = 456)

        // Remote VM starts with Empty responseState
        assertEquals(ResponseState.Empty, remoteVm.radioConfigState.value.responseState)
        assertFalse(remoteVm.radioConfigState.value.isLocal)

        // ensureLoadingForRemote should transition to Loading
        remoteVm.ensureLoadingForRemote()
        assertTrue(remoteVm.radioConfigState.value.responseState is ResponseState.Loading)
    }

    @Test
    fun `ensureLoadingForRemote is no-op for local session before node identity resolves`() = runTest {
        val localVm = createViewModel(destNum = null)

        localVm.ensureLoadingForRemote()
        assertEquals(ResponseState.Empty, localVm.radioConfigState.value.responseState)
    }

    @Test
    fun `ensureLoadingForRemote is no-op when already loading`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))

        val remoteVm = createViewModel(destNum = 456)

        // Set loading first
        remoteVm.ensureLoadingForRemote()
        assertTrue(remoteVm.radioConfigState.value.responseState is ResponseState.Loading)

        // Calling again should still be Loading (no-op, not a new instance)
        remoteVm.ensureLoadingForRemote()
        assertTrue(remoteVm.radioConfigState.value.responseState is ResponseState.Loading)
    }

    @Test
    fun `loraRegionPresetMapFlow populates state`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        val mapFlow = MutableStateFlow<LoRaRegionPresetMap?>(null)
        // Kept off the fake: FakeRadioConfigRepository has no setter for the region preset map.
        val repository = FakeStaticRadioConfigRepository(loraRegionPresetMapFlow = mapFlow)
        viewModel = createViewModel(radioConfigRepository = repository)
        runCurrent()

        assertEquals(null, viewModel.radioConfigState.value.loraRegionPresetMap)

        val map =
            LoRaRegionPresetMap.Builder()
                .also { wb ->
                    wb.groups = listOf(LoRaPresetGroup.Builder().also { wb -> wb.licensed_only = true }.build())
                }
                .build()
        mapFlow.value = map
        runCurrent()

        assertEquals(map, viewModel.radioConfigState.value.loraRegionPresetMap)
    }
}
