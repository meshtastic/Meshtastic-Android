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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import okio.BufferedSink
import okio.ByteString.Companion.decodeBase64
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.common.util.csvRow
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.TelemetryType
import org.meshtastic.core.model.TracerouteOverlay
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.evaluateTracerouteMapAvailability
import org.meshtastic.core.model.fixOrNull
import org.meshtastic.core.model.noiseFloorOrNull
import org.meshtastic.core.model.util.GeoConstants
import org.meshtastic.core.model.util.TELEMETRY_CHANNEL_COUNT
import org.meshtastic.core.model.util.TimeConstants.MS_PER_SEC
import org.meshtastic.core.model.util.UnitConversions
import org.meshtastic.core.model.util.adcVoltage
import org.meshtastic.core.model.util.oneWireTemperature
import org.meshtastic.core.model.util.rxTimeOrNull
import org.meshtastic.core.model.util.snrOrNull
import org.meshtastic.core.model.util.withOneWireTemperature
import org.meshtastic.core.repository.FileService
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.TracerouteResponseProvider
import org.meshtastic.core.repository.TracerouteSnapshotRepository
import org.meshtastic.core.repository.UiPrefs
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.metrics_export_failed
import org.meshtastic.core.resources.metrics_export_failed_detail
import org.meshtastic.core.resources.okay
import org.meshtastic.core.resources.traceroute
import org.meshtastic.core.resources.view_on_map
import org.meshtastic.core.ui.util.AlertManager
import org.meshtastic.core.ui.util.toMessageRes
import org.meshtastic.core.ui.viewmodel.safeLaunch
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.feature.node.detail.NodeDetailUiState
import org.meshtastic.feature.node.detail.NodeRequestActions
import org.meshtastic.feature.node.domain.usecase.GetNodeDetailsUseCase
import org.meshtastic.feature.node.model.MetricsState
import org.meshtastic.feature.node.model.TimeFrame
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry
import kotlin.time.Instant
import org.meshtastic.proto.Paxcount as ProtoPaxcount

/**
 * ViewModel responsible for managing and graphing metrics (telemetry, signal strength, paxcount) for a specific node.
 */
@AssistedInject
@Suppress("LongParameterList", "TooManyFunctions")
open class MetricsViewModel(
    @Assisted val destNum: Int,
    protected val dispatchers: CoroutineDispatchers,
    private val meshLogRepository: MeshLogRepository,
    private val tracerouteResponseProvider: TracerouteResponseProvider,
    private val nodeRepository: NodeRepository,
    private val tracerouteSnapshotRepository: TracerouteSnapshotRepository,
    private val nodeRequestActions: NodeRequestActions,
    private val alertManager: AlertManager,
    getNodeDetailsUseCase: GetNodeDetailsUseCase,
    private val fileService: FileService,
    private val uiPrefs: UiPrefs,
) : ViewModel() {
    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ManualViewModelAssistedFactory {
        fun create(destNum: Int): MetricsViewModel
    }

    // Choices made here show at once; the stored copy catches up after its write, so quick taps never read a stale one.
    private val recentChoices = MutableStateFlow<Map<String, Map<String, Boolean>>>(emptyMap())

    /** The user's shown and hidden series on [chart], by series id; see [shownSeries]. */
    fun chartSeriesChoices(chart: MetricsChart): Flow<Map<String, Boolean>> =
        combine(uiPrefs.chartSeriesChoices, recentChoices) { stored, recent ->
            stored[chart.key].orEmpty() + recent[chart.key].orEmpty()
        }
            .distinctUntilChanged()

    fun setChartSeriesChoice(chart: MetricsChart, series: String, shown: Boolean) {
        recentChoices.update { it + (chart.key to (it[chart.key].orEmpty() + (series to shown))) }
        uiPrefs.setChartSeriesChoice(chart.key, series, shown)
    }

    private val nodeIdFromRoute: Int?
        get() = destNum

    private val manualNodeId = MutableStateFlow<Int?>(null)
    private val activeNodeId =
        combine(MutableStateFlow(nodeIdFromRoute), manualNodeId) { fromRoute, manual -> manual ?: fromRoute }

    private val tracerouteOverlayCache = MutableStateFlow<Map<Int, TracerouteOverlay>>(emptyMap())

    // Shared: each collection reads and decodes the node's whole stored history.
    private val nodeDetails: SharedFlow<NodeDetailUiState> =
        activeNodeId
            .flatMapLatest { nodeId ->
                if (nodeId == null) {
                    flowOf(NodeDetailUiState())
                } else {
                    getNodeDetailsUseCase(nodeId, MeshLogRepository.MAX_TELEMETRY_HISTORY)
                }
            }
            .flowOn(dispatchers.default)
            .shareIn(viewModelScope, SharingStarted.WhileSubscribed(), replay = 1)

    val state: StateFlow<MetricsState> =
        nodeDetails.map { it.metricsState }.stateInWhileSubscribed(initialValue = MetricsState.Empty)

    private val environmentState: StateFlow<EnvironmentMetricsState> =
        nodeDetails.map { it.environmentState }.stateInWhileSubscribed(initialValue = EnvironmentMetricsState())

    private val _timeFrame = MutableStateFlow(TimeFrame.TWENTY_FOUR_HOURS)

    /** The active time window for filtering graphed data. */
    val timeFrame: StateFlow<TimeFrame> = _timeFrame

    /** Returns the list of time frames that are actually available based on the oldest data point. */
    val availableTimeFrames: StateFlow<List<TimeFrame>> =
        combine(state, environmentState) { currentState, envState ->
            val stateOldest = currentState.oldestTimestampSeconds()
            val envOldest =
                envState.environmentMetrics.minOfOrNull { it.time.toLong() }?.takeIf { it > 0 } ?: nowSeconds
            val oldest = listOfNotNull(stateOldest, envOldest).minOrNull() ?: nowSeconds
            TimeFrame.entries.filter { it.isAvailable(oldest) }
        }
            .stateInWhileSubscribed(TimeFrame.entries)

    fun setTimeFrame(timeFrame: TimeFrame) {
        _timeFrame.value = timeFrame
    }

    /** Exposes filtered and unit-converted environment metrics for the UI. */
    val filteredEnvironmentMetrics: StateFlow<List<Telemetry>> =
        combine(environmentState, _timeFrame, state) { envState, timeFrame, currentState ->
            val threshold = timeFrame.timeThreshold()
            val data = envState.environmentMetrics.filter { it.time.toLong() >= threshold }
            if (currentState.isFahrenheit) {
                data.map { telemetry ->
                    val em = telemetry.environment_metrics ?: return@map telemetry
                    // Each 1-Wire channel converts independently; an absent channel must stay null rather than
                    // becoming a converted zero.
                    var converted =
                        em.newBuilder()
                            .also { wb ->
                                wb.temperature = em.temperature?.let { UnitConversions.celsiusToFahrenheit(it) }
                                wb.soil_temperature =
                                    em.soil_temperature?.let { UnitConversions.celsiusToFahrenheit(it) }
                            }
                            .build()
                    for (channel in 0 until TELEMETRY_CHANNEL_COUNT) {
                        val celsius = em.oneWireTemperature(channel) ?: continue
                        converted =
                            converted.withOneWireTemperature(channel, UnitConversions.celsiusToFahrenheit(celsius))
                    }
                    telemetry.newBuilder().also { wb -> wb.environment_metrics = converted }.build()
                }
            } else {
                data
            }
        }
            .stateInWhileSubscribed(emptyList())

    /** Exposes graphing data specifically for the filtered environment metrics. */
    val environmentGraphingData: StateFlow<EnvironmentGraphingData> =
        filteredEnvironmentMetrics
            .map { filtered -> EnvironmentMetricsState(filtered).environmentMetricsForGraphing(useFahrenheit = false) }
            .stateInWhileSubscribed(EnvironmentGraphingData(emptyList(), emptyList()))

    /** Exposes filtered and decoded pax metrics for the UI. */
    val filteredPaxMetrics: StateFlow<List<Pair<MeshLog, ProtoPaxcount>>> =
        combine(state, _timeFrame) { currentState, timeFrame ->
            val threshold = timeFrame.timeThreshold()
            currentState.paxMetrics
                .filter { (it.received_date / 1000) >= threshold }
                .mapNotNull { log -> decodePaxFromLog(log)?.let { log to it } }
        }
            .stateInWhileSubscribed(emptyList())

    val lastTraceRouteTime: StateFlow<Long?> = nodeRequestActions.lastTracerouteTime

    val tracerouteNaks: StateFlow<Map<Int, Int>> = nodeRequestActions.tracerouteNaks

    val lastRequestNeighborsTime: StateFlow<Long?> =
        combine(nodeRequestActions.lastRequestNeighborTimes, activeNodeId) { map, id -> id?.let { map[it] } }
            .stateInWhileSubscribed(null)

    fun getUser(nodeNum: Int) = nodeRepository.getUser(nodeNum)

    fun getDisplayName(nodeNum: Int): String = nodeRepository.nodeDBbyNum.value[nodeNum]?.displayName.orEmpty()

    fun isViaMqtt(nodeNum: Int): Boolean = nodeRepository.nodeDBbyNum.value[nodeNum]?.viaMqtt == true

    /** Persists a user-editable label (e.g. "Solar", "Battery") for a power-metrics channel (0-based index). */
    fun setPowerChannelLabel(nodeNum: Int, channelIndex: Int, label: String) =
        safeLaunch(context = dispatchers.io, tag = "setPowerChannelLabel") {
            // Atomic in the DAO: reads current labels from the DB (not stale ViewModel state) so quick successive
            // saves to different channels can't clobber each other.
            nodeRepository.updatePowerChannelLabel(nodeNum, channelIndex, label)
        }

    fun deleteLog(uuid: String) =
        safeLaunch(context = dispatchers.io, tag = "deleteLog") { meshLogRepository.deleteLog(uuid) }

    fun getTracerouteOverlay(requestId: Int): TracerouteOverlay? {
        val cached = tracerouteOverlayCache.value[requestId]
        if (cached != null) return cached

        val overlay =
            tracerouteResponseProvider.tracerouteResponse.value
                ?.takeIf { it.requestId == requestId }
                ?.let { response ->
                    TracerouteOverlay(
                        requestId = response.requestId,
                        forwardRoute = response.forwardRoute,
                        returnRoute = response.returnRoute,
                    )
                }
                ?.takeIf { it.hasRoutes }

        if (overlay != null) {
            tracerouteOverlayCache.update { it + (requestId to overlay) }
        }

        return overlay
    }

    fun tracerouteSnapshotPositions(logUuid: String) = tracerouteSnapshotRepository.getSnapshotPositions(logUuid)

    fun clearTracerouteResponse() = tracerouteResponseProvider.clearTracerouteResponse()

    fun positionedNodeNums(): Set<Int> =
        nodeRepository.nodeDBbyNum.value.values.filter { it.validPosition != null }.numSet()

    private fun List<Node>.numSet(): Set<Int> = map { it.num }.toSet()

    init {
        safeLaunch(tag = "tracerouteCollector") {
            tracerouteResponseProvider.tracerouteResponse.filterNotNull().collect { response ->
                val overlay =
                    TracerouteOverlay(
                        requestId = response.requestId,
                        forwardRoute = response.forwardRoute,
                        returnRoute = response.returnRoute,
                    )
                if (overlay.hasRoutes) {
                    tracerouteOverlayCache.update { it + (response.requestId to overlay) }
                }
            }
        }
        Logger.d { "MetricsViewModel created" }
    }

    fun clearPosition() = safeLaunch(context = dispatchers.io, tag = "clearPosition") {
        (manualNodeId.value ?: nodeIdFromRoute)?.let {
            meshLogRepository.deleteLogs(it, PortNum.POSITION_APP.value)
        }
    }

    fun clearLocalStats() = safeLaunch(context = dispatchers.io, tag = "clearLocalStats") {
        (manualNodeId.value ?: nodeIdFromRoute)?.let { meshLogRepository.deleteLocalStatsLogs(it) }
    }

    fun deleteTelemetry(telemetry: Telemetry) = safeLaunch(context = dispatchers.io, tag = "deleteTelemetry") {
        (manualNodeId.value ?: nodeIdFromRoute)?.let { meshLogRepository.deleteTelemetryLog(it, telemetry) }
    }

    fun requestPosition(channelIndex: Int? = null) {
        (manualNodeId.value ?: nodeIdFromRoute)?.let {
            safeLaunch(tag = "requestPosition") {
                nodeRequestActions.requestPosition(
                    it,
                    state.value.node?.effectiveLongName.orEmpty(),
                    channelIndex = channelIndex,
                )
            }
        }
    }

    fun requestTelemetry(type: TelemetryType) {
        (manualNodeId.value ?: nodeIdFromRoute)?.let {
            safeLaunch(tag = "requestTelemetry") {
                nodeRequestActions.requestTelemetry(it, state.value.node?.effectiveLongName.orEmpty(), type)
            }
        }
    }

    fun requestTraceroute(channelIndex: Int? = null) {
        (manualNodeId.value ?: nodeIdFromRoute)?.let {
            safeLaunch(tag = "requestTraceroute") {
                nodeRequestActions.requestTraceroute(
                    it,
                    state.value.node?.effectiveLongName.orEmpty(),
                    channelIndex = channelIndex,
                )
            }
        }
    }

    fun requestNeighborInfo() {
        (manualNodeId.value ?: nodeIdFromRoute)?.let {
            safeLaunch(tag = "requestNeighborInfo") {
                nodeRequestActions.requestNeighborInfo(it, state.value.node?.effectiveLongName.orEmpty())
            }
        }
    }

    fun showLogDetail(titleRes: StringResource, annotatedMessage: AnnotatedString) {
        alertManager.showAlert(
            titleRes = titleRes,
            composableMessage = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SelectionContainer { Text(text = annotatedMessage) }
                }
            },
        )
    }

    fun showTracerouteDetail(
        annotatedMessage: AnnotatedString,
        requestId: Int,
        responseLogUuid: String,
        overlay: TracerouteOverlay?,
        onViewOnMap: (Int, String) -> Unit,
    ) {
        safeLaunch(tag = "showTracerouteDetail") {
            val snapshotPositions = tracerouteSnapshotRepository.getSnapshotPositions(responseLogUuid).first()
            alertManager.showAlert(
                titleRes = Res.string.traceroute,
                composableMessage = {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        SelectionContainer { Text(text = annotatedMessage) }
                    }
                },
                confirmTextRes = Res.string.view_on_map,
                onConfirm = {
                    val positionedNodeNums =
                        if (snapshotPositions.isNotEmpty()) {
                            snapshotPositions.keys
                        } else {
                            positionedNodeNums()
                        }
                    val availability =
                        evaluateTracerouteMapAvailability(
                            forwardRoute = overlay?.forwardRoute.orEmpty(),
                            returnRoute = overlay?.returnRoute.orEmpty(),
                            positionedNodeNums = positionedNodeNums,
                        )
                    val errorRes = availability.toMessageRes()
                    if (errorRes != null) {
                        // Post the error alert after the current alert is dismissed to avoid
                        // the wrapping dismissAlert() in AlertManager immediately clearing it.
                        safeLaunch(tag = "tracerouteError") {
                            alertManager.showAlert(titleRes = Res.string.traceroute, messageRes = errorRes)
                        }
                    } else {
                        onViewOnMap(requestId, responseLogUuid)
                    }
                },
                dismissTextRes = Res.string.okay,
            )
        }
    }

    fun setNodeId(id: Int) {
        if (manualNodeId.value != id) {
            manualNodeId.value = id
        }
    }

    override fun onCleared() {
        super.onCleared()
        Logger.d { "MetricsViewModel cleared" }
    }

    // region --- CSV Export ---

    /**
     * Shared CSV export helper. Writes [header] then iterates [rows], converting each item to a CSV line via
     * [rowMapper]. The mapper returns only the data columns; date and time columns are prepended automatically from the
     * epoch-seconds timestamp extracted by [epochSeconds].
     */
    private fun <T> exportCsv(
        uri: CommonUri,
        header: String,
        rows: List<T>,
        epochSeconds: (T) -> Long,
        rowMapper: (T) -> String,
    ) {
        export(uri, tag = "exportCsv") { sink ->
            sink.writeUtf8(header)
            rows.forEach { item ->
                val dt =
                    Instant.fromEpochSeconds(epochSeconds(item))
                        .toLocalDateTime(TimeZoneContext.System.currentTimeZone())
                sink.writeUtf8("${csvRow(dt.date, dt.time)},${rowMapper(item)}\n")
            }
        }
    }

    private fun export(uri: CommonUri, tag: String, write: suspend (BufferedSink) -> Unit) {
        safeLaunch(context = dispatchers.io, tag = tag) {
            if (!fileService.write(uri, write)) {
                alertManager.showAlert(
                    titleRes = Res.string.metrics_export_failed,
                    messageRes = Res.string.metrics_export_failed_detail,
                )
            }
        }
    }

    fun savePositionCSV(uri: CommonUri, data: List<org.meshtastic.proto.Position>) {
        exportCsv(
            uri = uri,
            header = "\"date\",\"time\",\"latitude\",\"longitude\",\"altitude\",\"satsInView\",\"speed\",\"heading\"\n",
            rows = data,
            epochSeconds = { it.time.toLong() },
            rowMapper = ::positionCsvRow,
        )
    }

    fun savePositionGpx(uri: CommonUri, data: List<org.meshtastic.proto.Position>, trackName: String) {
        export(uri, tag = "exportGpx") { sink -> sink.writeUtf8(buildGpx(data, trackName)) }
    }

    fun saveLocalStatsCSV(uri: CommonUri, data: List<Telemetry>) {
        exportCsv(
            uri = uri,
            header =
            "\"date\",\"time\",\"noise_floor_dbm\",\"uptime_seconds\",\"channel_utilization\",\"air_util_tx\"," +
                "\"packets_tx\",\"packets_rx\",\"bad_rx\",\"rx_dupe\",\"tx_relay\",\"tx_relay_canceled\"," +
                "\"online_nodes\",\"total_nodes\"\n",
            rows = data.filter { it.local_stats != null },
            epochSeconds = { it.time.toLong() },
        ) { telemetry ->
            val stats = telemetry.local_stats
            csvRow(
                stats?.noiseFloorOrNull,
                stats?.uptime_seconds,
                stats?.channel_utilization,
                stats?.air_util_tx,
                stats?.num_packets_tx,
                stats?.num_packets_rx,
                stats?.num_packets_rx_bad,
                stats?.num_rx_dupe,
                stats?.num_tx_relay,
                stats?.num_tx_relay_canceled,
                stats?.num_online_nodes,
                stats?.num_total_nodes,
            )
        }
    }

    fun saveDeviceMetricsCSV(uri: CommonUri, data: List<Telemetry>) {
        exportCsv(
            uri = uri,
            header =
            "\"date\",\"time\",\"batteryLevel\",\"voltage\",\"channelUtilization\"," +
                "\"airUtilTx\",\"uptimeSeconds\"\n",
            rows = data,
            epochSeconds = { it.time.toLong() },
        ) { t ->
            val dm = t.device_metrics
            csvRow(dm?.battery_level, dm?.voltage, dm?.channel_utilization, dm?.air_util_tx, dm?.uptime_seconds)
        }
    }

    fun saveEnvironmentMetricsCSV(uri: CommonUri, data: List<Telemetry>) {
        val oneWireHeaders = (1..TELEMETRY_CHANNEL_COUNT).joinToString(",") { "\"oneWireTemp$it\"" }
        val adcHeaders = (1..TELEMETRY_CHANNEL_COUNT).joinToString(",") { "\"adcVoltage$it\"" }
        exportCsv(
            uri = uri,
            header =
            "\"date\",\"time\",\"temperature\",\"relativeHumidity\",\"barometricPressure\"," +
                "\"gasResistance\",\"iaq\",\"windSpeed\",\"windDirection\",\"soilTemperature\"," +
                "\"soilMoisture\",$oneWireHeaders,$adcHeaders," +
                "\"lightningStrikeCount1h\",\"lightningDistanceKm\",\"lux\",\"uvLux\",\"radiation\"," +
                "\"voltage\",\"current\",\"windGust\",\"windLull\",\"rainfall1h\",\"rainfall24h\"\n",
            rows = data,
            epochSeconds = { it.time.toLong() },
        ) { t ->
            val em = t.environment_metrics
            // An absent reading exports as an empty field, keeping it distinguishable from a measured 0. The log
            // repository marks most absent readings with NaN or Int.MIN_VALUE.
            val oneWireValues =
                (0 until TELEMETRY_CHANNEL_COUNT).map { i -> em?.oneWireTemperature(i).unlessSentinel() }
            val adcValues = (0 until TELEMETRY_CHANNEL_COUNT).map { i -> em?.adcVoltage(i).unlessSentinel() }
            csvRow(
                em?.temperature.unlessSentinel(),
                em?.relative_humidity.unlessSentinel(),
                em?.barometric_pressure.unlessSentinel(),
                em?.gas_resistance.unlessSentinel(),
                em?.iaq.unlessSentinel(),
                em?.wind_speed.unlessSentinel(),
                em?.wind_direction,
                em?.soil_temperature.unlessSentinel(),
                em?.soil_moisture.unlessSentinel(),
                *oneWireValues.toTypedArray(),
                *adcValues.toTypedArray(),
                em?.lightning_strike_count_1h,
                em?.lightning_distance_km,
                em?.lux.unlessSentinel(),
                em?.uv_lux.unlessSentinel(),
                em?.radiation.unlessSentinel(),
                em?.voltage.unlessSentinel(),
                em?.current.unlessSentinel(),
                em?.wind_gust.unlessSentinel(),
                em?.wind_lull.unlessSentinel(),
                em?.rainfall_1h.unlessSentinel(),
                em?.rainfall_24h.unlessSentinel(),
            )
        }
    }

    fun saveSignalMetricsCSV(uri: CommonUri, data: List<MeshPacket>) {
        exportCsv(
            uri = uri,
            header = "\"date\",\"time\",\"rssi\",\"snr\"\n",
            rows = data,
            epochSeconds = { (it.rxTimeOrNull() ?: 0).toLong() },
        ) { p ->
            // An absent rssi or snr exports as an empty field, matching the other optional metrics above. An empty
            // field and "0" must stay distinguishable: 0 dB is a real reading.
            csvRow(p.rx_rssi, p.snrOrNull())
        }
    }

    fun savePowerMetricsCSV(uri: CommonUri, data: List<Telemetry>) {
        val channelHeaders =
            PowerChannel.entries.joinToString(",") { channel ->
                val number = channel.ordinal + 1
                "\"ch${number}Voltage\",\"ch${number}Current\""
            }
        exportCsv(
            uri = uri,
            header = "\"date\",\"time\",$channelHeaders\n",
            rows = data,
            epochSeconds = { it.time.toLong() },
        ) { t ->
            val pm = t.power_metrics
            val values = PowerChannel.entries.flatMap { listOf(pm?.let(it::voltage), pm?.let(it::current)) }
            csvRow(*values.toTypedArray())
        }
    }

    fun saveHostMetricsCSV(uri: CommonUri, data: List<Telemetry>) {
        exportCsv(
            uri = uri,
            header =
            "\"date\",\"time\",\"load1\",\"load5\",\"load15\",\"freeMemoryBytes\"," +
                "\"diskFree1Bytes\",\"diskFree2Bytes\",\"diskFree3Bytes\",\"uptimeSeconds\"\n",
            rows = data,
            epochSeconds = { it.time.toLong() },
        ) { t ->
            val hm = t.host_metrics
            csvRow(
                hm?.load1?.div(HOST_LOAD_SCALE),
                hm?.load5?.div(HOST_LOAD_SCALE),
                hm?.load15?.div(HOST_LOAD_SCALE),
                hm?.freemem_bytes,
                hm?.diskfree1_bytes,
                hm?.diskfree2_bytes,
                hm?.diskfree3_bytes,
                hm?.uptime_seconds,
            )
        }
    }

    fun savePaxMetricsCSV(uri: CommonUri, data: List<Pair<MeshLog, ProtoPaxcount>>) {
        exportCsv(
            uri = uri,
            header = "\"date\",\"time\",\"total\",\"ble\",\"wifi\",\"uptimeSeconds\"\n",
            rows = data,
            epochSeconds = { (log, _) -> log.received_date / MS_PER_SEC },
        ) { (_, pax) ->
            csvRow(pax.ble + pax.wifi, pax.ble, pax.wifi, pax.uptime)
        }
    }

    internal fun saveNeighborInfoCSV(uri: CommonUri, data: List<NeighborInfoChartPoint>) {
        exportCsv(
            uri = uri,
            header = "\"date\",\"time\",\"neighborCount\",\"meanSnr\"\n",
            rows = data,
            epochSeconds = { it.timeSeconds.toLong() },
        ) { point ->
            csvRow(point.neighborCount, point.meanSnr)
        }
    }

    internal fun saveTracerouteCSV(uri: CommonUri, data: List<TraceroutePoint>) {
        exportCsv(
            uri = uri,
            header = "\"date\",\"time\",\"kind\",\"forwardHops\",\"returnHops\",\"roundTripSeconds\"\n",
            rows = data,
            epochSeconds = { it.timeSeconds.toLong() },
        ) { point ->
            csvRow(point.kind.name.lowercase(), point.forwardHops, point.returnHops, point.roundTripSeconds)
        }
    }

    /**
     * Exports the air quality log. [data] carries the derived NowCast AQI alongside each reading (the telemetry proto
     * has no AQI field), so the export matches what the graph and table show rather than dropping the derived column.
     */
    @Suppress("CyclomaticComplexMethod")
    internal fun saveAirQualityMetricsCSV(uri: CommonUri, data: List<AirQualitySample>) {
        exportCsv(
            uri = uri,
            header =
            "\"date\",\"time\",\"aqi\",\"pm10_standard\",\"pm25_standard\",\"pm100_standard\"," +
                "\"pm10_environmental\",\"pm25_environmental\",\"pm100_environmental\"," +
                "\"particles_03um\",\"particles_05um\",\"particles_10um\"," +
                "\"particles_25um\",\"particles_50um\",\"particles_100um\"," +
                "\"co2\",\"co2_temperature\",\"co2_humidity\"," +
                "\"form_formaldehyde\",\"form_humidity\",\"form_temperature\"," +
                "\"pm40_standard\",\"particles_40um\"," +
                "\"pm_temperature\",\"pm_humidity\",\"pm_voc_idx\",\"pm_nox_idx\"," +
                "\"particles_tps\",\"pm_status_flags\"\n",
            rows = data,
            epochSeconds = { it.telemetry.time.toLong() },
        ) { sample ->
            // Present-and-zero is a real reading and must be exported (matching the chart/card); only a genuinely
            // absent field (null) renders as an empty cell. No zero-suppression guards here.
            val aq = sample.telemetry.air_quality_metrics
            csvRow(
                sample.aqi,
                aq?.pm10_standard,
                aq?.pm25_standard,
                aq?.pm100_standard,
                aq?.pm10_environmental,
                aq?.pm25_environmental,
                aq?.pm100_environmental,
                aq?.particles_03um,
                aq?.particles_05um,
                aq?.particles_10um,
                aq?.particles_25um,
                aq?.particles_50um,
                aq?.particles_100um,
                aq?.co2,
                aq?.co2_temperature,
                aq?.co2_humidity,
                aq?.form_formaldehyde,
                aq?.form_humidity,
                aq?.form_temperature,
                aq?.pm40_standard,
                aq?.particles_40um,
                aq?.pm_temperature,
                aq?.pm_humidity,
                aq?.pm_voc_idx,
                aq?.pm_nox_idx,
                aq?.particles_tps,
                aq?.pm_status_flags,
            )
        }
    }

    // endregion

    @Suppress("MagicNumber", "CyclomaticComplexMethod", "ReturnCount")
    fun decodePaxFromLog(log: MeshLog): ProtoPaxcount? {
        try {
            val packet = log.fromRadio.packet
            val decoded = packet?.decoded
            if (packet != null && decoded != null && decoded.portnum == PortNum.PAXCOUNTER_APP) {
                if (decoded.want_response == true) return null
                val pax = ProtoPaxcount.ADAPTER.decode(decoded.payload)
                if (pax.ble != 0 || pax.wifi != 0 || pax.uptime != 0) return pax
            }
        } catch (e: Exception) {
            Logger.e(e) { "Failed to parse Paxcount from binary data" }
        }
        try {
            val base64 = log.raw_message.trim()
            if (base64.matches(Regex("^[A-Za-z0-9+/=\\r\\n]+$"))) {
                val bytes = decodeBase64(base64)
                return ProtoPaxcount.ADAPTER.decode(bytes)
            } else if (base64.matches(Regex("^[0-9a-fA-F]+$")) && base64.length % 2 == 0) {
                val bytes = base64.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                return ProtoPaxcount.ADAPTER.decode(bytes)
            }
        } catch (e: Exception) {
            Logger.e(e) { "Failed to parse Paxcount from decoded data" }
        }
        return null
    }

    protected fun decodeBase64(base64: String): ByteArray = base64.decodeBase64()?.toByteArray() ?: ByteArray(0)
}

/**
 * One position-log CSV row after the date and time columns. A field the position did not report is an empty cell, not
 * `null` or 0. A CSV column is parsed, not read, so numbers are formatted invariantly.
 */
internal fun positionCsvRow(pos: org.meshtastic.proto.Position): String {
    val lat = pos.latitude_i?.let { it * GeoConstants.DEG_D }?.toString().orEmpty()
    val lon = pos.longitude_i?.let { it * GeoConstants.DEG_D }?.toString().orEmpty()
    val altitude = pos.altitude?.toString().orEmpty()
    val speed = pos.ground_speed?.toString().orEmpty()
    val heading =
        pos.ground_track?.let { NumberFormatter.formatInvariant(it * GeoConstants.HEADING_DEG, HEADING_DECIMALS) }
    return csvRow(lat, lon, altitude, pos.sats_in_view, speed, heading)
}

/** The exported file leaves the device, so it carries the broadcast name, never the local display name. */
internal fun gpxTrackName(node: Node?): String = node?.user?.long_name.orEmpty()

/**
 * Coordinates are formatted invariantly: GPX is XML another program parses, and a comma decimal makes
 * `lat="52,5200000"` — a file no importer accepts. Internal so a test can pin a comma locale and prove it.
 */
internal fun buildGpx(positions: List<org.meshtastic.proto.Position>, trackName: String): String {
    val trkpts = buildString {
        // Track points are joined in file order, so oldest first, as the track map draws them.
        for (pos in positions.sortedBy { it.time }) {
            val (latI, lonI) = pos.fixOrNull() ?: continue
            val lat = NumberFormatter.formatInvariant(latI * GeoConstants.DEG_D, COORDINATE_DECIMALS)
            val lon = NumberFormatter.formatInvariant(lonI * GeoConstants.DEG_D, COORDINATE_DECIMALS)
            append("    <trkpt lat=\"$lat\" lon=\"$lon\">")
            pos.altitude?.let { append("<ele>$it</ele>") }
            if (pos.time > 0) append("<time>${Instant.fromEpochSeconds(pos.time.toLong())}</time>")
            append("</trkpt>\n")
        }
    }
    val name = trackName.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    return """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="Meshtastic" xmlns="http://www.topografix.com/GPX/1/1">
  <trk>
    <name>$name</name>
    <trkseg>
$trkpts    </trkseg>
  </trk>
</gpx>"""
}

/** GPX stores coordinates to 7 decimals, roughly a centimetre. */
private const val COORDINATE_DECIMALS = 7

private const val HEADING_DECIMALS = 2

/** Host loads arrive in 1/100ths. */
private const val HOST_LOAD_SCALE = 100.0

private fun Float?.unlessSentinel(): Float? = this?.takeIf { !it.isNaN() }

private fun Int?.unlessSentinel(): Int? = this?.takeIf { it != Int.MIN_VALUE }
