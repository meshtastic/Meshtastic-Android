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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.common.state.HiddenFeaturesUnlock
import org.meshtastic.core.domain.usecase.settings.ExportProfileUseCase
import org.meshtastic.core.domain.usecase.settings.ImportProfileUseCase
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.MeshBeaconRepository
import org.meshtastic.core.repository.NodeRestartTracker
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.timeout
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
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.DeviceMetadata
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
    private val locationRepository = FakeLocationRepository()
    private val mapConsentPrefs = FakeMapConsentPrefs()
    protected val analyticsPrefs = FakeAnalyticsPrefs()
    protected val homoglyphEncodingPrefs = FakeHomoglyphPrefs()

    private val importProfileUseCase = ImportProfileUseCase()
    private val exportProfileUseCase = ExportProfileUseCase()
    protected val importSecurityConfigUseCase = FakeImportSecurityConfigUseCase()
    protected val installProfileUseCase = FakeInstallProfileUseCase()
    protected val adminController = FakeAdminController()
    protected val adminActionsUseCase = FakeAdminActionsUseCase()
    protected val deviceHardwareRepository = FakeDeviceHardwareRepository()
    private val locationService = FakeLocationService()
    private val fileService = FakeFileService()
    protected val mqttManager = FakeMqttManager()
    protected val securityKeyBackupStore = FakeSecurityKeyBackupStore()
    protected val snackbarManager = RecordingSnackbarManager()
    private val nodeManager = FakeNodeManager()
    private val meshBeaconRepository = MeshBeaconRepository(FakeMeshBeaconPrefs(), CoroutineScope(SupervisorJob()))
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

        analyticsPrefs.analyticsAllowed.value = false

        serviceRepository.setConnectionState(ConnectionState.Connected)

        viewModel = createViewModel()
    }

    @AfterTest
    fun tearDown() {
        createdViewModels.forEach { it.viewModelScope.cancel() }
        createdViewModels.clear()
        trackerScope.cancel()
        Dispatchers.resetMain()
    }

    protected val timeoutError = ResponseState.Error(UiText.Resource(Res.string.timeout))

    /** Holds the admin-route metadata preflight until the test completes the returned reply. */
    protected fun stubAdminPreflight(): CompletableDeferred<AdminResult<DeviceMetadata>> =
        CompletableDeferred<AdminResult<DeviceMetadata>>().also { reply ->
            adminController.onGetDeviceMetadata = { reply.await() }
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
        snackbarManager.onShown = { shown.complete(Unit) }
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
        analytics = FakePlatformAnalytics(),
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
