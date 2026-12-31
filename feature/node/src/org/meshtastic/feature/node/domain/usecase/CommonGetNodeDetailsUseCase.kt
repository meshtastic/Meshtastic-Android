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
package org.meshtastic.feature.node.domain.usecase

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.TemperatureUnit
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.DeviceLink
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.heroImageFile
import org.meshtastic.core.model.util.hasValidEnvironmentMetrics
import org.meshtastic.core.model.util.isDirectSignal
import org.meshtastic.core.repository.DeviceHardwareRepository
import org.meshtastic.core.repository.DeviceLinkRepository
import org.meshtastic.core.repository.DeviceModelRepository
import org.meshtastic.core.repository.EventFirmwareRepository
import org.meshtastic.core.repository.FirmwareReleaseRepository
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.fallback_node_name
import org.meshtastic.core.ui.util.toPosition
import org.meshtastic.feature.node.detail.NodeDetailUiState
import org.meshtastic.feature.node.detail.NodeRequestActions
import org.meshtastic.feature.node.metrics.EnvironmentMetricsState
import org.meshtastic.feature.node.metrics.observedTracerouteResponses
import org.meshtastic.feature.node.metrics.tracedByTracerouteRequests
import org.meshtastic.feature.node.model.LogsType
import org.meshtastic.feature.node.model.MetricsState
import org.meshtastic.feature.node.model.enabledSecondaryChannels
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.DeviceProfile
import org.meshtastic.proto.FirmwareEdition
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CommonGetNodeDetailsUseCase(
    private val nodeRepository: NodeRepository,
    private val meshLogRepository: MeshLogRepository,
    private val radioConfigRepository: RadioConfigRepository,
    private val deviceHardwareRepository: DeviceHardwareRepository,
    private val deviceLinkRepository: DeviceLinkRepository,
    private val deviceModelRepository: DeviceModelRepository,
    private val firmwareReleaseRepository: FirmwareReleaseRepository,
    private val nodeRequestActions: NodeRequestActions,
    private val localeUnitsProvider: LocaleUnitsProvider,
    private val eventFirmwareRepository: EventFirmwareRepository,
) : GetNodeDetailsUseCase {

    @OptIn(ExperimentalCoroutinesApi::class)
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    override operator fun invoke(nodeId: Int, maxTelemetry: Int): Flow<NodeDetailUiState> =
        nodeRepository.effectiveLogNodeId(nodeId).flatMapLatest { effectiveNodeId ->
            buildFlow(nodeId, effectiveNodeId, maxTelemetry)
        }

    @Suppress("LongMethod", "CyclomaticComplexMethod")
    private fun buildFlow(nodeId: Int, effectiveNodeId: Int, maxTelemetry: Int): Flow<NodeDetailUiState> {
        val nodeFlow =
            nodeRepository.nodeDBbyNum.map { it[nodeId] ?: Node.createFallback(nodeId, "") }.distinctUntilChanged()

        // 1. Logs & Metrics Data
        val metricsLogsFlow =
            combine(
                meshLogRepository.getTelemetryFrom(effectiveNodeId, maxTelemetry).onStart { emit(emptyList()) },
                meshLogRepository.getMeshPacketsFrom(effectiveNodeId).onStart { emit(emptyList()) },
                meshLogRepository.getMeshPacketsFrom(effectiveNodeId, PortNum.POSITION_APP.value).onStart {
                    emit(emptyList())
                },
                meshLogRepository.getLogsFrom(effectiveNodeId, PortNum.PAXCOUNTER_APP.value).onStart {
                    emit(emptyList())
                },
                meshLogRepository.getLogsFrom(effectiveNodeId, PortNum.TRACEROUTE_APP.value).onStart {
                    emit(emptyList())
                },
                meshLogRepository.getLogsFrom(effectiveNodeId, PortNum.NEIGHBORINFO_APP.value).onStart {
                    emit(emptyList())
                },
                // Traceroutes other nodes ran to us are logged under each tracer, so our own page gathers them all.
                if (effectiveNodeId == MeshLog.NODE_NUM_LOCAL) {
                    meshLogRepository.getInboundRequestLogs(PortNum.TRACEROUTE_APP).onStart { emit(emptyList()) }
                } else {
                    flowOf(emptyList())
                },
            ) { args: Array<List<Any?>> ->
                @Suppress("UNCHECKED_CAST")
                LogsGroup(
                    telemetry = args[0] as List<Telemetry>,
                    packets = args[1] as List<MeshPacket>,
                    posPackets = args[2] as List<MeshPacket>,
                    pax = args[3] as List<MeshLog>,
                    trRes = args[4] as List<MeshLog>,
                    niRes = args[5] as List<MeshLog>,
                    trInbound = args[6] as List<MeshLog>,
                )
            }

        // 2. Identity & Config
        val identityFlow =
            combine(
                nodeRepository.ourNodeInfo,
                nodeRepository.myNodeInfo,
                radioConfigRepository.deviceProfileFlow.onStart { emit(DeviceProfile.Builder().build()) },
                radioConfigRepository.channelSetFlow.onStart { emit(ChannelSet.Builder().build()) },
            ) { ourNode, myInfo, profile, channelSet ->
                IdentityGroup(ourNode, myInfo, profile, channelSet)
            }

        // 3. Device Hardware (+ msh.to links, 3D model) — non-blocking Flow derived from stable (hwModel, pioEnv) key.
        val hardwareAndLinksFlow: Flow<HardwareGroup> =
            combine(nodeFlow, identityFlow) { node, identity ->
                val isLocal = node.num == identity.ourNode?.num
                val pioEnv = if (isLocal) identity.myInfo?.pioEnv else null
                HardwareKey(node.user.hw_model.value, pioEnv)
            }
                .distinctUntilChanged()
                .flatMapLatest { key -> deviceHardwareRepository.observeDeviceHardware(key.hwModel, key.target) }
                .onStart { emit(null) }
                .transformLatest { hw ->
                    val links =
                        hw?.platformioTarget
                            ?.takeIf { it.isNotBlank() }
                            ?.let { deviceLinkRepository.getLinksForTarget(it) } ?: emptyList()
                    // The model check is a network round trip, so the hardware card never waits on it.
                    emit(HardwareGroup(hw, links, hasModel = false))
                    if (hw?.heroImageFile?.let { deviceModelRepository.hasModel(it) } == true) {
                        emit(HardwareGroup(hw, links, hasModel = true))
                    }
                }

        // 4. Metadata & Request Timestamps
        val metadataFlow =
            combine(
                meshLogRepository
                    .getMyNodeInfo()
                    .map { it?.firmware_edition }
                    .distinctUntilChanged()
                    .flatMapLatest { edition ->
                        if (edition == null) {
                            flowOf(null)
                        } else {
                            eventFirmwareRepository
                                .observeEdition(edition.name)
                                .onStart { emit(null) }
                                .map { EditionGroup(edition, it?.displayName ?: edition.name) }
                        }
                    }
                    .onStart { emit(null) },
                // Placeholders keep the first UI emission from waiting on the firmware cache/refresh pipeline —
                // real values land via re-emission once the repository produces them.
                firmwareReleaseRepository.stableRelease.onStart { emit(null) },
                firmwareReleaseRepository.alphaRelease.onStart { emit(null) },
                nodeRequestActions.lastTracerouteTime,
                nodeRequestActions.lastRequestNeighborTimes.map { it[nodeId] },
            ) { edition, stable, alpha, trTime, niTime ->
                MetadataGroup(
                    edition = edition?.edition,
                    editionName = edition?.displayName,
                    stable = stable,
                    alpha = alpha,
                    trTime = trTime,
                    niTime = niTime,
                )
            }

        // 5. Requests History (we still query request logs by the target nodeId)
        val requestsFlow =
            combine(
                meshLogRepository.getRequestLogs(nodeId, PortNum.TRACEROUTE_APP).onStart { emit(emptyList()) },
                meshLogRepository.getRequestLogs(nodeId, PortNum.NEIGHBORINFO_APP).onStart { emit(emptyList()) },
            ) { trReqs, niReqs ->
                trReqs to niReqs
            }

        // Units are a flow, not a read inside the combine: the combine only re-runs when node data changes, so a
        // read there would keep stale units after the user edits their regional preferences.
        val localeUnitsFlow =
            combine(localeUnitsProvider.measurementSystem, localeUnitsProvider.temperatureUnit) { system, temperature ->
                system to temperature
            }

        // Assemble final UI state
        return combine(
            nodeFlow,
            metricsLogsFlow,
            identityFlow,
            metadataFlow,
            requestsFlow,
            hardwareAndLinksFlow,
            localeUnitsFlow,
        ) { args: Array<Any?> ->
            @Suppress("UNCHECKED_CAST")
            val node = args[NODE_INDEX] as Node
            val logs = args[LOGS_INDEX] as LogsGroup
            val identity = args[IDENTITY_INDEX] as IdentityGroup
            val metadata = args[METADATA_INDEX] as MetadataGroup

            @Suppress("UNCHECKED_CAST")
            val requests = args[REQUESTS_INDEX] as Pair<List<MeshLog>, List<MeshLog>>

            val (hw, deviceLinks, hasDeviceModel) = args[HARDWARE_INDEX] as HardwareGroup

            val (trReqs, niReqs) = requests
            val isLocal = node.num == identity.ourNode?.num
            val pioEnv = if (isLocal) identity.myInfo?.pioEnv else null

            @Suppress("UNCHECKED_CAST")
            val localeUnits = args[LOCALE_UNITS_INDEX] as Pair<MeasurementSystem, TemperatureUnit>
            val (displayUnits, temperatureUnit) = localeUnits
            val secondaryChannels = identity.channelSet.enabledSecondaryChannels()

            val metricsState =
                MetricsState(
                    node = node,
                    isLocal = isLocal,
                    deviceHardware = hw,
                    deviceLinks = deviceLinks,
                    hasDeviceModel = hasDeviceModel,
                    reportedTarget = pioEnv,
                    secondaryChannels = secondaryChannels,
                    isManaged = identity.profile.config?.security?.is_managed ?: false,
                    canRequestNeighborInfo = identity.profile.module_config?.neighbor_info?.enabled == true,
                    isFahrenheit = temperatureUnit == TemperatureUnit.FAHRENHEIT,
                    displayUnits = displayUnits,
                    isTelemetryCut = logs.telemetry.size >= maxTelemetry,
                    deviceMetrics = logs.telemetry.filter { it.device_metrics != null },
                    localStats = logs.telemetry.filter { it.local_stats != null },
                    powerMetrics = logs.telemetry.filter { it.power_metrics != null },
                    airQualityMetrics = logs.telemetry.filter { it.air_quality_metrics != null },
                    hostMetrics = logs.telemetry.filter { it.host_metrics != null },
                    signalMetrics = logs.packets.filter { it.isDirectSignal() },
                    positionLogs = logs.posPackets.mapNotNull { it.toPosition() },
                    paxMetrics = logs.pax,
                    tracerouteRequests = trReqs,
                    tracerouteResults = logs.trRes,
                    tracerouteObserved = observedTracerouteResponses(trReqs, logs.trRes),
                    tracerouteTracedBy =
                    tracedByTracerouteRequests(if (isLocal) logs.trInbound else logs.trRes, identity.ourNode?.num),
                    neighborInfoRequests = niReqs,
                    neighborInfoResults = logs.niRes,
                    firmwareEdition = metadata.edition,
                    firmwareEditionDisplayName = metadata.editionName,
                    latestStableFirmware = metadata.stable ?: FirmwareRelease(),
                    latestAlphaFirmware = metadata.alpha ?: FirmwareRelease(),
                )

            val environmentState =
                EnvironmentMetricsState(environmentMetrics = logs.telemetry.filter { it.hasValidEnvironmentMetrics() })

            val availableLogs = buildSet {
                if (metricsState.hasDeviceMetrics()) add(LogsType.DEVICE)
                if (metricsState.hasPositionLogs()) {
                    add(LogsType.POSITIONS)
                }
                if (environmentState.hasEnvironmentMetrics()) add(LogsType.ENVIRONMENT)
                if (metricsState.hasSignalMetrics() || metricsState.hasLocalStats()) add(LogsType.SIGNAL)
                if (metricsState.hasPowerMetrics()) add(LogsType.POWER)
                if (metricsState.hasAirQualityMetrics()) add(LogsType.AIR_QUALITY)
                if (metricsState.hasTracerouteLogs()) add(LogsType.TRACEROUTE)
                if (metricsState.hasNeighborInfoLogs()) add(LogsType.NEIGHBOR_INFO)
                if (metricsState.hasHostMetrics()) add(LogsType.HOST)
                if (metricsState.hasPaxMetrics()) add(LogsType.PAX)
            }

            @Suppress("MagicNumber")
            val nodeName =
                node.effectiveLongName.takeIf { it.isNotBlank() }?.let { UiText.DynamicString(it) }
                    ?: UiText.Resource(Res.string.fallback_node_name, node.user.id.takeLast(4))

            NodeDetailUiState(
                node = node,
                nodeName = nodeName,
                ourNode = identity.ourNode,
                metricsState = metricsState,
                environmentState = environmentState,
                availableLogs = availableLogs,
                lastTracerouteTime = metadata.trTime,
                lastRequestNeighborsTime = metadata.niTime,
                secondaryChannels = secondaryChannels,
            )
        }
    }

    private data class HardwareKey(val hwModel: Int, val target: String?)

    private data class HardwareGroup(val hardware: DeviceHardware?, val links: List<DeviceLink>, val hasModel: Boolean)

    private data class LogsGroup(
        val telemetry: List<Telemetry>,
        val packets: List<MeshPacket>,
        val posPackets: List<MeshPacket>,
        val pax: List<MeshLog>,
        val trRes: List<MeshLog>,
        val niRes: List<MeshLog>,
        val trInbound: List<MeshLog>,
    )

    private data class IdentityGroup(
        val ourNode: Node?,
        val myInfo: MyNodeInfo?,
        val profile: DeviceProfile,
        val channelSet: ChannelSet,
    )

    private data class EditionGroup(val edition: FirmwareEdition, val displayName: String)

    private data class MetadataGroup(
        val edition: FirmwareEdition?,
        val editionName: String?,
        val stable: FirmwareRelease?,
        val alpha: FirmwareRelease?,
        val trTime: Long?,
        val niTime: Long?,
    )

    private companion object {
        const val NODE_INDEX = 0
        const val LOGS_INDEX = 1
        const val IDENTITY_INDEX = 2
        const val METADATA_INDEX = 3
        const val REQUESTS_INDEX = 4
        const val HARDWARE_INDEX = 5
        const val LOCALE_UNITS_INDEX = 6
    }
}
