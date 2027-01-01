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
package org.meshtastic.feature.node.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.TelemetryType
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.ic_air
import org.meshtastic.core.resources.ic_person
import org.meshtastic.core.resources.ic_thermostat
import org.meshtastic.core.resources.ic_water_drop
import org.meshtastic.core.resources.logs
import org.meshtastic.core.resources.request_air_quality_metrics
import org.meshtastic.core.resources.request_channel_tooltip_hint
import org.meshtastic.core.resources.request_on_channel
import org.meshtastic.core.resources.request_telemetry
import org.meshtastic.core.resources.soil_water_metrics
import org.meshtastic.core.resources.telemetry
import org.meshtastic.core.resources.userinfo
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Refresh
import org.meshtastic.feature.node.model.LogsType
import org.meshtastic.feature.node.model.NodeDetailAction
import org.meshtastic.feature.node.model.SecondaryChannel
import org.meshtastic.feature.node.model.withPositionSharing
import org.meshtastic.proto.Telemetry

private data class TelemetricFeature(
    val titleRes: StringResource,
    val icon: DrawableResource,
    val requestAction: ((Node) -> NodeMenuAction)?,
    val channelRequestAction: ((Node, Int) -> NodeMenuAction)? = null,
    val requiresPositionSharing: Boolean = false,
    val logsType: LogsType? = null,
    val isVisible: (Node) -> Boolean = { true },
    val cooldownTimestamp: Long? = null,
    val cooldownDuration: Long = COOL_DOWN_TIME_MS,
    val content: @Composable ((Node, (NodeDetailAction) -> Unit) -> Unit)? = null,
    val hasContent: (Node) -> Boolean = { false },
)

@Composable
internal fun TelemetricActionsSection(
    node: Node,
    ourNode: Node?,
    availableLogs: Set<LogsType>,
    lastTracerouteTime: Long?,
    lastRequestNeighborsTime: Long?,
    displayUnits: MeasurementSystem,
    isFahrenheit: Boolean,
    onAction: (NodeDetailAction) -> Unit,
    isLocal: Boolean = false,
    airQualityHistory: List<Telemetry> = emptyList(),
    canRequestNeighborInfo: Boolean = false,
    secondaryChannels: List<SecondaryChannel> = emptyList(),
) {
    val features =
        rememberTelemetricFeatures(
            node,
            ourNode,
            lastTracerouteTime,
            lastRequestNeighborsTime,
            displayUnits,
            isFahrenheit,
            isLocal,
            airQualityHistory,
            canRequestNeighborInfo,
        )

    SectionCard(title = Res.string.telemetry) {
        features
            .filter { feature ->
                feature.isVisible(node) || (feature.logsType != null && availableLogs.contains(feature.logsType))
            }
            .forEachIndexed { index, feature ->
                if (index > 0) {
                    SectionDivider()
                }
                FeatureRow(
                    node = node,
                    feature = feature,
                    hasLogs = feature.logsType != null && availableLogs.contains(feature.logsType),
                    secondaryChannels = secondaryChannels,
                    onAction = onAction,
                )
            }
    }
}

@Suppress("LongMethod")
@Composable
private fun rememberTelemetricFeatures(
    node: Node,
    ourNode: Node?,
    lastTracerouteTime: Long?,
    lastRequestNeighborsTime: Long?,
    displayUnits: MeasurementSystem,
    isFahrenheit: Boolean,
    isLocal: Boolean,
    airQualityHistory: List<Telemetry>,
    canRequestNeighborInfo: Boolean,
): List<TelemetricFeature> = remember(
    node,
    ourNode,
    lastTracerouteTime,
    lastRequestNeighborsTime,
    displayUnits,
    isFahrenheit,
    isLocal,
    airQualityHistory,
    canRequestNeighborInfo,
) {
    listOf(
        TelemetricFeature(
            titleRes = Res.string.userinfo,
            icon = Res.drawable.ic_person,
            requestAction = { NodeMenuAction.RequestUserInfo(it) },
            channelRequestAction = { n, ch -> NodeMenuAction.RequestUserInfo(n, ch) },
            isVisible = { !isLocal },
        ),
        TelemetricFeature(
            titleRes = LogsType.TRACEROUTE.titleRes,
            icon = LogsType.TRACEROUTE.icon,
            requestAction = if (isLocal) null else { n -> NodeMenuAction.TraceRoute(n) },
            channelRequestAction = if (isLocal) null else { n, ch -> NodeMenuAction.TraceRoute(n, ch) },
            logsType = LogsType.TRACEROUTE,
            cooldownTimestamp = lastTracerouteTime,
            isVisible = { !isLocal },
        ),
        TelemetricFeature(
            titleRes = LogsType.NEIGHBOR_INFO.titleRes,
            icon = LogsType.NEIGHBOR_INFO.icon,
            requestAction = if (canRequestNeighborInfo) { n -> NodeMenuAction.RequestNeighborInfo(n) } else null,
            logsType = LogsType.NEIGHBOR_INFO,
            isVisible = { canRequestNeighborInfo },
            cooldownTimestamp = lastRequestNeighborsTime,
            cooldownDuration = REQUEST_NEIGHBORS_COOL_DOWN_TIME_MS,
        ),
        TelemetricFeature(
            titleRes = LogsType.SIGNAL.titleRes,
            icon = LogsType.SIGNAL.icon,
            requestAction = { NodeMenuAction.RequestTelemetry(it, TelemetryType.LOCAL_STATS) },
            logsType = LogsType.SIGNAL,
        ),
        TelemetricFeature(
            titleRes = LogsType.DEVICE.titleRes,
            icon = LogsType.DEVICE.icon,
            requestAction = { NodeMenuAction.RequestTelemetry(it, TelemetryType.DEVICE) },
            logsType = LogsType.DEVICE,
        ),
        TelemetricFeature(
            titleRes = LogsType.ENVIRONMENT.titleRes,
            icon = Res.drawable.ic_thermostat,
            requestAction = { NodeMenuAction.RequestTelemetry(it, TelemetryType.ENVIRONMENT) },
            logsType = LogsType.ENVIRONMENT,
            content = { node, _ -> EnvironmentMetrics(node, displayUnits, isFahrenheit) },
            hasContent = { it.hasEnvironmentMetrics },
        ),
        TelemetricFeature(
            titleRes = Res.string.request_air_quality_metrics,
            icon = Res.drawable.ic_air,
            requestAction = { NodeMenuAction.RequestTelemetry(it, TelemetryType.AIR_QUALITY) },
            logsType = LogsType.AIR_QUALITY,
            content = { node, _ -> AirQualityInfoCards(node, airQualityHistory, isFahrenheit) },
            hasContent = { it.hasAirQualityMetrics },
        ),
        // Soil-water telemetry has no log screen and no on-demand request yet, so the row is cards only and appears
        // only once the node has reported some.
        TelemetricFeature(
            titleRes = Res.string.soil_water_metrics,
            icon = Res.drawable.ic_water_drop,
            requestAction = null,
            isVisible = { it.hasSoilWaterMetrics },
            content = { node, _ -> SoilWaterMetrics(node) },
            hasContent = { it.hasSoilWaterMetrics },
        ),
        TelemetricFeature(
            titleRes = LogsType.POWER.titleRes,
            icon = LogsType.POWER.icon,
            requestAction = { NodeMenuAction.RequestTelemetry(it, TelemetryType.POWER) },
            logsType = LogsType.POWER,
            content = { node, _ -> PowerMetrics(node) },
            hasContent = { it.hasPowerMetrics },
        ),
        TelemetricFeature(
            titleRes = LogsType.HOST.titleRes,
            icon = LogsType.HOST.icon,
            requestAction = { NodeMenuAction.RequestTelemetry(it, TelemetryType.HOST) },
            logsType = LogsType.HOST,
        ),
        TelemetricFeature(
            titleRes = LogsType.PAX.titleRes,
            icon = LogsType.PAX.icon,
            requestAction = { NodeMenuAction.RequestTelemetry(it, TelemetryType.PAX) },
            logsType = LogsType.PAX,
        ),
        TelemetricFeature(
            titleRes = LogsType.POSITIONS.titleRes,
            icon = LogsType.POSITIONS.icon,
            requestAction = if (isLocal) null else { n -> NodeMenuAction.RequestPosition(n) },
            channelRequestAction = if (isLocal) null else { n, ch -> NodeMenuAction.RequestPosition(n, ch) },
            requiresPositionSharing = true,
            logsType = LogsType.POSITIONS,
            content = { node, action -> PositionInlineContent(node, ourNode, displayUnits, action) },
            hasContent = { it.latitude != 0.0 || it.longitude != 0.0 },
        ),
    )
}

@Suppress("LongMethod")
@Composable
private fun FeatureRow(
    node: Node,
    feature: TelemetricFeature,
    hasLogs: Boolean,
    secondaryChannels: List<SecondaryChannel>,
    onAction: (NodeDetailAction) -> Unit,
) {
    val showContent = feature.content != null && feature.hasContent(node)
    val description = stringResource(feature.titleRes)
    val logsDescription = description + " " + stringResource(Res.string.logs)
    val requestDescription = description + " " + stringResource(Res.string.request_telemetry)

    Column {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = {
                Icon(
                    imageVector = vectorResource(feature.icon),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            content = {
                Text(
                    text = stringResource(feature.titleRes),
                    style = MaterialTheme.typography.bodyLargeEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AnimatedVisibility(visible = hasLogs) {
                        FilledTonalIconButton(
                            onClick = {
                                feature.logsType?.let {
                                    onAction(NodeDetailAction.Navigate(it.routeFactory(node.num)))
                                }
                            },
                        ) {
                            LabelTooltipIcon(
                                imageVector = vectorResource(feature.logsType?.icon ?: feature.icon),
                                text = logsDescription,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    if (feature.requestAction != null) {
                        if (hasLogs) Spacer(modifier = Modifier.width(8.dp))
                        val channelAction = feature.channelRequestAction
                        val eligibleChannels =
                            if (feature.requiresPositionSharing) {
                                secondaryChannels.withPositionSharing()
                            } else {
                                secondaryChannels
                            }
                        val hasChannelPicker = channelAction != null && eligibleChannels.isNotEmpty()
                        var channelMenuExpanded by remember { mutableStateOf(false) }
                        val tooltipText =
                            if (hasChannelPicker) {
                                stringResource(Res.string.request_channel_tooltip_hint, requestDescription)
                            } else {
                                requestDescription
                            }
                        Box {
                            CooldownOutlinedIconButton(
                                onClick = {
                                    val menuAction = feature.requestAction.invoke(node)
                                    onAction(NodeDetailAction.HandleNodeMenuAction(menuAction))
                                },
                                label = requestDescription,
                                cooldownTimestamp = feature.cooldownTimestamp,
                                cooldownDuration = feature.cooldownDuration,
                                onLongClick = if (hasChannelPicker) ({ channelMenuExpanded = true }) else null,
                                onLongClickLabel =
                                if (hasChannelPicker) stringResource(Res.string.request_on_channel) else null,
                            ) {
                                LabelTooltipIcon(
                                    imageVector = MeshtasticIcons.Refresh,
                                    text = requestDescription,
                                    tint = MaterialTheme.colorScheme.primary,
                                    tooltipText = tooltipText,
                                    hoverOnly = hasChannelPicker,
                                )
                            }
                            if (hasChannelPicker) {
                                RequestChannelDropdownMenu(
                                    expanded = channelMenuExpanded,
                                    secondaryChannels = eligibleChannels,
                                    onSelectChannel = { channelIndex ->
                                        onAction(
                                            NodeDetailAction.HandleNodeMenuAction(channelAction(node, channelIndex)),
                                        )
                                    },
                                    onDismiss = { channelMenuExpanded = false },
                                )
                            }
                        }
                    }
                }
            },
        )

        if (showContent) {
            Column(modifier = Modifier.padding(start = 56.dp, end = 20.dp, bottom = 12.dp)) {
                feature.content.invoke(node, onAction)
            }
        }
    }
}
