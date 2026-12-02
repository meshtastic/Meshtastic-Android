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

import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.common.state.HiddenFeaturesUnlock
import org.meshtastic.core.domain.usecase.settings.AdminActionsUseCase
import org.meshtastic.core.domain.usecase.settings.ExportProfileUseCase
import org.meshtastic.core.domain.usecase.settings.ImportProfileUseCase
import org.meshtastic.core.domain.usecase.settings.ImportSecurityConfigUseCase
import org.meshtastic.core.domain.usecase.settings.InstallProfileUseCase
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.AdminController
import org.meshtastic.core.repository.AnalyticsPrefs
import org.meshtastic.core.repository.DeviceHardwareRepository
import org.meshtastic.core.repository.FileService
import org.meshtastic.core.repository.HomoglyphPrefs
import org.meshtastic.core.repository.LocationRepository
import org.meshtastic.core.repository.LocationService
import org.meshtastic.core.repository.MapConsentPrefs
import org.meshtastic.core.repository.MeshBeaconRepository
import org.meshtastic.core.repository.MqttManager
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.NodeRestartTracker
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.SecurityKeyBackupStore
import org.meshtastic.core.repository.UiPrefs
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.timeout
import org.meshtastic.core.testing.FakeLockdownCoordinator
import org.meshtastic.core.testing.FakeNodeRepository
import org.meshtastic.core.testing.FakeRadioConfigRepository
import org.meshtastic.core.testing.FakeServiceRepository
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.DeviceProfile
import org.meshtastic.proto.LoRaRegionPresetMap
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ConnectionState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest

@OptIn(ExperimentalCoroutinesApi::class)
abstract class RadioConfigViewModelTestBase {
    private val testDispatcher = UnconfinedTestDispatcher()

    protected val radioConfigRepository = FakeRadioConfigRepository()
    protected val serviceRepository = FakeServiceRepository()
    protected val nodeRepository = FakeNodeRepository()
    private val locationRepository: LocationRepository = mock(MockMode.autofill)
    private val mapConsentPrefs: MapConsentPrefs = mock(MockMode.autofill)
    protected val analyticsPrefs: AnalyticsPrefs = mock(MockMode.autofill)
    protected val homoglyphEncodingPrefs: HomoglyphPrefs = mock(MockMode.autofill)

    private val importProfileUseCase: ImportProfileUseCase = mock(MockMode.autofill)
    private val exportProfileUseCase: ExportProfileUseCase = mock(MockMode.autofill)
    protected val importSecurityConfigUseCase: ImportSecurityConfigUseCase = mock(MockMode.autofill)
    protected val installProfileUseCase: InstallProfileUseCase = mock(MockMode.autofill)
    protected val adminController: AdminController = mock(MockMode.autofill)
    protected val adminActionsUseCase: AdminActionsUseCase = mock(MockMode.autofill)
    protected val deviceHardwareRepository: DeviceHardwareRepository = mock(MockMode.autofill)
    private val locationService: LocationService = mock(MockMode.autofill)
    private val fileService: FileService = mock(MockMode.autofill)
    protected val mqttManager: MqttManager = mock(MockMode.autofill)
    private val uiPrefs: UiPrefs = mock(MockMode.autofill)
    protected val securityKeyBackupStore: SecurityKeyBackupStore = mock(MockMode.autofill)
    protected val snackbarManager: SnackbarManager = mock(MockMode.autofill)
    private val nodeManager: NodeManager =
        mock<NodeManager>(MockMode.autofill).also { every { it.connectionIdentity } returns MutableStateFlow(null) }
    private val meshBeaconRepository: MeshBeaconRepository =
        mock<MeshBeaconRepository>(MockMode.autofill).also { every { it.offers } returns MutableStateFlow(emptyList()) }
    private val trackerScope = CoroutineScope(SupervisorJob())
    protected val nodeRestartTracker = NodeRestartTracker(trackerScope)

    /**
     * A `viewModelScope` is not a child of `runTest`, so work still in flight when a test ends would resume on
     * `Dispatchers.Main` after [Dispatchers.resetMain] and fail an unrelated later test. Every ViewModel is tracked
     * here so [tearDown] can cancel it.
     */
    private val createdViewModels = mutableListOf<RadioConfigViewModel>()

    protected lateinit var viewModel: RadioConfigViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        every { analyticsPrefs.analyticsAllowed } returns MutableStateFlow(false)
        every { homoglyphEncodingPrefs.homoglyphEncodingEnabled } returns MutableStateFlow(false)

        stubRequestsUnanswered()
        serviceRepository.setConnectionState(ConnectionState.Connected)

        every { mqttManager.mqttConnectionState } returns
            MutableStateFlow(org.meshtastic.core.model.MqttConnectionState.Inactive)
        every { mqttManager.proxyActive } returns MutableStateFlow(false)

        every { uiPrefs.showQuickChat } returns MutableStateFlow(false)
        every { deviceHardwareRepository.observeDeviceHardware(any(), any()) } returns flowOf(null)

        viewModel = createViewModel()
    }

    @AfterTest
    fun tearDown() {
        createdViewModels.forEach { it.viewModelScope.cancel() }
        createdViewModels.clear()
        trackerScope.cancel()
        Dispatchers.resetMain()
    }

    /** Every admin request times out unless a test answers it, so only the view model's own deadline ends it. */
    private fun stubRequestsUnanswered() {
        everySuspend { adminController.setOwner(any(), any()) } returns AdminResult.Timeout
        everySuspend { adminController.setHamMode(any(), any()) } returns AdminResult.Timeout
        everySuspend { adminController.getOwner(any()) } returns AdminResult.Timeout
        everySuspend { adminController.getDeviceMetadata(any()) } returns AdminResult.Timeout
        everySuspend { adminController.setConfig(any(), any()) } returns AdminResult.Timeout
        everySuspend { adminController.getConfig(any(), any()) } returns AdminResult.Timeout
        everySuspend { adminController.setModuleConfig(any(), any()) } returns AdminResult.Timeout
        everySuspend { adminController.getModuleConfig(any(), any()) } returns AdminResult.Timeout
        everySuspend { adminController.getChannel(any(), any()) } returns AdminResult.Timeout
        everySuspend { adminController.setRemoteChannel(any(), any()) } returns AdminResult.Timeout
        everySuspend { adminController.getRingtone(any()) } returns AdminResult.Timeout
        everySuspend { adminController.getCannedMessages(any()) } returns AdminResult.Timeout
        everySuspend { adminController.getDeviceConnectionStatus(any()) } returns AdminResult.Timeout
        everySuspend { adminActionsUseCase.reboot(any()) } returns AdminResult.Timeout
        everySuspend { adminActionsUseCase.rebootToDfu(any()) } returns AdminResult.Timeout
        everySuspend { adminActionsUseCase.shutdown(any()) } returns AdminResult.Timeout
        everySuspend { adminActionsUseCase.factoryReset(any(), any()) } returns AdminResult.Timeout
        everySuspend { adminActionsUseCase.setTime(any()) } returns AdminResult.Timeout
        everySuspend { adminActionsUseCase.nodedbReset(any(), any(), any()) } returns AdminResult.Timeout
    }

    protected val timeoutError = ResponseState.Error(UiText.Resource(Res.string.timeout))

    /** Holds the admin-route metadata preflight until the test completes the returned reply. */
    protected fun stubAdminPreflight(): CompletableDeferred<AdminResult<DeviceMetadata>> =
        CompletableDeferred<AdminResult<DeviceMetadata>>().also { reply ->
            everySuspend { adminController.getDeviceMetadata(any()) } calls { reply.await() }
        }

    /** Keeps assertions and ViewModel Main work on the same virtual-time scheduler. */
    protected fun runTest(block: suspend TestScope.() -> Unit) =
        kotlinx.coroutines.test.runTest(testDispatcher, testBody = block)

    /**
     * `UiText.resolve()` loads its string on a real thread, outside the test scheduler and past [tearDown]'s cancel; a
     * test whose action ends in a snackbar awaits it, or the load resumes on Main after `resetMain` and fails a later
     * test.
     */
    protected fun snackbarShown(): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { shown ->
        every { snackbarManager.showSnackbar(any(), any(), any(), any(), any()) } calls { shown.complete(Unit) }
    }

    /**
     * An autofill-mock [RadioConfigRepository] whose flows hold what an untouched [FakeRadioConfigRepository] holds,
     * for the few tests that need an answer or call count the fake cannot give. Unlike the fake it ignores writes.
     */
    protected fun autofillRadioConfigRepository(
        channelSet: ChannelSet = ChannelSet.Builder().build(),
        loraRegionPresetMapFlow: Flow<LoRaRegionPresetMap?> = MutableStateFlow(null),
    ): RadioConfigRepository = mock<RadioConfigRepository>(MockMode.autofill).also { repository ->
        every { repository.deviceProfileFlow } returns MutableStateFlow(DeviceProfile.Builder().build())
        every { repository.localConfigFlow } returns MutableStateFlow(LocalConfig.Builder().build())
        every { repository.channelSetFlow } returns MutableStateFlow(channelSet)
        every { repository.moduleConfigFlow } returns MutableStateFlow(LocalModuleConfig.Builder().build())
        every { repository.deviceUIConfigFlow } returns MutableStateFlow(null)
        every { repository.fileManifestFlow } returns MutableStateFlow(emptyList())
        every { repository.loraRegionPresetMapFlow } returns loraRegionPresetMapFlow
    }

    protected fun createViewModel(
        destNum: Int? = null,
        snackbarManager: SnackbarManager = this.snackbarManager,
        radioConfigRepository: RadioConfigRepository = this.radioConfigRepository,
    ) = RadioConfigViewModel(
        initialDestNum = destNum,
        radioConfigRepository = radioConfigRepository,
        serviceRepository = serviceRepository,
        nodeRepository = nodeRepository,
        deviceHardwareRepository = deviceHardwareRepository,
        locationRepository = locationRepository,
        mapConsentPrefs = mapConsentPrefs,
        analyticsPrefs = analyticsPrefs,
        homoglyphEncodingPrefs = homoglyphEncodingPrefs,
        importProfileUseCase = importProfileUseCase,
        exportProfileUseCase = exportProfileUseCase,
        importSecurityConfigUseCase = importSecurityConfigUseCase,
        securityKeyBackupStore = securityKeyBackupStore,
        snackbarManager = snackbarManager,
        nodeRestartTracker = nodeRestartTracker,
        installProfileUseCase = installProfileUseCase,
        adminController = adminController,
        adminActionsUseCase = adminActionsUseCase,
        locationService = locationService,
        fileService = fileService,
        mqttManager = mqttManager,
        lockdownCoordinator = FakeLockdownCoordinator(),
        analytics = mock(MockMode.autofill),
        nodeManager = nodeManager,
        meshBeaconRepository = meshBeaconRepository,
        hiddenFeaturesUnlock = HiddenFeaturesUnlock(),
    )
        .also { createdViewModels += it }

    protected fun fourChannelFixture() = listOf(
        ChannelSettings.Builder().also { wb -> wb.name = "A" }.build(),
        ChannelSettings.Builder().also { wb -> wb.name = "B" }.build(),
        ChannelSettings.Builder().also { wb -> wb.name = "C" }.build(),
        ChannelSettings.Builder().also { wb -> wb.name = "D" }.build(),
    )

    protected fun myNodeInfo(
        myNodeNum: Int,
        pioEnv: String? = null,
        firmwareVersion: String? = null,
        deviceId: String? = null,
    ) = MyNodeInfo(
        myNodeNum = myNodeNum,
        hasGPS = false,
        model = null,
        firmwareVersion = firmwareVersion,
        minAppVersion = 0,
        hasWifi = false,
        deviceId = deviceId,
        pioEnv = pioEnv,
    )

    protected fun nodeNumbered(num: Int) = Node(num = num, user = User.Builder().also { wb -> wb.id = "!$num" }.build())
}
