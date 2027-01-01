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
package org.meshtastic.feature.node.metrics

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.metrics_export_failed
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.node.FakeTracerouteSnapshotRepository
import org.meshtastic.core.testing.packet.FakeMeshLogRepository
import org.meshtastic.core.testing.platform.FakeFileService
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.feature.node.detail.FakeNodeRequestActions
import org.meshtastic.feature.node.detail.FakeTracerouteResponseProvider
import org.meshtastic.feature.node.detail.NodeDetailUiState
import org.meshtastic.feature.node.domain.usecase.FakeGetNodeDetailsUseCase
import org.meshtastic.feature.node.model.MetricsState
import org.meshtastic.feature.node.model.TimeFrame
import org.meshtastic.proto.AirQualityMetrics
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.EnvironmentMetrics
import org.meshtastic.proto.HostMetrics
import org.meshtastic.proto.LocalStats
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Paxcount
import org.meshtastic.proto.Position
import org.meshtastic.proto.PowerMetrics
import org.meshtastic.proto.Telemetry
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MetricsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val dispatchers = CoroutineDispatchers(main = testDispatcher, io = testDispatcher, default = testDispatcher)

    private val meshLogRepository = FakeMeshLogRepository()
    private val tracerouteResponseProvider = FakeTracerouteResponseProvider()
    private val nodeRepository = FakeNodeRepository()
    private val tracerouteSnapshotRepository = FakeTracerouteSnapshotRepository()
    private val nodeRequestActions = FakeNodeRequestActions()
    private val alertManager = org.meshtastic.core.ui.util.AlertManager()
    private val getNodeDetailsUseCase = FakeGetNodeDetailsUseCase()
    private val fileService = FakeFileService()

    private lateinit var viewModel: MetricsViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        // Default setup for flows

        // Mock the case where we get node details
        getNodeDetailsUseCase.fallback = flowOf(NodeDetailUiState())

        viewModel = createViewModel()
    }

    private fun createViewModel(destNum: Int = 1234, files: FakeFileService = fileService) = MetricsViewModel(
        destNum = destNum,
        dispatchers = dispatchers,
        meshLogRepository = meshLogRepository,
        tracerouteResponseProvider = tracerouteResponseProvider,
        nodeRepository = nodeRepository,
        tracerouteSnapshotRepository = tracerouteSnapshotRepository,
        nodeRequestActions = nodeRequestActions,
        alertManager = alertManager,
        getNodeDetailsUseCase = getNodeDetailsUseCase,
        fileService = files,
        uiPrefs = FakeUiPrefs(),
    )

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testInitialization() {
        assertNotNull(viewModel)
    }

    @Test
    fun `state reflects updates from getNodeDetailsUseCase`() = runTest(testDispatcher) {
        val nodeDetailFlow = MutableStateFlow(NodeDetailUiState())
        getNodeDetailsUseCase.flows[1234] = nodeDetailFlow.asStateFlow()

        val vm = createViewModel()
        vm.state.test {
            assertEquals(MetricsState.Empty, awaitItem())

            val newState = MetricsState(isFahrenheit = true)
            nodeDetailFlow.value = NodeDetailUiState(metricsState = newState)

            assertEquals(newState, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Each collection of the use case decodes the node's whole stored history. */
    @Test
    fun `a screen that shows both metrics states loads the node once`() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.availableTimeFrames.test {
            awaitItem()
            testScheduler.advanceUntilIdle()
            assertEquals(listOf(1234), getNodeDetailsUseCase.requestedNodes)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `availableTimeFrames filters based on oldest data`() = runTest(testDispatcher) {
        val now = org.meshtastic.core.common.util.nowSeconds

        val nodeDetailFlow = MutableStateFlow(NodeDetailUiState())
        getNodeDetailsUseCase.flows[1234] = nodeDetailFlow.asStateFlow()

        val vm = createViewModel()
        vm.availableTimeFrames.test {
            // Skip initial values
            var current = awaitItem()

            // Provide data from 2 hours ago (7200 seconds)
            // This should make ONE_HOUR available, but not TWENTY_FOUR_HOURS
            val twoHoursAgo = now - 7200
            nodeDetailFlow.value =
                NodeDetailUiState(
                    node =
                    org.meshtastic.core.model.Node(
                        num = 1234,
                        user = org.meshtastic.proto.User.Builder().also { wb -> wb.id = "!1234" }.build(),
                    ),
                    environmentState =
                    EnvironmentMetricsState(
                        environmentMetrics =
                        listOf(Telemetry.Builder().also { wb -> wb.time = twoHoursAgo.toInt() }.build()),
                    ),
                )

            // We might get multiple emissions as flows propagate
            current = awaitItem()
            while (current.size == TimeFrame.entries.size) { // Skip the initial "all" if it's still there
                current = awaitItem()
            }

            assertTrue(current.contains(TimeFrame.ONE_HOUR))
            assertTrue(!current.contains(TimeFrame.TWENTY_FOUR_HOURS), "Should not contain 24h for 2h old data")

            // Provide data from 8 days ago
            val eightDaysAgo = now - (8 * 24 * 3600)
            nodeDetailFlow.value =
                NodeDetailUiState(
                    node =
                    org.meshtastic.core.model.Node(
                        num = 1234,
                        user = org.meshtastic.proto.User.Builder().also { wb -> wb.id = "!1234" }.build(),
                    ),
                    environmentState =
                    EnvironmentMetricsState(
                        environmentMetrics =
                        listOf(Telemetry.Builder().also { wb -> wb.time = eightDaysAgo.toInt() }.build()),
                    ),
                )

            current = awaitItem()
            assertTrue(current.contains(TimeFrame.SEVEN_DAYS))

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `savePositionCSV writes correct data`() = runTest(testDispatcher) {
        val testPosition =
            Position.Builder()
                .also { wb ->
                    wb.latitude_i = 123456789
                    wb.longitude_i = -987654321
                    wb.altitude = 100
                    wb.sats_in_view = 5
                    wb.ground_speed = 10
                    wb.ground_track = 123456
                    wb.time = 1700000000
                }
                .build()

        val nodeDetailFlow =
            MutableStateFlow(NodeDetailUiState(metricsState = MetricsState(positionLogs = listOf(testPosition))))
        getNodeDetailsUseCase.flows[1234] = nodeDetailFlow.asStateFlow()

        val vm = createViewModel()
        // Wait for state to be collected so it's not Empty when savePositionCSV is called
        vm.state.test {
            awaitItem() // Empty
            awaitItem() // with position

            val uri = CommonUri.parse("content://test")
            vm.savePositionCSV(uri, listOf(testPosition))
            runCurrent()

            assertEquals(listOf(uri), fileService.writtenUris)

            val csvOutput = fileService.readText(uri)
            assertTrue(csvOutput.startsWith("\"date\",\"time\",\"latitude\",\"longitude\""))
            assertTrue(csvOutput.contains("12.3456789"))
            assertTrue(csvOutput.contains("-98.7654321"))
            assertTrue(csvOutput.contains("\"100\",\"5\",\"10\",\"1.23\""))

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saveDeviceMetricsCSV writes correct data`() = runTest(testDispatcher) {
        val testTelemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 1700000000
                    wb.device_metrics =
                        DeviceMetrics.Builder()
                            .also { wb ->
                                wb.battery_level = 80
                                wb.voltage = 4.1f
                                wb.channel_utilization = 12.5f
                                wb.air_util_tx = 3.25f
                                wb.uptime_seconds = 3600
                            }
                            .build()
                }
                .build()

        val nodeDetailFlow =
            MutableStateFlow(NodeDetailUiState(metricsState = MetricsState(deviceMetrics = listOf(testTelemetry))))
        getNodeDetailsUseCase.flows[1234] = nodeDetailFlow.asStateFlow()

        val vm = createViewModel()
        vm.state.test {
            awaitItem()
            awaitItem()

            val uri = CommonUri.parse("content://test")
            vm.saveDeviceMetricsCSV(uri, listOf(testTelemetry))
            runCurrent()

            assertEquals(listOf(uri), fileService.writtenUris)

            val csvOutput = fileService.readText(uri)
            assertTrue(
                csvOutput.startsWith(
                    "\"date\",\"time\",\"batteryLevel\",\"voltage\",\"channelUtilization\",\"airUtilTx\",\"uptimeSeconds\"",
                ),
            )
            assertTrue(csvOutput.contains("\"80\",\"4.1\",\"12.5\",\"3.25\",\"3600\""))

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saveEnvironmentMetricsCSV writes correct data`() = runTest(testDispatcher) {
        val testTelemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 1700000000
                    wb.environment_metrics =
                        EnvironmentMetrics.Builder()
                            .also { wb ->
                                wb.temperature = 21.5f
                                wb.relative_humidity = 55.5f
                                wb.barometric_pressure = 1013.25f
                                wb.gas_resistance = 12.3f
                                wb.iaq = 42
                                wb.wind_speed = 5.5f
                                wb.wind_direction = 180
                                wb.soil_temperature = 18.75f
                                wb.soil_moisture = 65
                                wb.one_wire_temperature_ch0 = 1f
                                wb.one_wire_temperature_ch1 = 2f
                                wb.one_wire_temperature_ch2 = 3f
                                // 0 V is a real reading on an unloaded ADC input, so it exports as 0.0, not empty.
                                wb.adc_voltage_ch0 = 3.3f
                                wb.adc_voltage_ch1 = 0f
                                wb.lightning_strike_count_1h = 3
                                wb.lightning_distance_km = 12f
                                wb.lux = 800f
                                wb.uv_lux = 2.5f
                                wb.radiation = 0f
                                wb.voltage = 3.7f
                                wb.current = 0.5f
                                wb.wind_gust = 8f
                                wb.wind_lull = 1.5f
                                wb.rainfall_1h = 0.25f
                                wb.rainfall_24h = 4f
                            }
                            .build()
                }
                .build()

        val nodeDetailFlow =
            MutableStateFlow(
                NodeDetailUiState(
                    metricsState = MetricsState(deviceMetrics = emptyList()),
                    environmentState = EnvironmentMetricsState(environmentMetrics = listOf(testTelemetry)),
                ),
            )
        getNodeDetailsUseCase.flows[1234] = nodeDetailFlow.asStateFlow()

        val vm = createViewModel()
        vm.state.test {
            awaitItem()

            val uri = CommonUri.parse("content://test")
            vm.saveEnvironmentMetricsCSV(uri, listOf(testTelemetry))
            runCurrent()

            assertEquals(listOf(uri), fileService.writtenUris)

            val csvOutput = fileService.readText(uri)
            assertTrue(
                csvOutput.startsWith(
                    "\"date\",\"time\",\"temperature\",\"relativeHumidity\",\"barometricPressure\",\"gasResistance\",\"iaq\",\"windSpeed\",\"windDirection\",\"soilTemperature\",\"soilMoisture\",\"oneWireTemp1\",\"oneWireTemp2\",\"oneWireTemp3\",\"oneWireTemp4\",\"oneWireTemp5\",\"oneWireTemp6\",\"oneWireTemp7\",\"oneWireTemp8\",\"adcVoltage1\",\"adcVoltage2\",\"adcVoltage3\",\"adcVoltage4\",\"adcVoltage5\",\"adcVoltage6\",\"adcVoltage7\",\"adcVoltage8\",\"lightningStrikeCount1h\",\"lightningDistanceKm\",\"lux\",\"uvLux\",\"radiation\",\"voltage\",\"current\",\"windGust\",\"windLull\",\"rainfall1h\",\"rainfall24h\"\n",
                ),
            )
            assertTrue(
                csvOutput.contains(
                    "\"21.5\",\"55.5\",\"1013.25\",\"12.3\",\"42\",\"5.5\",\"180\",\"18.75\",\"65\",\"1.0\",\"2.0\",\"3.0\",\"\",\"\",\"\",\"\",\"\",\"3.3\",\"0.0\",\"\",\"\",\"\",\"\",\"\",\"\",\"3\",\"12.0\",\"800.0\",\"2.5\",\"0.0\",\"3.7\",\"0.5\",\"8.0\",\"1.5\",\"0.25\",\"4.0\"\n",
                ),
            )

            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A status register of 0 is a healthy sensor, and 0 is a reading: it exports as "0", never as an empty cell. */
    @Test
    fun `saveAirQualityMetricsCSV exports the raw pm status register`() = runTest(testDispatcher) {
        val testTelemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 1700000000
                    wb.air_quality_metrics =
                        AirQualityMetrics.Builder()
                            .also { wb ->
                                wb.pm10_standard = 5
                                wb.pm_status_flags = 0
                            }
                            .build()
                }
                .build()

        val nodeDetailFlow =
            MutableStateFlow(
                NodeDetailUiState(metricsState = MetricsState(airQualityMetrics = listOf(testTelemetry))),
            )
        getNodeDetailsUseCase.flows[1234] = nodeDetailFlow.asStateFlow()

        val vm = createViewModel()
        vm.state.test {
            awaitItem()
            awaitItem()

            val uri = CommonUri.parse("content://test")
            vm.saveAirQualityMetricsCSV(uri, listOf(AirQualitySample(testTelemetry, aqi = null)))
            runCurrent()

            assertEquals(listOf(uri), fileService.writtenUris)

            val lines = fileService.readText(uri).lines()
            assertTrue(lines[0].startsWith("\"date\",\"time\",\"aqi\",\"pm10_standard\","))
            assertTrue(lines[0].endsWith("\"particles_tps\",\"pm_status_flags\""))
            assertTrue(lines[1].contains("\"\",\"5\",\"\","), "no AQI, then the PM1.0 reading")
            assertTrue(lines[1].endsWith("\"\",\"0\""), "absent particles_tps, then the zero register")

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saveSignalMetricsCSV writes correct data`() = runTest(testDispatcher) {
        val testPacket =
            MeshPacket.Builder()
                .also { wb ->
                    wb.rx_time = 1700000000
                    wb.rx_rssi = -105
                    wb.rx_snr = 7.5f
                }
                .build()

        val nodeDetailFlow =
            MutableStateFlow(NodeDetailUiState(metricsState = MetricsState(signalMetrics = listOf(testPacket))))
        getNodeDetailsUseCase.flows[1234] = nodeDetailFlow.asStateFlow()

        val vm = createViewModel()
        vm.state.test {
            awaitItem()
            awaitItem()

            val uri = CommonUri.parse("content://test")
            vm.saveSignalMetricsCSV(uri, listOf(testPacket))
            runCurrent()

            assertEquals(listOf(uri), fileService.writtenUris)

            val csvOutput = fileService.readText(uri)
            assertTrue(csvOutput.startsWith("\"date\",\"time\",\"rssi\",\"snr\""))
            assertTrue(csvOutput.contains("\"-105\",\"7.5\""))

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `saveLocalStatsCSV writes only provided visible data`() = runTest(testDispatcher) {
        val visibleTelemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 1700000000
                    wb.local_stats =
                        LocalStats.Builder()
                            .also { wb ->
                                wb.noise_floor = -112
                                wb.uptime_seconds = 3600
                                wb.channel_utilization = 12.5f
                                wb.air_util_tx = 3.25f
                                wb.num_packets_tx = 2
                                wb.num_packets_rx = 3
                                wb.num_packets_rx_bad = 1
                                wb.num_rx_dupe = 4
                                wb.num_tx_relay = 5
                                wb.num_tx_relay_canceled = 6
                                wb.num_online_nodes = 7
                                wb.num_total_nodes = 8
                            }
                            .build()
                }
                .build()
        val hiddenTelemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 1600000000
                    wb.local_stats =
                        LocalStats.Builder()
                            .also { wb ->
                                wb.noise_floor = -99
                                wb.uptime_seconds = 10
                            }
                            .build()
                }
                .build()

        val nodeDetailFlow =
            MutableStateFlow(
                NodeDetailUiState(
                    metricsState = MetricsState(localStats = listOf(visibleTelemetry, hiddenTelemetry)),
                ),
            )
        getNodeDetailsUseCase.flows[1234] = nodeDetailFlow.asStateFlow()

        val vm = createViewModel()
        vm.state.test {
            awaitItem()
            awaitItem()

            val uri = CommonUri.parse("content://test")
            vm.saveLocalStatsCSV(uri, listOf(visibleTelemetry))
            runCurrent()

            assertEquals(listOf(uri), fileService.writtenUris)

            val csvOutput = fileService.readText(uri)
            assertTrue(csvOutput.startsWith("\"date\",\"time\",\"noise_floor_dbm\",\"uptime_seconds\""))
            assertTrue(csvOutput.contains("\"-112\",\"3600\",\"12.5\",\"3.25\""))
            assertTrue(csvOutput.contains("\"2\",\"3\",\"1\",\"4\",\"5\",\"6\",\"7\",\"8\""))
            assertTrue(!csvOutput.contains("-99"), "Should only export the rows supplied by the screen")

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `clearLocalStats deletes local stats logs for route node`() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.clearLocalStats()
        runCurrent()

        assertEquals(1234, meshLogRepository.lastDeletedLocalStatsNodeNum)
    }

    @Test
    fun `deleteTelemetry deletes the entry for the route node and then the manually chosen node`() =
        runTest(testDispatcher) {
            val telemetry = Telemetry.Builder().also { wb -> wb.time = 1 }.build()

            val vm = createViewModel()
            vm.deleteTelemetry(telemetry)
            runCurrent()
            assertEquals(listOf(1234 to telemetry), meshLogRepository.deletedTelemetryLogs)

            vm.setNodeId(5678)
            vm.deleteTelemetry(telemetry)
            runCurrent()
            assertEquals(listOf(1234 to telemetry, 5678 to telemetry), meshLogRepository.deletedTelemetryLogs)
        }

    @Test
    fun `savePowerMetricsCSV writes correct data`() = runTest(testDispatcher) {
        val testTelemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 1700000000
                    wb.power_metrics =
                        PowerMetrics.Builder()
                            .also { wb ->
                                wb.ch1_voltage = 3.3f
                                wb.ch1_current = 0.1f
                                wb.ch2_voltage = 5.0f
                                wb.ch2_current = 0.2f
                                wb.ch3_voltage = 12.0f
                                wb.ch3_current = 0.3f
                            }
                            .build()
                }
                .build()

        val nodeDetailFlow =
            MutableStateFlow(NodeDetailUiState(metricsState = MetricsState(powerMetrics = listOf(testTelemetry))))
        getNodeDetailsUseCase.flows[1234] = nodeDetailFlow.asStateFlow()

        val vm = createViewModel()
        vm.state.test {
            awaitItem()
            awaitItem()

            val uri = CommonUri.parse("content://test")
            vm.savePowerMetricsCSV(uri, listOf(testTelemetry))
            runCurrent()

            assertEquals(listOf(uri), fileService.writtenUris)

            val csvOutput = fileService.readText(uri)
            assertTrue(
                csvOutput.startsWith(
                    "\"date\",\"time\",\"ch1Voltage\",\"ch1Current\",\"ch2Voltage\",\"ch2Current\",\"ch3Voltage\",\"ch3Current\"",
                ),
            )
            assertTrue(csvOutput.contains("\"3.3\",\"0.1\",\"5.0\",\"0.2\",\"12.0\",\"0.3\""))

            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun exportedLines(save: MetricsViewModel.(CommonUri) -> Unit): List<String> {
        val uri = CommonUri.parse("content://test")
        viewModel.save(uri)
        testDispatcher.scheduler.runCurrent()
        return fileService.readText(uri).trimEnd('\n').lines()
    }

    @Test
    fun `an export that could not be written is reported`() = runTest(testDispatcher) {
        val failing = createViewModel(files = FakeFileService(writeSucceeds = false))
        val uri = CommonUri.parse("content://test")

        val reported =
            listOf<MetricsViewModel.() -> Unit>(
                { savePositionCSV(uri, emptyList()) },
                { savePositionGpx(uri, emptyList(), "track") },
            )
                .map { export ->
                    alertManager.dismissAlert()
                    failing.export()
                    runCurrent()
                    alertManager.currentAlert.value?.titleRes
                }

        assertEquals(
            listOf<StringResource?>(Res.string.metrics_export_failed, Res.string.metrics_export_failed),
            reported,
        )
    }

    /** The log repository hands the export these sentinels for readings the node never sent. */
    @Test
    fun `environment CSV leaves absent readings empty`() = runTest(testDispatcher) {
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 1700000000
                    wb.environment_metrics =
                        EnvironmentMetrics.Builder()
                            .also { em ->
                                em.temperature = Float.NaN
                                em.gas_resistance = Float.NaN
                                em.iaq = Int.MIN_VALUE
                                em.soil_moisture = Int.MIN_VALUE
                                em.lux = Float.NaN
                                em.wind_speed = 0f
                            }
                            .build()
                }
                .build()

        val cells = exportedLines { saveEnvironmentMetricsCSV(it, listOf(telemetry)) }[1].split(",").drop(2)

        assertEquals(listOf("\"0.0\""), cells.filter { it != "\"\"" })
    }

    @Test
    fun `power CSV carries every charted channel`() = runTest(testDispatcher) {
        @Suppress("DEPRECATION")
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 1700000000
                    wb.power_metrics =
                        PowerMetrics.Builder()
                            .also { pm ->
                                pm.ch4_voltage = 4.4f
                                pm.ch8_current = 8.8f
                            }
                            .build()
                }
                .build()

        val (header, row) = exportedLines { savePowerMetricsCSV(it, listOf(telemetry)) }.map { it.split(",") }

        assertEquals("\"4.4\"", row[header.indexOf("\"ch4Voltage\"")])
        assertEquals("\"8.8\"", row[header.indexOf("\"ch8Current\"")])
    }

    @Test
    fun `host CSV writes loads as load averages`() = runTest(testDispatcher) {
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 1700000000
                    wb.host_metrics =
                        HostMetrics.Builder()
                            .also { hm ->
                                hm.load1 = 0
                                hm.load5 = 29
                                hm.load15 = 150
                                hm.freemem_bytes = 1024
                                hm.diskfree1_bytes = 2048
                                hm.uptime_seconds = 60
                            }
                            .build()
                }
                .build()

        val lines = exportedLines { saveHostMetricsCSV(it, listOf(telemetry)) }

        assertTrue(lines[1].endsWith("\"0.0\",\"0.29\",\"1.5\",\"1024\",\"2048\",\"\",\"\",\"60\""), lines[1])
    }

    @Test
    fun `pax CSV carries the charted total`() = runTest(testDispatcher) {
        val log = MeshLog(uuid = "1", message_type = "pax", received_date = 1700000000000L, raw_message = "")
        val pax =
            Paxcount.Builder()
                .also { wb ->
                    wb.ble = 7
                    wb.wifi = 5
                    wb.uptime = 60
                }
                .build()

        val lines = exportedLines { savePaxMetricsCSV(it, listOf(log to pax)) }

        assertTrue(lines[1].startsWith("\"2023-11-1"), lines[1])
        assertTrue(lines[1].endsWith("\"12\",\"7\",\"5\",\"60\""), lines[1])
    }

    @Test
    fun `traceroute CSV leaves the hops of an unanswered request empty`() = runTest(testDispatcher) {
        val request = MeshLog(uuid = "1", message_type = "t", received_date = 1700000000000L, raw_message = "")

        val lines = exportedLines { saveTracerouteCSV(it, resolveTraceroutePoints(listOf(request), emptyList())) }

        assertTrue(lines[1].endsWith("\"requested\",\"\",\"\",\"\""), lines[1])
    }

    @Test
    fun `requestPosition and requestTraceroute forward optional channelIndex`() = runTest(testDispatcher) {
        viewModel.requestPosition()
        viewModel.requestPosition(channelIndex = 2)
        viewModel.requestTraceroute()
        viewModel.requestTraceroute(channelIndex = 4)
        runCurrent()

        assertEquals(listOf(null, 2), nodeRequestActions.positionRequests.map { it.channelIndex })
        assertEquals(listOf(null, 4), nodeRequestActions.tracerouteRequests.map { it.channelIndex })
    }
}
