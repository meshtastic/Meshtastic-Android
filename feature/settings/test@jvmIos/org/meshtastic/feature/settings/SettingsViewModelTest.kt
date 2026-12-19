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
package org.meshtastic.feature.settings

import app.cash.turbine.test
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.core.common.BuildConfigProvider
import org.meshtastic.core.common.state.HiddenFeaturesUnlock
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.domain.usecase.settings.ExportDataUseCase
import org.meshtastic.core.domain.usecase.settings.ExportNodeDatabaseUseCase
import org.meshtastic.core.domain.usecase.settings.IsOtaCapableUseCase
import org.meshtastic.core.domain.usecase.settings.SetMeshLogSettingsUseCase
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.testing.database.FakeDatabaseManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakeMeshLogRepository
import org.meshtastic.core.testing.platform.FakeApplicationCoroutineScope
import org.meshtastic.core.testing.platform.FakeBuildConfigProvider
import org.meshtastic.core.testing.platform.FakeFileService
import org.meshtastic.core.testing.prefs.FakeAppPreferences
import org.meshtastic.core.testing.prefs.FakeNotificationPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.ConnectionState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var viewModel: SettingsViewModel
    private lateinit var nodeRepository: FakeNodeRepository
    private lateinit var radioController: FakeRadioController
    private lateinit var appPreferences: FakeAppPreferences
    private lateinit var meshLogRepository: FakeMeshLogRepository
    private lateinit var databaseManager: FakeDatabaseManager
    private lateinit var notificationPrefs: FakeNotificationPrefs
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val buildConfigProvider: BuildConfigProvider = FakeBuildConfigProvider(versionName = "3.0.0-test")
    private val fileService = FakeFileService()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        nodeRepository = FakeNodeRepository()
        radioController = FakeRadioController()
        appPreferences = FakeAppPreferences()
        meshLogRepository = FakeMeshLogRepository()
        databaseManager = FakeDatabaseManager()
        notificationPrefs = FakeNotificationPrefs()

        val isOtaCapableUseCase =
            object : IsOtaCapableUseCase {
                override fun invoke() = flowOf(true)
            }

        val uiPrefs = appPreferences.ui
        val setMeshLogSettingsUseCase =
            SetMeshLogSettingsUseCase(
                meshLogRepository,
                appPreferences.meshLog,
                FakeApplicationCoroutineScope(testDispatcher),
            )
        val exportDataUseCase = ExportDataUseCase(nodeRepository, meshLogRepository)
        val exportNodeDatabaseUseCase = ExportNodeDatabaseUseCase(nodeRepository)

        viewModel =
            SettingsViewModel(
                radioConfigRepository = radioConfigRepository,
                radioController = radioController,
                nodeRepository = nodeRepository,
                uiPrefs = uiPrefs,
                buildConfigProvider = buildConfigProvider,
                databaseManager = databaseManager,
                meshLogPrefs = appPreferences.meshLog,
                notificationPrefs = notificationPrefs,
                setMeshLogSettingsUseCase = setMeshLogSettingsUseCase,
                exportDataUseCase = exportDataUseCase,
                exportNodeDatabaseUseCase = exportNodeDatabaseUseCase,
                isOtaCapableUseCase = isOtaCapableUseCase,
                fileService = fileService,
                hiddenFeaturesUnlock = HiddenFeaturesUnlock(),
            )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testInitialization() {
        assertNotNull(viewModel)
        assertEquals("3.0.0-test", viewModel.appVersionName)
    }

    @Test
    fun `isConnected flow emits updates using Turbine`() = runTest {
        viewModel.isConnected.test {
            assertEquals(false, expectMostRecentItem()) // Default in FakeRadioController is Disconnected

            radioController.setConnectionState(ConnectionState.Connected)
            runCurrent()
            assertEquals(true, expectMostRecentItem())

            radioController.setConnectionState(ConnectionState.Disconnected)
            runCurrent()
            assertEquals(false, expectMostRecentItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `isOtaCapable flow works`() = runTest {
        viewModel.isOtaCapable.test {
            assertEquals(true, expectMostRecentItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `notification settings update prefs`() = runTest {
        viewModel.setMessagesEnabled(false)
        assertEquals(false, notificationPrefs.messagesEnabled.value)

        viewModel.setNodeEventsEnabled(false)
        assertEquals(false, notificationPrefs.nodeEventsEnabled.value)

        viewModel.setLowBatteryEnabled(false)
        assertEquals(false, notificationPrefs.lowBatteryEnabled.value)
    }

    @Test
    fun `mesh log logging setting updates prefs`() = runTest {
        viewModel.setMeshLogLoggingEnabled(false)
        assertEquals(false, appPreferences.meshLog.loggingEnabled.value)

        viewModel.setMeshLogLoggingEnabled(true)
        assertEquals(true, appPreferences.meshLog.loggingEnabled.value)
    }

    @Test
    fun `unlockHiddenFeatures updates state`() = runTest {
        assertEquals(false, viewModel.hiddenFeaturesUnlocked.value)
        viewModel.unlockHiddenFeatures()
        assertEquals(true, viewModel.hiddenFeaturesUnlocked.value)
    }

    @Test
    fun `provideLocation flows based on current node`() = runTest {
        val myNodeNum = 456
        nodeRepository.setMyNodeInfo(TestDataFactory.createMyNodeInfo(myNodeNum = myNodeNum))
        runCurrent()

        viewModel.provideLocation.test {
            assertEquals(true, expectMostRecentItem()) // Default in FakeUiPrefs is true

            appPreferences.ui.setShouldProvideNodeLocation(myNodeNum, false)
            runCurrent()
            assertEquals(false, expectMostRecentItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `startProvidingLocation and stopProvidingLocation delegate to RadioController`() {
        viewModel.startProvidingLocation()
        assertEquals(true, radioController.startProvideLocationCalled)

        viewModel.stopProvidingLocation()
        assertEquals(true, radioController.stopProvideLocationCalled)
    }

    @Test
    fun `test property based bounds for mesh log retention days`() = runTest {
        checkAll(Arb.int(-100, 500)) { input ->
            viewModel.setMeshLogRetentionDays(input)
            assertTrue(viewModel.meshLogRetentionDays.value in -1..365)
        }
    }

    @Test
    fun `setTheme updates prefs`() = runTest {
        viewModel.setTheme(2)
        assertEquals(2, appPreferences.ui.theme.value)
    }

    @Test
    fun `setShowFullMessageTimestamps updates prefs`() = runTest {
        viewModel.setShowFullMessageTimestamps(true)

        assertEquals(true, appPreferences.ui.showFullMessageTimestamps.value)
    }

    @Test
    fun `setLocale updates prefs`() = runTest {
        viewModel.setLocale("fr")
        assertEquals("fr", appPreferences.ui.locale.value)
    }

    @Test
    fun `showAppIntro updates prefs`() = runTest {
        viewModel.showAppIntro()
        assertEquals(false, appPreferences.ui.appIntroCompleted.value)
    }

    @Test
    fun `setProvideLocation updates prefs for current node`() = runTest {
        val myNodeNum = 123
        nodeRepository.setMyNodeInfo(TestDataFactory.createMyNodeInfo(myNodeNum = myNodeNum))

        viewModel.setProvideLocation(true)
        assertEquals(true, appPreferences.ui.shouldProvideNodeLocation(myNodeNum).value)

        viewModel.setProvideLocation(false)
        assertEquals(false, appPreferences.ui.shouldProvideNodeLocation(myNodeNum).value)
    }

    /** A text message and a Range Test packet from the same sender. */
    @Suppress("DEPRECATION") // Range Test packets still come from radios older than 2.8
    private fun seedTextAndRangeTestLogs() {
        val myNodeNum = 456
        val senderNodeNum = 123
        nodeRepository.setMyNodeInfo(TestDataFactory.createMyNodeInfo(myNodeNum = myNodeNum))
        nodeRepository.setNodes(
            listOf(TestDataFactory.createTestNode(num = senderNodeNum, longName = "Sender Node", shortName = "SN")),
        )
        meshLogRepository.setLogs(
            listOf(
                MeshLog(
                    uuid = "match",
                    message_type = "TEXT",
                    received_date = 1_700_000_000_000,
                    raw_message = "",
                    fromNum = senderNodeNum,
                    portNum = PortNum.TEXT_MESSAGE_APP.value,
                    fromRadio =
                    FromRadio.Builder()
                        .also { wb ->
                            wb.packet =
                                MeshPacket.Builder()
                                    .also { wb ->
                                        wb.from = senderNodeNum
                                        wb.rx_snr = 5.0f
                                        wb.decoded =
                                            Data.Builder()
                                                .also { wb ->
                                                    wb.portnum = PortNum.TEXT_MESSAGE_APP
                                                    wb.payload = "Hello settings".encodeUtf8()
                                                }
                                                .build()
                                    }
                                    .build()
                        }
                        .build(),
                ),
                MeshLog(
                    uuid = "filtered-out",
                    message_type = "RANGE",
                    received_date = 1_700_000_001_000,
                    raw_message = "",
                    fromNum = senderNodeNum,
                    portNum = PortNum.RANGE_TEST_APP.value,
                    fromRadio =
                    FromRadio.Builder()
                        .also { wb ->
                            wb.packet =
                                MeshPacket.Builder()
                                    .also { wb ->
                                        wb.from = senderNodeNum
                                        wb.rx_snr = 6.0f
                                        wb.decoded =
                                            Data.Builder()
                                                .also { wb ->
                                                    wb.portnum = PortNum.RANGE_TEST_APP
                                                    wb.payload = "Ignore me".encodeUtf8()
                                                }
                                                .build()
                                    }
                                    .build()
                        }
                        .build(),
                ),
            ),
        )
    }

    @Test
    fun `saveDataCsv writes filtered export via file service`() = runTest {
        seedTextAndRangeTestLogs()

        val uri = CommonUri.parse("content://test/export.csv")
        viewModel.saveDataCsv(uri, filterPortnum = PortNum.TEXT_MESSAGE_APP.value)
        runCurrent()

        assertTrue(uri in fileService.writtenUris)

        val csvOutput = fileService.readText(uri)
        assertTrue(csvOutput.startsWith("\"date\",\"time\",\"from\""))
        assertTrue(csvOutput.contains("\"123\",\"Sender Node\""))
        assertTrue(csvOutput.contains("Hello settings"))
        assertFalse(csvOutput.contains("Ignore me"))
    }

    @Test
    fun `saveRangeTestCsv exports only Range Test packets`() = runTest {
        seedTextAndRangeTestLogs()

        val uri = CommonUri.parse("content://test/rangetest.csv")
        viewModel.saveRangeTestCsv(uri)
        runCurrent()

        val csvOutput = fileService.readText(uri)
        assertTrue(csvOutput.contains("Ignore me"))
        assertFalse(csvOutput.contains("Hello settings"))
    }

    @Test
    fun `saveNodeDbJson writes node database export via file service`() = runTest {
        nodeRepository.setMyNodeInfo(TestDataFactory.createMyNodeInfo(myNodeNum = 456))
        nodeRepository.setNodes(
            listOf(TestDataFactory.createTestNode(num = 123, longName = "Sender Node", shortName = "SN")),
        )

        val uri = CommonUri.parse("content://test/nodedb.json")
        viewModel.saveNodeDbJson(uri)
        runCurrent()

        assertTrue(uri in fileService.writtenUris)

        val jsonOutput = fileService.readText(uri)
        assertTrue(jsonOutput.contains("\"schemaVersion\": 1"))
        assertTrue(jsonOutput.contains("\"myNodeNum\": 456"))
        assertTrue(jsonOutput.contains("\"num\": 123"))
        assertTrue(jsonOutput.contains("\"longName\": \"Sender Node\""))
    }

    @Test
    fun `setDbCacheLimit updates manager`() = runTest {
        viewModel.setDbCacheLimit(200)
        assertEquals(10, databaseManager.cacheLimit.value) // Clamped to MAX_CACHE_LIMIT
    }

    @Test
    fun `cachedDeviceCountExceeding is zero when nothing would be evicted`() = runTest {
        databaseManager.existingDatabases.addAll(listOf("a", "b", "c"))
        assertEquals(0, viewModel.cachedDeviceCountExceeding(5))
    }

    @Test
    fun `cachedDeviceCountExceeding counts devices past the new limit`() = runTest {
        databaseManager.existingDatabases.addAll(listOf("a", "b", "c", "d", "e"))
        assertEquals(3, viewModel.cachedDeviceCountExceeding(2))
    }
}
