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

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.util.DateFormatter
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.common.util.nowInstant
import org.meshtastic.core.domain.usecase.settings.SetMeshLogSettingsUseCase
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.getTracerouteResponse
import org.meshtastic.core.model.util.decodeOrNull
import org.meshtastic.core.model.util.isNodeDbReplay
import org.meshtastic.core.model.util.toReadableString
import org.meshtastic.core.repository.MeshLogPrefs
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.debug_clear
import org.meshtastic.core.resources.debug_clear_logs_confirm
import org.meshtastic.core.resources.log_retention_days
import org.meshtastic.core.resources.log_retention_off_confirm
import org.meshtastic.core.ui.util.AlertManager
import org.meshtastic.core.ui.viewmodel.safeLaunch
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.NeighborInfo
import org.meshtastic.proto.Paxcount
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import org.meshtastic.proto.StoreAndForward
import org.meshtastic.proto.StoreForwardPlusPlus
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.User
import org.meshtastic.proto.Waypoint

enum class FilterMode {
    AND,
    OR,
}

// --- Search and Filter Managers ---
class LogSearchManager {
    data class SearchMatch(val logIndex: Int, val start: Int, val end: Int, val field: String)

    data class SearchState(
        val searchText: String = "",
        val currentMatchIndex: Int = -1,
        val allMatches: List<SearchMatch> = emptyList(),
        val hasMatches: Boolean = false,
    )

    private val _searchText = MutableStateFlow("")
    val searchText = _searchText.asStateFlow()

    private val _currentMatchIndex = MutableStateFlow(-1)
    val currentMatchIndex = _currentMatchIndex.asStateFlow()

    private val _searchState = MutableStateFlow(SearchState())
    val searchState = _searchState.asStateFlow()

    fun setSearchText(text: String) {
        // An unchanged query never re-emits through the StateFlow, so clearing here would hide its matches for good.
        if (text == _searchText.value) return
        _searchText.value = text
        _currentMatchIndex.value = -1
        // The field reads its text from here; matches follow once the off-main search finishes.
        _searchState.value = SearchState(searchText = text)
    }

    fun goToNextMatch() {
        val matches = _searchState.value.allMatches
        if (matches.isNotEmpty()) {
            val nextIndex = if (_currentMatchIndex.value < matches.lastIndex) _currentMatchIndex.value + 1 else 0
            _currentMatchIndex.value = nextIndex
            _searchState.value = _searchState.value.copy(currentMatchIndex = nextIndex)
        }
    }

    fun goToPreviousMatch() {
        val matches = _searchState.value.allMatches
        if (matches.isNotEmpty()) {
            val prevIndex = if (_currentMatchIndex.value > 0) _currentMatchIndex.value - 1 else matches.lastIndex
            _currentMatchIndex.value = prevIndex
            _searchState.value = _searchState.value.copy(currentMatchIndex = prevIndex)
        }
    }

    fun clearSearch() {
        setSearchText("")
    }

    fun applyMatches(searchText: String, matches: List<SearchMatch>) {
        if (searchText != _searchText.value) return
        val hasMatches = matches.isNotEmpty()
        _searchState.value =
            _searchState.value.copy(
                searchText = searchText,
                allMatches = matches,
                hasMatches = hasMatches,
                currentMatchIndex = if (hasMatches) _currentMatchIndex.value.coerceIn(0, matches.lastIndex) else -1,
            )
    }

    fun findSearchMatches(searchText: String, filteredLogs: List<DebugViewModel.UiMeshLog>): List<SearchMatch> {
        if (searchText.isEmpty()) {
            return emptyList()
        }
        return filteredLogs
            .flatMapIndexed { logIndex, log ->
                searchText.split(" ").flatMap { term ->
                    val escapedTerm = Regex.escape(term)
                    val regex = escapedTerm.toRegex(RegexOption.IGNORE_CASE)
                    val messageMatches =
                        regex.findAll(log.logMessage).map {
                            SearchMatch(logIndex, it.range.first, it.range.last, "message")
                        }
                    val typeMatches =
                        regex.findAll(log.messageType).map {
                            SearchMatch(logIndex, it.range.first, it.range.last, "type")
                        }
                    val dateMatches =
                        regex.findAll(log.formattedReceivedDate).map {
                            SearchMatch(logIndex, it.range.first, it.range.last, "date")
                        }
                    val decodedPayloadMatches =
                        log.decodedPayload?.let {
                            regex.findAll(it).map {
                                SearchMatch(logIndex, it.range.first, it.range.last, "decodedPayload")
                            }
                        } ?: emptySequence()
                    messageMatches + typeMatches + dateMatches + decodedPayloadMatches
                }
            }
            .sortedBy { it.start }
    }
}

class LogFilterManager {
    private val _filterTexts = MutableStateFlow<List<String>>(emptyList())
    val filterTexts = _filterTexts.asStateFlow()

    private val _filteredLogs = MutableStateFlow<List<DebugViewModel.UiMeshLog>>(emptyList())
    val filteredLogs = _filteredLogs.asStateFlow()

    fun setFilterTexts(filters: List<String>) {
        _filterTexts.value = filters
    }

    fun updateFilteredLogs(logs: List<DebugViewModel.UiMeshLog>) {
        _filteredLogs.value = logs
    }

    fun filterLogs(
        logs: List<DebugViewModel.UiMeshLog>,
        filterTexts: List<String>,
        filterMode: FilterMode,
    ): List<DebugViewModel.UiMeshLog> {
        if (filterTexts.isEmpty()) return logs
        return logs.filter { logItem ->
            when (filterMode) {
                FilterMode.OR ->
                    filterTexts.any { filter ->
                        logItem.logMessage.contains(filter, ignoreCase = true) ||
                            logItem.messageType.contains(filter, ignoreCase = true) ||
                            logItem.formattedReceivedDate.contains(filter, ignoreCase = true) ||
                            (logItem.decodedPayload?.contains(filter, ignoreCase = true) == true)
                    }

                FilterMode.AND ->
                    filterTexts.all { filter ->
                        logItem.logMessage.contains(filter, ignoreCase = true) ||
                            logItem.messageType.contains(filter, ignoreCase = true) ||
                            logItem.formattedReceivedDate.contains(filter, ignoreCase = true) ||
                            (logItem.decodedPayload?.contains(filter, ignoreCase = true) == true)
                    }
            }
        }
    }
}

/**
 * Throttle for the expensive mesh-log decode pipeline (see [DebugViewModel.meshLog]). Chosen to stay well under human
 * perception for a debug log view while bounding decode frequency during a packet flood; not a correctness requirement,
 * just a GC-thrash guard.
 */
private const val LOG_DECODE_DEBOUNCE_MS = 200L

@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
@Suppress("TooManyFunctions")
class DebugViewModel(
    private val meshLogRepository: MeshLogRepository,
    private val nodeRepository: NodeRepository,
    meshLogPrefs: MeshLogPrefs,
    private val setMeshLogSettingsUseCase: SetMeshLogSettingsUseCase,
    private val alertManager: AlertManager,
    private val dispatchers: org.meshtastic.core.di.CoroutineDispatchers,
) : ViewModel() {

    @OptIn(FlowPreview::class)
    val meshLog: StateFlow<ImmutableList<UiMeshLog>> =
        meshLogRepository
            .getAllLogs()
            // Room re-emits this Flow on every insert into the mesh_log table. Under a packet
            // flood (hostile mesh traffic, a runaway sender, etc.) that can fire many times a
            // second; without throttling, mapLatest keeps restarting a full re-decode of up to
            // DEFAULT_MAX_LOGS (5000) rows -- including proto toString() + node-DB lookups --
            // faster than it can complete, thrashing the GC instead of making progress.
            // Debouncing caps the decode rate independent of the insert rate.
            .debounce(LOG_DECODE_DEBOUNCE_MS)
            .mapLatest { logs -> withContext(dispatchers.default) { toUiState(logs) } }
            .stateInWhileSubscribed(initialValue = persistentListOf())

    private val _retentionDays = MutableStateFlow(meshLogPrefs.retentionDays.value)
    val retentionDays: StateFlow<Int> = _retentionDays.asStateFlow()

    private val _loggingEnabled = MutableStateFlow(meshLogPrefs.loggingEnabled.value)
    val loggingEnabled: StateFlow<Boolean> = _loggingEnabled.asStateFlow()

    // --- Managers ---
    val searchManager = LogSearchManager()
    val filterManager = LogFilterManager()

    val searchText
        get() = searchManager.searchText

    val currentMatchIndex
        get() = searchManager.currentMatchIndex

    val searchState
        get() = searchManager.searchState

    val filterTexts
        get() = filterManager.filterTexts

    val filteredLogs
        get() = filterManager.filteredLogs

    private val _selectedLogId = MutableStateFlow<String?>(null)
    val selectedLogId = _selectedLogId.asStateFlow()

    fun updateFilteredLogs(logs: List<UiMeshLog>) {
        filterManager.updateFilteredLogs(logs)
    }

    /** Keeps logs for [days], turning logging back on when it was off. */
    fun setRetentionDays(days: Int) {
        setMeshLogSettingsUseCase.setRetentionDays(days)
        _retentionDays.value = days.coerceIn(MeshLogPrefs.MIN_RETENTION_DAYS, MeshLogPrefs.MAX_RETENTION_DAYS)
        _loggingEnabled.value = true
    }

    /** Asks before turning logging off, because that deletes the stored log. */
    fun requestLoggingOff() {
        if (!_loggingEnabled.value) return
        alertManager.showAlert(
            titleRes = Res.string.log_retention_days,
            messageRes = Res.string.log_retention_off_confirm,
            onConfirm = {
                setMeshLogSettingsUseCase.turnLoggingOff()
                _loggingEnabled.value = false
            },
        )
    }

    /** Every stored log, newest first, read and rendered a page at a time so the export never holds them all. */
    fun logsForExport(): Flow<UiMeshLog> = flow {
        val toUi = uiMeshLogMapper()
        emitAll(meshLogRepository.readAllLogsNewestFirst().map(toUi))
    }
        .flowOn(ioDispatcher)

    init {
        Logger.d { "DebugViewModel created" }
        safeLaunch(tag = "searchMatchUpdater") {
            // Regex over up to DEFAULT_MAX_LOGS rows per keystroke; on main it ANRs.
            combine(searchManager.searchText, filterManager.filteredLogs, ::Pair)
                .mapLatest { (searchText, logs) ->
                    searchText to withContext(dispatchers.default) { searchManager.findSearchMatches(searchText, logs) }
                }
                .collect { (searchText, matches) -> searchManager.applyMatches(searchText, matches) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        Logger.d { "DebugViewModel cleared" }
    }

    private fun toUiState(databaseLogs: List<MeshLog>): ImmutableList<UiMeshLog> =
        databaseLogs.map(uiMeshLogMapper()).toImmutableList()

    private fun uiMeshLogMapper(): (MeshLog) -> UiMeshLog {
        // Snapshot the node DB once per decode pass, not once per row. With up to
        // DEFAULT_MAX_LOGS (5000) rows and meshes that can carry hundreds/thousands of nodes
        // (see push_fake_nodedb), re-materializing `nodeDBbyNum.values.toList()` inside the
        // per-row loop was an O(rows * nodes) hotspot that compounded the flood-induced
        // re-decode thrash described above.
        val nodeList = nodeRepository.nodeDBbyNum.value.values.toList()
        val myNodeNum = nodeRepository.myNodeInfo.value?.myNodeNum
        return {
            UiMeshLog(
                uuid = it.uuid,
                messageType = it.message_type,
                formattedReceivedDate = DateFormatter.formatDateTime(it.received_date),
                logMessage = annotateMeshLogMessage(it, nodeList, myNodeNum),
                decodedPayload = decodePayloadFromMeshLog(it),
                link = it.session?.link,
                formattedConnectedDate = it.session?.let { session -> DateFormatter.formatDateTime(session.startedAt) },
                // Only a packet the radio delivered has a sequence; older entries do not say which they were.
                isReplay = it.sequence != null && it.meshPacket?.isNodeDbReplay() == true,
            )
        }
    }

    /** Transform the input [MeshLog] by enhancing the raw message with annotations. */
    private fun annotateMeshLogMessage(meshLog: MeshLog, nodeList: List<Node>, myNodeNum: Int?): String =
        when (meshLog.message_type) {
            "LogRecord" -> meshLog.fromRadio.log_record.toString().replace("\\n\"", "\"")

            "Packet" ->
                meshLog.meshPacket?.let { packet -> annotatePacketLog(packet, nodeList, myNodeNum) }
                    ?: meshLog.raw_message

            "NodeInfo" ->
                meshLog.nodeInfo?.let { nodeInfo -> annotateRawMessage(meshLog.raw_message, nodeInfo.num) }
                    ?: meshLog.raw_message

            "MyNodeInfo" ->
                meshLog.myNodeInfo?.let { nodeInfo -> annotateRawMessage(meshLog.raw_message, nodeInfo.my_node_num) }
                    ?: meshLog.raw_message

            else -> meshLog.raw_message
        }

    private fun annotatePacketLog(packet: MeshPacket, nodeList: List<Node>, myNodeNum: Int?): String {
        val decoded = packet.decoded
        val basePacket = packet.newBuilder().also { wb -> wb.decoded = null }.build()
        val baseText = basePacket.toString().trimEnd()
        var result =
            if (decoded != null) {
                val decodedText = decoded.toString().trimEnd().prependIndent("  ")
                "$baseText\ndecoded {\n$decodedText\n}"
            } else {
                baseText
            }

        val relayNode = packet.relay_node
        var relayNodeAnnotation: String? = null
        val placeholder = "___RELAY_NODE___"

        if (relayNode != 0) {
            Node.getRelayNode(relayNode, nodeList, myNodeNum)?.let { node ->
                val relayId = node.user.id
                val relayName = node.user.long_name
                // Wire's toString prints `relay_node=245`; rows stored before the Wire
                // migration carry protobuf-java's `relay_node: 245`. Match both.
                val regex = Regex("""\brelay_node[=:] ?${relayNode.toUInt()}\b""")
                if (regex.containsMatchIn(result)) {
                    relayNodeAnnotation = "relay_node=$relayName ($relayId)"
                    result = regex.replace(result, placeholder)
                }
            }
        }

        result = annotateRawMessage(result, packet.from, packet.to)

        if (relayNodeAnnotation != null) {
            result = result.replace(placeholder, relayNodeAnnotation)
        } else {
            // Not annotated with name, so use hex.
            result = annotateRawMessage(result, relayNode)
        }

        return result
    }

    /** Annotate the raw message string with the node IDs provided, in hex, if they are present. */
    private fun annotateRawMessage(rawMessage: String, vararg nodeIds: Int): String {
        val msg = StringBuilder(rawMessage)
        var mutated = false
        nodeIds.toSet().forEach { nodeId -> mutated = mutated or msg.annotateNodeId(nodeId) }
        return if (mutated) {
            msg.toString()
        } else {
            rawMessage
        }
    }

    /** Look for a single node ID integer in the string and annotate it with the hex equivalent if found. */
    private fun StringBuilder.annotateNodeId(nodeId: Int): Boolean {
        // Wire's toString prints int fields SIGNED and `=`-delimited (`from=-1897181963,`),
        // which is what users see since the Wire migration (#6520). Rows stored before it
        // carry protobuf-java's text format: unsigned, colon-separated, whitespace-bounded
        // (`from: 2397785333`). Match either representation at a value position.
        val signed = Regex.escape(nodeId.toString())
        val unsigned = Regex.escape(nodeId.toUInt().toString())
        val regex = Regex("""(?<=[=\s]|^)($signed|$unsigned)(?=[,}\s]|$)""")
        if (!regex.containsMatchIn(this)) return false
        regex.findAll(this).toList().asReversed().forEach {
            val idx = it.range.last + 1
            insert(idx, " (${NodeAddress.numToDefaultId(nodeId)})")
        }
        return true
    }

    fun requestDeleteAllLogs() {
        alertManager.showAlert(
            titleRes = Res.string.debug_clear,
            messageRes = Res.string.debug_clear_logs_confirm,
            onConfirm = setMeshLogSettingsUseCase::clearLogs,
        )
    }

    @Immutable
    data class UiMeshLog(
        val uuid: String,
        val messageType: String,
        val formattedReceivedDate: String,
        val logMessage: String,
        val decodedPayload: String? = null,
        /** How the radio that delivered or sent this entry was connected, or null when the entry does not say. */
        val link: InterfaceId? = null,
        /** When that connection started. */
        val formattedConnectedDate: String? = null,
        /** The radio heard this packet before the app connected and passed it on from its node database. */
        val isReplay: Boolean = false,
    )

    val presetFilters: List<String>
        get() = buildList {
            // Our address if available
            nodeRepository.myNodeInfo.value?.myNodeNum?.let { add(NodeAddress.numToDefaultId(it)) }
            // broadcast
            add("!ffffffff")
            // decoded
            add("decoded")
            // today (locale-dependent short date format)
            add(DateFormatter.formatShortDate(nowInstant.toEpochMilliseconds()))
            // Each app name
            addAll(PortNum.entries.map { it.name })
        }

    fun setSelectedLogId(id: String?) {
        _selectedLogId.value = id
    }

    /**
     * Attempts to fully decode the payload of a MeshLog's MeshPacket using the appropriate protobuf definition, based
     * on the portnum of the packet.
     *
     * For known portnums, the payload is parsed into its corresponding proto message and returned as a string. For text
     * and alert messages, the payload is interpreted as UTF-8 text. For unknown portnums, the payload is shown as a hex
     * string.
     *
     * @param log The MeshLog containing the packet and payload to decode.
     * @return A human-readable string representation of the decoded payload, or an error message if decoding fails, or
     *   null if the log does not contain a decodable packet.
     */
    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth")
    private fun decodePayloadFromMeshLog(log: MeshLog): String? {
        val packet = log.meshPacket
        val decoded = packet?.decoded ?: return null

        val portnumValue = decoded.portnum.value
        val payload = decoded.payload.toByteArray()
        return try {
            when (portnumValue) {
                PortNum.TEXT_MESSAGE_APP.value,
                PortNum.ALERT_APP.value,
                -> payload.decodeToString()

                PortNum.POSITION_APP.value ->
                    Position.ADAPTER.decodeOrNull(payload)?.let { Position.ADAPTER.toReadableString(it) }
                        ?: "Failed to decode Position"

                PortNum.WAYPOINT_APP.value ->
                    Waypoint.ADAPTER.decodeOrNull(payload)?.let { Waypoint.ADAPTER.toReadableString(it) }
                        ?: "Failed to decode Waypoint"

                PortNum.NODEINFO_APP.value ->
                    User.ADAPTER.decodeOrNull(payload)?.let { User.ADAPTER.toReadableString(it) }
                        ?: "Failed to decode User"

                PortNum.TELEMETRY_APP.value ->
                    Telemetry.ADAPTER.decodeOrNull(payload)?.let { Telemetry.ADAPTER.toReadableString(it) }
                        ?: "Failed to decode Telemetry"

                PortNum.ROUTING_APP.value ->
                    Routing.ADAPTER.decodeOrNull(payload)?.let { Routing.ADAPTER.toReadableString(it) }
                        ?: "Failed to decode Routing"

                PortNum.ADMIN_APP.value ->
                    AdminMessage.ADAPTER.decodeOrNull(payload)?.let { AdminMessage.ADAPTER.toReadableString(it) }
                        ?: "Failed to decode AdminMessage"

                PortNum.PAXCOUNTER_APP.value ->
                    Paxcount.ADAPTER.decodeOrNull(payload)?.let { Paxcount.ADAPTER.toReadableString(it) }
                        ?: "Failed to decode Paxcount"

                PortNum.STORE_FORWARD_APP.value ->
                    StoreAndForward.ADAPTER.decodeOrNull(payload)?.let { StoreAndForward.ADAPTER.toReadableString(it) }
                        ?: "Failed to decode StoreAndForward"

                PortNum.STORE_FORWARD_PLUSPLUS_APP.value ->
                    StoreForwardPlusPlus.ADAPTER.decodeOrNull(payload)?.let {
                        StoreForwardPlusPlus.ADAPTER.toReadableString(it)
                    } ?: "Failed to decode StoreForwardPlusPlus"

                PortNum.NEIGHBORINFO_APP.value -> decodeNeighborInfo(payload)

                PortNum.TRACEROUTE_APP.value -> decodeTraceroute(packet, payload)

                else -> payload.joinToString(" ") { it.toHex() }
            }
        } catch (e: Exception) {
            "Failed to decode payload: ${e.message}"
        }
    }

    private fun Byte.toHex(): String = this.toUByte().toString(16).padStart(2, '0')

    private fun formatNodeWithShortName(nodeNum: Int): String {
        val user = nodeRepository.nodeDBbyNum.value[nodeNum]?.user
        val shortName = user?.short_name?.takeIf { it.isNotEmpty() } ?: ""
        val nodeId = NodeAddress.numToDefaultId(nodeNum)
        return if (shortName.isNotEmpty()) "$nodeId ($shortName)" else nodeId
    }

    private fun decodeNeighborInfo(payload: ByteArray): String {
        val info = NeighborInfo.ADAPTER.decode(payload)
        return buildString {
            appendLine("NeighborInfo:")
            appendLine("  node_id: ${formatNodeWithShortName(info.node_id)}")
            appendLine("  last_sent_by_id: ${formatNodeWithShortName(info.last_sent_by_id)}")
            appendLine("  node_broadcast_interval_secs: ${info.node_broadcast_interval_secs}")
            if (info.neighbors.isNotEmpty()) {
                appendLine("  neighbors:")
                info.neighbors.forEach {
                    appendLine(
                        "    - node_id: ${formatNodeWithShortName(it.node_id)} snr: ${MetricFormatter.snr(it.snr)}",
                    )
                }
            }
        }
    }

    private fun decodeTraceroute(packet: MeshPacket, payload: ByteArray): String {
        val getUsername: (Int) -> String = { nodeNum -> formatNodeWithShortName(nodeNum) }
        return packet.getTracerouteResponse(getUsername)
            ?: runCatching { RouteDiscovery.ADAPTER.decode(payload).toString() }.getOrNull()
            ?: payload.joinToString(" ") { it.toHex() }
    }
}
