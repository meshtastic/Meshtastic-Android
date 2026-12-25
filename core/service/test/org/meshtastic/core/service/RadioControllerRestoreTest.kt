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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.model.Position
import org.meshtastic.core.repository.AdminEditScope
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.testing.database.FakeDatabaseManager
import org.meshtastic.core.testing.location.FakeMeshLocationManager
import org.meshtastic.core.testing.node.FakeNeighborInfoHandler
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.node.FakeTracerouteHandler
import org.meshtastic.core.testing.packet.FakeMeshDataHandler
import org.meshtastic.core.testing.packet.FakePacketHandler
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeMeshPrefs
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RadioControllerRestoreTest {
    private class Fixture {
        val packetHandler = FakePacketHandler()
        val nodeManager = FakeNodeManager()
        val radioInterfaceService = FakeRadioInterfaceService()
        val meshPrefs = FakeMeshPrefs()
        val databaseManager = FakeDatabaseManager()

        private val serviceRepository: ServiceRepository = ServiceRepositoryImpl()
        private val nodeRepository = FakeNodeRepository()
        private val locationManager = FakeMeshLocationManager()
        private val packetRepository = FakePacketRepository()
        private val dataHandler = FakeMeshDataHandler()
        private val analytics = FakePlatformAnalytics()
        private val uiPrefs = FakeUiPrefs()
        private val serviceNotifications = FakeMeshNotificationManager()
        private val radioConfigRepository = FakeRadioConfigRepository()

        fun create(scope: CoroutineScope, deviceAddress: String? = null): RadioControllerImpl {
            nodeManager.myNodeNum.value = 1234
            meshPrefs.deviceAddress.value = deviceAddress
            selectTransportAddress(deviceAddress)
            return RadioControllerImpl(
                serviceRepository = serviceRepository,
                nodeRepository = nodeRepository,
                tracerouteHandler = FakeTracerouteHandler(),
                neighborInfoHandler = FakeNeighborInfoHandler(),
                packetHandler = packetHandler,
                nodeManager = nodeManager,
                radioInterfaceService = radioInterfaceService,
                sessionAdmin = SessionAdmin(radioInterfaceService, scope.asServiceScope()),
                locationManager = locationManager,
                packetRepository = lazy { packetRepository },
                dataHandler = lazy { dataHandler },
                analytics = analytics,
                meshPrefs = meshPrefs,
                uiPrefs = uiPrefs,
                databaseManager = databaseManager,
                serviceNotifications = serviceNotifications,
                radioOperationLock = RadioOperationLock(),
                radioConfigRepository = radioConfigRepository,
                scope = scope.asServiceScope(),
                deviceAddressChangeHook = {},
                deviceSwitchLock = DeviceSwitchMutex(),
            )
        }

        fun selectTransportAddress(address: String?) {
            val accept = radioInterfaceService.setDeviceAddressResult
            radioInterfaceService.setDeviceAddressResult = { true }
            radioInterfaceService.setDeviceAddress(address)
            radioInterfaceService.deviceAddressRequests.clear()
            radioInterfaceService.setDeviceAddressResult = accept
        }
    }

    private class RecordingEditScope : AdminEditScope {
        val operations = mutableListOf<String>()
        val channels = mutableListOf<Channel>()
        val configs = mutableListOf<Config>()

        override suspend fun setChannel(channel: Channel) {
            operations += "channel"
            channels += channel
        }

        override suspend fun setConfig(config: Config) {
            operations += "config"
            configs += config
        }

        override suspend fun setOwner(user: User) = error("restore never writes the owner")

        override suspend fun setModuleConfig(config: ModuleConfig) = error("restore never writes module config")

        override suspend fun setFixedPosition(position: Position) = error("restore never writes a fixed position")
    }

    @Test
    fun restoreLocalConfigurationRejectsStaleDeviceOwnershipBeforeWriting() = runTest {
        val fixture = Fixture()
        val controller = fixture.create(backgroundScope)
        fixture.selectTransportAddress("x:CURRENT")

        val restored =
            controller.restoreLocalConfiguration(
                expectedDeviceAddress = "x:STALE",
                config =
                Config.Builder()
                    .also { wb ->
                        wb.lora = Config.LoRaConfig.Builder().also { wb -> wb.use_preset = true }.build()
                    }
                    .build(),
            )

        assertFalse(restored)
        assertTrue(fixture.radioInterfaceService.adminRequestedSessions.isEmpty())
    }

    @Test
    fun restoreLocalConfigurationRejectsMissingDeviceOwnershipBeforeWriting() = runTest {
        val fixture = Fixture()
        val controller = fixture.create(backgroundScope)

        val restored =
            controller.restoreLocalConfiguration(
                expectedDeviceAddress = null,
                config =
                Config.Builder()
                    .also { wb ->
                        wb.lora = Config.LoRaConfig.Builder().also { wb -> wb.use_preset = true }.build()
                    }
                    .build(),
            )

        assertFalse(restored)
        assertTrue(fixture.radioInterfaceService.adminRequestedSessions.isEmpty())
    }

    @Test
    fun restoreLocalConfigurationUsesOneEditTransactionInChannelThenConfigOrder() = runTest {
        val primaryChannel =
            Channel.Builder()
                .also { wb ->
                    wb.index = 0
                    wb.role = Channel.Role.PRIMARY
                    wb.settings = ChannelSettings.Builder().build()
                }
                .build()
        val config =
            Config.Builder()
                .also { wb -> wb.lora = Config.LoRaConfig.Builder().also { wb -> wb.use_preset = true }.build() }
                .build()
        val editScope = RecordingEditScope()
        var transactions = 0

        val restored =
            restoreLocalConfigurationIfOwned(
                expectedDeviceAddress = "x:CURRENT",
                currentDeviceAddress = "x:CURRENT",
                config = config,
                primaryChannel = primaryChannel,
                editLocalSettings = { block ->
                    transactions++
                    editScope.block()
                },
            )

        assertTrue(restored)
        assertEquals(1, transactions)
        assertEquals(listOf("channel", "config"), editScope.operations)
        assertEquals(listOf(primaryChannel), editScope.channels)
        assertEquals(listOf(config), editScope.configs)
    }

    @Test
    fun restoreLocalConfigurationWaitsForDeviceSelectionAndRejectsThePreviousDevice() = runTest {
        val fixture = Fixture()
        val controller = fixture.create(backgroundScope, "x:OLD")
        val switchStarted = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        fixture.databaseManager.onSwitchActiveDatabase = { address ->
            if (address == "x:NEW") {
                switchStarted.complete(Unit)
                releaseSwitch.await()
            }
        }
        fixture.radioInterfaceService.setDeviceAddressResult = { it == "x:NEW" }

        val selection = launch { controller.setDeviceAddress("x:NEW") }
        switchStarted.await()
        val restore = async {
            controller.restoreLocalConfiguration(
                expectedDeviceAddress = "x:OLD",
                config =
                Config.Builder()
                    .also { wb ->
                        wb.lora = Config.LoRaConfig.Builder().also { wb -> wb.use_preset = true }.build()
                    }
                    .build(),
            )
        }
        runCurrent()

        assertFalse(restore.isCompleted, "restore must wait behind the in-flight device selection")
        assertTrue(fixture.radioInterfaceService.adminRequestedSessions.isEmpty())

        releaseSwitch.complete(Unit)
        selection.join()

        assertFalse(restore.await())
        assertTrue(fixture.radioInterfaceService.adminRequestedSessions.isEmpty())
    }
}
