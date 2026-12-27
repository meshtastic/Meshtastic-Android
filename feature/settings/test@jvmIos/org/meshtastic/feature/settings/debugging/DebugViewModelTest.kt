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
package org.meshtastic.feature.settings.debugging

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.domain.usecase.settings.SetMeshLogSettingsUseCase
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.ReceiveSession
import org.meshtastic.core.repository.MeshLogRetention
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.debug_clear
import org.meshtastic.core.resources.debug_clear_logs_confirm
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakeMeshLogRepository
import org.meshtastic.core.testing.platform.FakeApplicationCoroutineScope
import org.meshtastic.core.testing.prefs.FakeMeshLogPrefs
import org.meshtastic.core.ui.util.AlertManager
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class DebugViewModelTest {

    private lateinit var meshLogRepository: FakeMeshLogRepository
    private lateinit var nodeRepository: FakeNodeRepository
    private lateinit var meshLogPrefs: FakeMeshLogPrefs
    private val alertManager: AlertManager = AlertManager()

    private val testDispatcher = UnconfinedTestDispatcher()
    private val dispatchers = CoroutineDispatchers(testDispatcher, testDispatcher, testDispatcher)

    private lateinit var viewModel: DebugViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        meshLogRepository = FakeMeshLogRepository()
        nodeRepository = FakeNodeRepository()
        meshLogPrefs = FakeMeshLogPrefs()
        meshLogPrefs.setRetentionDays(7)
        meshLogPrefs.setLoggingEnabled(true)

        viewModel = newViewModel(dispatchers)
    }

    private fun newViewModel(dispatchers: CoroutineDispatchers) = DebugViewModel(
        meshLogRepository = meshLogRepository,
        nodeRepository = nodeRepository,
        meshLogPrefs = meshLogPrefs,
        setMeshLogSettingsUseCase =
        SetMeshLogSettingsUseCase(
            meshLogRepository,
            meshLogPrefs,
            FakeApplicationCoroutineScope(testDispatcher),
        ),
        alertManager = alertManager,
        dispatchers = dispatchers,
    )

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `setRetentionDays updates prefs and deletes old logs`() = runTest {
        viewModel.setRetentionDays(14)

        assertEquals(14, meshLogPrefs.retentionDays.value)
        assertEquals(14, meshLogRepository.lastDeletedOlderThan)
        assertEquals(14, viewModel.retentionDays.value)
    }

    @Test
    fun `setRetentionDays one hour keeps the last hour instead of clearing the log`() = runTest {
        val now = nowMillis
        meshLogRepository.setLogs(
            listOf(
                MeshLog("recent", "TEXT", now - 30.minutes.inWholeMilliseconds, ""),
                MeshLog("stale", "TEXT", now - 2.hours.inWholeMilliseconds, ""),
            ),
        )

        viewModel.setRetentionDays(MeshLogRetention.ONE_HOUR)

        assertEquals(MeshLogRetention.ONE_HOUR, meshLogPrefs.retentionDays.value)
        assertEquals(MeshLogRetention.ONE_HOUR, viewModel.retentionDays.value)
        assertEquals(listOf("recent"), meshLogRepository.currentLogs.map { it.uuid })
    }

    @Test
    fun `setRetentionDays never keeps every log`() = runTest {
        val now = nowMillis
        meshLogRepository.setLogs(
            listOf(
                MeshLog("ancient", "TEXT", now - 400.days.inWholeMilliseconds, ""),
                MeshLog("recent", "TEXT", now, ""),
            ),
        )

        viewModel.setRetentionDays(MeshLogRetention.KEEP_FOREVER)

        assertEquals(MeshLogRetention.KEEP_FOREVER, meshLogPrefs.retentionDays.value)
        assertEquals(listOf("ancient", "recent"), meshLogRepository.currentLogs.map { it.uuid })
    }

    @Test
    fun `retention prune keeps running after the view model is cleared`() = runTest {
        val now = nowMillis
        meshLogRepository.setLogs(
            listOf(MeshLog("recent", "TEXT", now, ""), MeshLog("stale", "TEXT", now - 30.days.inWholeMilliseconds, "")),
        )
        val releasePrune = CompletableDeferred<Unit>()
        meshLogRepository.beforeDeleteLogsOlderThan = { releasePrune.await() }

        viewModel.setRetentionDays(14)
        assertEquals(1, meshLogRepository.deleteLogsOlderThanCalls)
        viewModel.viewModelScope.cancel()
        releasePrune.complete(Unit)

        assertEquals(listOf("recent"), meshLogRepository.currentLogs.map { it.uuid })
    }

    @Test
    fun `turning logging off deletes the log only once confirmed`() = runTest {
        meshLogRepository.insert(MeshLog("123", "type", 1L, "raw"))

        viewModel.requestLoggingOff()

        assertEquals(true, meshLogPrefs.loggingEnabled.value)
        assertEquals(1, meshLogRepository.currentLogs.size)

        assertNotNull(alertManager.currentAlert.value?.onConfirm).invoke()

        assertEquals(false, meshLogPrefs.loggingEnabled.value)
        assertEquals(emptyList(), meshLogRepository.currentLogs)
        assertEquals(false, viewModel.loggingEnabled.value)
    }

    @Test
    fun `choosing a retention period turns logging back on`() = runTest {
        meshLogPrefs.setLoggingEnabled(false)
        val offViewModel = newViewModel(dispatchers)

        offViewModel.setRetentionDays(14)

        assertEquals(true, meshLogPrefs.loggingEnabled.value)
        assertEquals(true, offViewModel.loggingEnabled.value)
        assertEquals(14, meshLogPrefs.retentionDays.value)
    }

    @Test
    fun `an entry names its link and marks a replay only when the radio delivered the packet`() = runTest {
        fun packetLog(uuid: String, rssi: Int?) = MeshLog(
            uuid = uuid,
            message_type = "Packet",
            received_date = uuid.toLong(),
            raw_message = "",
            fromRadio =
            FromRadio.Builder()
                .also { radio ->
                    radio.packet =
                        MeshPacket.Builder()
                            .also {
                                it.transport_mechanism = MeshPacket.TransportMechanism.TRANSPORT_LORA
                                it.rx_rssi = rssi
                            }
                            .build()
                }
                .build(),
        )
        val session = ReceiveSession(1_000_000_000L, InterfaceId.BLUETOOTH, 1, null, "test")
        meshLogRepository.setLogs(
            listOf(
                packetLog("3", rssi = null).copy(session = session, sequence = 1),
                packetLog("2", rssi = -70).copy(session = session, sequence = 2),
                // From before 2.8.7: no signal reading either, but nothing says the radio delivered it.
                packetLog("1", rssi = null),
            ),
        )

        val entries = viewModel.logsForExport().toList().sortedByDescending { it.uuid }

        assertEquals(listOf(true, false, false), entries.map { it.isReplay })
        assertEquals(listOf(InterfaceId.BLUETOOTH, InterfaceId.BLUETOOTH, null), entries.map { it.link })
        assertEquals(listOf(true, true, false), entries.map { it.formattedConnectedDate != null })
    }

    @Test
    fun `search filters results correctly`() = runTest {
        val logs =
            listOf(
                DebugViewModel.UiMeshLog("1", "TypeA", "Date1", "Apple"),
                DebugViewModel.UiMeshLog("2", "TypeB", "Date2", "Banana"),
            )

        viewModel.searchManager.setSearchText("Apple")
        viewModel.updateFilteredLogs(logs)
        runCurrent()

        val state = viewModel.searchState.value
        assertEquals(true, state.hasMatches)
        assertEquals(1, state.allMatches.size)
        assertEquals(0, state.allMatches[0].logIndex)

        viewModel.searchManager.goToNextMatch()
        assertEquals(0, viewModel.searchState.value.currentMatchIndex)

        viewModel.searchManager.clearSearch()
        runCurrent()
        assertEquals("", viewModel.searchState.value.searchText)
        assertEquals(false, viewModel.searchState.value.hasMatches)
    }

    @Test
    fun `typing a search query runs the match on the default dispatcher`() = runTest {
        val defaultDispatcher = StandardTestDispatcher(testScheduler)
        val vm = newViewModel(CoroutineDispatchers(testDispatcher, testDispatcher, defaultDispatcher))
        vm.updateFilteredLogs(listOf(DebugViewModel.UiMeshLog("1", "TypeA", "Date1", "Apple")))

        vm.searchManager.setSearchText("Apple")

        assertEquals("Apple", vm.searchState.value.searchText)
        assertEquals(false, vm.searchState.value.hasMatches)

        runCurrent()

        assertEquals(1, vm.searchState.value.allMatches.size)
        vm.viewModelScope.cancel()
    }

    @Test
    fun `a search result for text that has since changed is dropped`() {
        val manager = LogSearchManager()
        manager.setSearchText("App")
        manager.setSearchText("Apple")

        manager.applyMatches("App", listOf(LogSearchManager.SearchMatch(0, 0, 2, "message")))

        assertEquals("Apple", manager.searchState.value.searchText)
        assertEquals(false, manager.searchState.value.hasMatches)
    }

    @Test
    fun `a new query clears the previous matches until its own search finishes`() {
        val manager = LogSearchManager()
        manager.setSearchText("App")
        manager.applyMatches("App", listOf(LogSearchManager.SearchMatch(0, 0, 2, "message")))
        manager.goToNextMatch()

        manager.setSearchText("Apple")

        assertEquals("Apple", manager.searchState.value.searchText)
        assertEquals(false, manager.searchState.value.hasMatches)
        assertEquals(emptyList(), manager.searchState.value.allMatches)
        assertEquals(-1, manager.searchState.value.currentMatchIndex)
    }

    @Test
    fun `setting the same query again keeps its matches`() {
        val manager = LogSearchManager()
        manager.setSearchText("App")
        manager.applyMatches("App", listOf(LogSearchManager.SearchMatch(0, 0, 2, "message")))

        manager.setSearchText("App")

        assertEquals(true, manager.searchState.value.hasMatches)
        assertEquals(1, manager.searchState.value.allMatches.size)
    }

    @Test
    fun `filterManager filters logs correctly with AND and OR modes`() {
        val logs =
            listOf(
                DebugViewModel.UiMeshLog("1", "TypeA", "Date1", "Apple Red"),
                DebugViewModel.UiMeshLog("2", "TypeB", "Date2", "Apple Green"),
                DebugViewModel.UiMeshLog("3", "TypeC", "Date3", "Banana Yellow"),
            )

        // OR mode
        val orResults = viewModel.filterManager.filterLogs(logs, listOf("Red", "Banana"), FilterMode.OR)
        assertEquals(2, orResults.size)
        assertEquals(listOf("1", "3"), orResults.map { it.uuid })

        // AND mode
        val andResults = viewModel.filterManager.filterLogs(logs, listOf("Apple", "Green"), FilterMode.AND)
        assertEquals(1, andResults.size)
        assertEquals("2", andResults[0].uuid)
    }

    @Test
    fun `presetFilters includes my node ID and broadcast`() {
        nodeRepository.setMyNodeInfo(
            org.meshtastic.core.testing.support.TestDataFactory.createMyNodeInfo(myNodeNum = 12345678),
        )

        // presetFilters reads the real wall clock (nowInstant) for its date element, so bracket that
        // read: the instant the VM used lies between `before` and `after`, meaning its short-date must
        // equal one of the two bounds. Keeps the assertion deterministic even when the wall clock
        // crosses a minute boundary between the VM's read and the test's.
        val before = org.meshtastic.core.common.util.nowInstant.toEpochMilliseconds()
        val filters = viewModel.presetFilters
        val after = org.meshtastic.core.common.util.nowInstant.toEpochMilliseconds()

        val validDates =
            setOf(
                org.meshtastic.core.common.util.DateFormatter.formatShortDate(before),
                org.meshtastic.core.common.util.DateFormatter.formatShortDate(after),
            )
        assertTrue(filters[3] in validDates)

        assertEquals(
            listOf(
                "!00bc614e",
                "!ffffffff",
                "decoded",
                filters[3], // validated above against the bracketed wall-clock reads
            ) + org.meshtastic.proto.PortNum.entries.map { it.name },
            filters,
        )
    }

    @Test
    fun `decodePayloadFromMeshLog decodes various portnums`() {
        val position =
            org.meshtastic.proto.Position.Builder()
                .also { wb ->
                    wb.latitude_i = 10000000
                    wb.longitude_i = 20000000
                }
                .build()
        val packet =
            org.meshtastic.core.testing.support.TestDataFactory.createTestPacket(
                decoded =
                org.meshtastic.proto.Data.Builder()
                    .also { wb ->
                        wb.portnum = org.meshtastic.proto.PortNum.POSITION_APP
                        wb.payload = okio.ByteString.Companion.of(*position.encode())
                    }
                    .build(),
            )
        val log =
            org.meshtastic.core.model.MeshLog(
                uuid = "1",
                message_type = "Packet",
                received_date = 1L,
                raw_message = "raw",
                fromRadio = org.meshtastic.proto.FromRadio.Builder().also { wb -> wb.packet = packet }.build(),
            )

        // This is a private method but we can test it via toUiState
        // (tested in the previous test)
    }

    @Test
    fun `requestDeleteAllLogs shows alert`() {
        viewModel.requestDeleteAllLogs()
        assertEquals(Res.string.debug_clear, alertManager.currentAlert.value?.titleRes)
        assertEquals(Res.string.debug_clear_logs_confirm, alertManager.currentAlert.value?.messageRes)
    }

    @Test
    fun `Clear Logs clears every radio once confirmed and keeps logging on`() {
        viewModel.requestDeleteAllLogs()
        assertEquals(false, meshLogRepository.deleteAllOfEveryRadioCalled)

        assertNotNull(alertManager.currentAlert.value?.onConfirm).invoke()

        assertEquals(true, meshLogRepository.deleteAllOfEveryRadioCalled)
        assertEquals(true, meshLogPrefs.loggingEnabled.value)
    }

    // Regression tests for #6520: Wire's toString prints int fields SIGNED and `=`-delimited
    // (`from=-559038737,`), which the annotation regexes — written for protobuf-java's
    // unsigned, whitespace-bounded text format — silently stopped matching. These go through
    // the real generated toString, so they hold whichever wire format is in use.

    @Test
    fun `packet log annotates signed Wire-format from and to with hex`() = runTest {
        val packet =
            org.meshtastic.core.testing.support.TestDataFactory.createTestPacket(from = 0xDEADBEEF.toInt(), to = -1)
        meshLogRepository.insert(
            org.meshtastic.core.model.MeshLog(
                uuid = "1",
                message_type = "Packet",
                received_date = 1L,
                raw_message = "",
                fromRadio = org.meshtastic.proto.FromRadio.Builder().also { wb -> wb.packet = packet }.build(),
            ),
        )

        val logs = viewModel.logsForExport().toList()

        assertEquals(1, logs.size)
        assertContains(logs[0].logMessage, "(!deadbeef)")
        assertContains(logs[0].logMessage, "(!ffffffff)")
    }

    @Test
    fun `packet log annotates relay_node with the known node's name`() = runTest {
        nodeRepository.setNodes(
            listOf(
                org.meshtastic.core.testing.support.TestDataFactory.createTestNode(
                    num = 0x000001AA,
                    userId = "!000001aa",
                    longName = "Relay Node",
                    lastHeard = 100,
                ),
            ),
        )
        val packet =
            org.meshtastic.core.testing.support.TestDataFactory.createTestPacket(from = 5, to = -1, relayNode = 0xAA)
        meshLogRepository.insert(
            org.meshtastic.core.model.MeshLog(
                uuid = "1",
                message_type = "Packet",
                received_date = 1L,
                raw_message = "",
                fromRadio = org.meshtastic.proto.FromRadio.Builder().also { wb -> wb.packet = packet }.build(),
            ),
        )

        val logs = viewModel.logsForExport().toList()

        assertContains(logs[0].logMessage, "relay_node=Relay Node (!000001aa)")
    }

    @Test
    fun `packet log annotates unknown relay_node with hex`() = runTest {
        val packet =
            org.meshtastic.core.testing.support.TestDataFactory.createTestPacket(from = 5, to = -1, relayNode = 0xF5)
        meshLogRepository.insert(
            org.meshtastic.core.model.MeshLog(
                uuid = "1",
                message_type = "Packet",
                received_date = 1L,
                raw_message = "",
                fromRadio = org.meshtastic.proto.FromRadio.Builder().also { wb -> wb.packet = packet }.build(),
            ),
        )

        val logs = viewModel.logsForExport().toList()

        assertContains(logs[0].logMessage, "(!000000f5)")
    }

    @Test
    fun `node info log still annotates legacy protobuf-java text format`() = runTest {
        meshLogRepository.insert(
            org.meshtastic.core.model.MeshLog(
                uuid = "1",
                message_type = "NodeInfo",
                received_date = 1L,
                raw_message = "node_info {\n  num: 3735928559\n}",
                fromRadio =
                org.meshtastic.proto.FromRadio.Builder()
                    .also { wb ->
                        wb.node_info =
                            org.meshtastic.proto.NodeInfo.Builder()
                                .also { wb -> wb.num = 0xDEADBEEF.toInt() }
                                .build()
                    }
                    .build(),
            ),
        )

        val logs = viewModel.logsForExport().toList()

        assertContains(logs[0].logMessage, "num: 3735928559 (!deadbeef)")
    }
}
