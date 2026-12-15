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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.common.state.HiddenFeaturesUnlock
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.domain.usecase.settings.ExportProfileUseCase
import org.meshtastic.core.domain.usecase.settings.ImportProfileUseCase
import org.meshtastic.core.repository.MeshBeaconRepository
import org.meshtastic.core.repository.NodeRestartTracker
import org.meshtastic.core.testing.admin.FakeAdminController
import org.meshtastic.core.testing.device.FakeDeviceHardwareRepository
import org.meshtastic.core.testing.location.FakeLocationRepository
import org.meshtastic.core.testing.location.FakeLocationService
import org.meshtastic.core.testing.mqtt.FakeMqttManager
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakeFileService
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeAnalyticsPrefs
import org.meshtastic.core.testing.prefs.FakeHomoglyphPrefs
import org.meshtastic.core.testing.prefs.FakeMapConsentPrefs
import org.meshtastic.core.testing.prefs.FakeMeshBeaconPrefs
import org.meshtastic.core.testing.prefs.FakeSecurityKeyBackupStore
import org.meshtastic.core.testing.radio.FakeLockdownCoordinator
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceProfile
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.Position
import org.meshtastic.sdk.ConnectionState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileRoundTripTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val serviceRepository = FakeServiceRepository().apply { setConnectionState(ConnectionState.Connected) }
    private val nodeRepository = FakeNodeRepository()
    private val locationRepository = FakeLocationRepository()
    private val mapConsentPrefs = FakeMapConsentPrefs()
    private val analyticsPrefs = FakeAnalyticsPrefs()
    private val homoglyphEncodingPrefs = FakeHomoglyphPrefs()
    private val importSecurityConfigUseCase = FakeImportSecurityConfigUseCase()
    private val securityKeyBackupStore = FakeSecurityKeyBackupStore()
    private val snackbarManager = RecordingSnackbarManager()
    private val deviceHardwareRepository = FakeDeviceHardwareRepository()
    private val nodeRestartTracker = NodeRestartTracker(CoroutineScope(SupervisorJob()))
    private val installProfileUseCase = FakeInstallProfileUseCase()
    private val adminController = FakeAdminController()
    private val adminActionsUseCase = FakeAdminActionsUseCase()
    private val locationService = FakeLocationService()
    private val mqttManager = FakeMqttManager()
    private val nodeManager = FakeNodeManager()
    private val meshBeaconRepository = MeshBeaconRepository(FakeMeshBeaconPrefs(), CoroutineScope(SupervisorJob()))
    private lateinit var fileService: FakeFileService
    private lateinit var viewModel: RadioConfigViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fileService = FakeFileService()

        analyticsPrefs.analyticsAllowed.value = false

        viewModel =
            RadioConfigViewModel(
                initialDestNum = null,
                radioConfigRepository = radioConfigRepository,
                serviceRepository = serviceRepository,
                nodeRepository = nodeRepository,
                deviceHardwareRepository = deviceHardwareRepository,
                locationRepository = locationRepository,
                mapConsentPrefs = mapConsentPrefs,
                analyticsPrefs = analyticsPrefs,
                homoglyphEncodingPrefs = homoglyphEncodingPrefs,
                importProfileUseCase = ImportProfileUseCase(),
                exportProfileUseCase = ExportProfileUseCase(),
                importSecurityConfigUseCase = importSecurityConfigUseCase,
                installProfileUseCase = installProfileUseCase,
                adminController = adminController,
                adminActionsUseCase = adminActionsUseCase,
                locationService = locationService,
                fileService = fileService,
                mqttManager = mqttManager,
                lockdownCoordinator = FakeLockdownCoordinator(),
                analytics = FakePlatformAnalytics(),
                securityKeyBackupStore = securityKeyBackupStore,
                snackbarManager = snackbarManager,
                nodeRestartTracker = nodeRestartTracker,
                nodeManager = nodeManager,
                meshBeaconRepository = meshBeaconRepository,
                hiddenFeaturesUnlock = HiddenFeaturesUnlock(),
            )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `profile export then import round trips representative DeviceProfile`() = runTest {
        assertRoundTrip(
            DeviceProfile.Builder()
                .also { wb ->
                    wb.long_name = "Round Trip Node"
                    wb.short_name = "RTN"
                    wb.channel_url = "https://meshtastic.org/e/#CgMSAQESBggBQANIAQ"
                    wb.config =
                        LocalConfig.Builder()
                            .also { wb ->
                                wb.device =
                                    Config.DeviceConfig.Builder()
                                        .also { wb ->
                                            wb.role = Config.DeviceConfig.Role.ROUTER
                                            wb.button_gpio = 7
                                        }
                                        .build()
                                wb.lora =
                                    Config.LoRaConfig.Builder()
                                        .also { wb ->
                                            wb.hop_limit = 5
                                            wb.use_preset = true
                                        }
                                        .build()
                                wb.power =
                                    Config.PowerConfig.Builder()
                                        .also { wb ->
                                            wb.is_power_saving = true
                                            wb.ls_secs = 300
                                        }
                                        .build()
                                wb.network =
                                    Config.NetworkConfig.Builder()
                                        .also { wb ->
                                            wb.wifi_enabled = true
                                            wb.wifi_ssid = "mesh-ssid"
                                            wb.wifi_psk = "mesh-pass"
                                            wb.ntp_server = "meshtastic.pool.ntp.org"
                                        }
                                        .build()
                            }
                            .build()
                    wb.module_config =
                        LocalModuleConfig.Builder()
                            .also { wb ->
                                wb.mqtt =
                                    ModuleConfig.MQTTConfig.Builder()
                                        .also { wb ->
                                            wb.enabled = true
                                            wb.proxy_to_client_enabled = true
                                            wb.root = "msh/US/test"
                                            wb.json_enabled = true
                                        }
                                        .build()
                                wb.telemetry =
                                    ModuleConfig.TelemetryConfig.Builder()
                                        .also { wb ->
                                            wb.device_update_interval = 300
                                            wb.environment_measurement_enabled = true
                                            wb.power_measurement_enabled = true
                                        }
                                        .build()
                                wb.canned_message =
                                    ModuleConfig.CannedMessageConfig.Builder()
                                        .also { wb ->
                                            wb.rotary1_enabled = true
                                            wb.inputbroker_pin_a = 12
                                            wb.inputbroker_pin_b = 13
                                            wb.send_bell = true
                                        }
                                        .build()
                                wb.statusmessage =
                                    ModuleConfig.StatusMessageConfig.Builder()
                                        .also { wb -> wb.node_status = "Ready to mesh" }
                                        .build()
                            }
                            .build()
                    wb.fixed_position =
                        Position.Builder()
                            .also { wb ->
                                wb.latitude_i = 327766650
                                wb.longitude_i = -967969890
                                wb.altitude = 138
                            }
                            .build()
                    wb.ringtone = "tones/notify.mp3"
                    wb.canned_messages = "Alpha|Bravo|Charlie"
                }
                .build(),
        )
    }

    @Test
    fun `profile export then import round trips empty DeviceProfile`() = runTest {
        assertRoundTrip(DeviceProfile.Builder().build())
    }

    @Test
    fun `profile export then import round trips partially populated DeviceProfile`() = runTest {
        assertRoundTrip(
            DeviceProfile.Builder()
                .also { wb ->
                    wb.long_name = "Partial Node"
                    wb.module_config =
                        LocalModuleConfig.Builder()
                            .also { wb ->
                                wb.statusmessage =
                                    ModuleConfig.StatusMessageConfig.Builder()
                                        .also { wb -> wb.node_status = "Standing by" }
                                        .build()
                            }
                            .build()
                }
                .build(),
        )
    }

    private suspend fun TestScope.assertRoundTrip(profile: DeviceProfile) {
        val exportUri = CommonUri.parse("content://test/profile.bin")
        val reExportUri = CommonUri.parse("content://test/profile-reexport.bin")
        var importedProfile: DeviceProfile? = null

        viewModel.exportProfile(exportUri, profile)
        runCurrent()

        viewModel.importProfile(exportUri) { importedProfile = it }
        runCurrent()

        val actualImportedProfile = assertNotNull(importedProfile)
        assertEquals(profile, actualImportedProfile)
        assertContentEquals(profile.encode(), fileService.readBytes(exportUri))
        assertContentEquals(profile.encode(), actualImportedProfile.encode())

        viewModel.exportProfile(reExportUri, actualImportedProfile)
        runCurrent()

        assertContentEquals(fileService.readBytes(exportUri), fileService.readBytes(reExportUri))
    }
}
