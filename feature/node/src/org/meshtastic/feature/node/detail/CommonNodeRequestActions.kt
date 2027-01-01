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
package org.meshtastic.feature.node.detail

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.common.di.ServiceScope
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.Position
import org.meshtastic.core.model.TelemetryType
import org.meshtastic.core.repository.LocalNodeUnavailableException
import org.meshtastic.core.repository.NodeRequest
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.neighbor_info
import org.meshtastic.core.resources.position
import org.meshtastic.core.resources.request_air_quality_metrics
import org.meshtastic.core.resources.request_device_metrics
import org.meshtastic.core.resources.request_environment_metrics
import org.meshtastic.core.resources.request_host_metrics
import org.meshtastic.core.resources.request_local_stats
import org.meshtastic.core.resources.request_metadata
import org.meshtastic.core.resources.request_pax_metrics
import org.meshtastic.core.resources.request_power_metrics
import org.meshtastic.core.resources.requesting_from
import org.meshtastic.core.resources.requesting_from_on_channel
import org.meshtastic.core.resources.requesting_neighbor_info_from
import org.meshtastic.core.resources.traceroute
import org.meshtastic.core.resources.user_info
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.feature.node.component.COOL_DOWN_TIME_MS

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CommonNodeRequestActions(
    private val radioController: RadioController,
    private val snackbarManager: SnackbarManager,
    private val analytics: PlatformAnalytics,
    private val serviceScope: ServiceScope,
    private val resolveUiText: suspend (UiText) -> String = { it.resolve() },
) : NodeRequestActions {

    override val lastTracerouteTime: StateFlow<Long?>
        field: MutableStateFlow<Long?> = MutableStateFlow(null)

    override val lastRequestNeighborTimes: StateFlow<Map<Int, Long>>
        field: MutableStateFlow<Map<Int, Long>> = MutableStateFlow(emptyMap())

    override val tracerouteNaks: StateFlow<Map<Int, Int>>
        field: MutableStateFlow<Map<Int, Int>> = MutableStateFlow(emptyMap())

    private suspend fun showFeedback(text: UiText) {
        snackbarManager.showSnackbar(message = resolveUiText(text))
    }

    private fun requestFeedback(request: StringResource, longName: String, channelIndex: Int?): UiText =
        if (channelIndex != null) {
            UiText.Resource(Res.string.requesting_from_on_channel, request, longName, channelIndex)
        } else {
            UiText.Resource(Res.string.requesting_from, request, longName)
        }

    /** Reports a later NAK of [pending] from [serviceScope], which outlives the screen that asked. */
    private fun watch(
        pending: NodeRequest,
        request: StringResource,
        longName: String,
        onNak: (routingError: Int) -> Unit = {},
    ) {
        serviceScope.launch {
            showNodeRequestNak(pending, request, longName, snackbarManager, resolveUiText, onNak)
        }
    }

    private suspend fun runRequest(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: RadioRequestRejectedException) {
            showNodeRequestFailure(e, "Node request rejected by the radio session", snackbarManager, resolveUiText)
        } catch (e: LocalNodeUnavailableException) {
            showNodeRequestFailure(
                e,
                "Node request deferred until local node identity is available",
                snackbarManager,
                resolveUiText,
            )
        }
    }

    override suspend fun requestUserInfo(destNum: Int, longName: String, channelIndex: Int?) = runRequest {
        Logger.i { "Requesting UserInfo for '$destNum' (channel=${channelIndex ?: "default"})" }
        watch(radioController.requestUserInfo(destNum, channelIndex), Res.string.user_info, longName)
        analytics.trackAction("user_info_request")
        showFeedback(requestFeedback(Res.string.user_info, longName, channelIndex))
    }

    override suspend fun requestNeighborInfo(destNum: Int, longName: String) = runRequest {
        Logger.i { "Requesting NeighborInfo for '$destNum'" }
        watch(radioController.requestNeighborInfo(destNum), Res.string.neighbor_info, longName)
        lastRequestNeighborTimes.update { it + (destNum to nowMillis) }
        showFeedback(UiText.Resource(Res.string.requesting_neighbor_info_from, longName))
    }

    override suspend fun requestPosition(destNum: Int, longName: String, position: Position, channelIndex: Int?) =
        runRequest {
            Logger.i { "Requesting position for '$destNum' (channel=${channelIndex ?: "default"})" }
            watch(radioController.requestPosition(destNum, position, channelIndex), Res.string.position, longName)
            analytics.trackAction("position_request")
            showFeedback(requestFeedback(Res.string.position, longName, channelIndex))
        }

    override suspend fun requestTelemetry(destNum: Int, longName: String, type: TelemetryType) = runRequest {
        Logger.i { "Requesting telemetry for '$destNum'" }
        val typeRes =
            when (type) {
                TelemetryType.DEVICE -> Res.string.request_device_metrics
                TelemetryType.ENVIRONMENT -> Res.string.request_environment_metrics
                TelemetryType.AIR_QUALITY -> Res.string.request_air_quality_metrics
                TelemetryType.POWER -> Res.string.request_power_metrics
                TelemetryType.LOCAL_STATS -> Res.string.request_local_stats
                TelemetryType.HOST -> Res.string.request_host_metrics
                TelemetryType.PAX -> Res.string.request_pax_metrics
            }
        watch(radioController.requestTelemetry(destNum, type), typeRes, longName)
        analytics.trackAction("telemetry_request", mapOf("telemetry_type" to type.name))

        showFeedback(UiText.Resource(Res.string.requesting_from, typeRes, longName))
    }

    override suspend fun requestTraceroute(destNum: Int, longName: String, channelIndex: Int?) = runRequest {
        // Firmware allows one traceroute per 30 s window per app connection, whatever the destination.
        // The window is claimed before the suspending send so concurrent callers cannot both pass the guard.
        val claimed = nowMillis
        var previous: Long?
        do {
            previous = lastTracerouteTime.value
            if (previous != null && claimed - previous < COOL_DOWN_TIME_MS) {
                Logger.d { "Traceroute for '$destNum' skipped, cooldown running" }
                return@runRequest
            }
        } while (!lastTracerouteTime.compareAndSet(previous, claimed))
        Logger.i { "Requesting traceroute for '$destNum' (channel=${channelIndex ?: "default"})" }
        var sent = false
        try {
            val pending = radioController.requestTraceroute(destNum, channelIndex)
            sent = true
            watch(pending, Res.string.traceroute, longName) { error ->
                pending.requestId?.let { id -> tracerouteNaks.update { it + (id to error) } }
            }
        } finally {
            // A failed or canceled send must not start the cooldown; only undo our own claim.
            if (!sent) lastTracerouteTime.compareAndSet(claimed, previous)
        }
        analytics.trackAction("traceroute_request")
        showFeedback(requestFeedback(Res.string.traceroute, longName, channelIndex))
    }

    override suspend fun refreshMetadata(destNum: Int, longName: String) = runRequest {
        watch(radioController.refreshMetadata(destNum), Res.string.request_metadata, longName)
    }
}
