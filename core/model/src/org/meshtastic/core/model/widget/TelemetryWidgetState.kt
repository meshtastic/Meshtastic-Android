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
package org.meshtastic.core.model.widget

import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.TemperatureUnit
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.model.Node
import org.meshtastic.proto.Telemetry
import kotlin.time.Duration.Companion.hours

/** What one Telemetry widget instance renders. */
sealed interface TelemetryWidgetState {
    /** No node chosen yet, or the chosen one is missing from a populated node DB. Tapping opens the picker. */
    data object NodeNotFound : TelemetryWidgetState

    /**
     * [readings] are the tiles in order: every reading the node has reported, less the hidden ones and, unless the
     * instance shows raw readings, those an index stands for. A reading with no value in [snapshot] is one the node has
     * stopped sending and shows a dash; the AQI instead goes once it lapses. [updatedAt] is the newest reading's time
     * in epoch seconds, null when no stored log dates it.
     */
    data class Showing(
        val nodeNum: Int,
        val shortName: String,
        val colors: Pair<Int, Int>,
        val channelLabels: List<String>,
        val snapshot: TelemetrySnapshot,
        val readings: List<TelemetryReading>,
        val updatedAt: Int?,
        val isStale: Boolean,
        val units: MeasurementSystem,
        val isFahrenheit: Boolean,
    ) : TelemetryWidgetState
}

/** Everything an instance needs besides its own settings and its node's log, shared by every instance. */
data class TelemetryWidgetInputs(
    val nodes: Map<Int, Node> = emptyMap(),
    val ourNodeNum: Int? = null,
    val units: MeasurementSystem = MeasurementSystem.METRIC,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
)

/** A reading older than this is labeled as old (meshtastic/design#166). */
val STALE_AFTER = 2.hours

/** What a Telemetry instance on [nodeNum] renders, falling back to [lastKnown] while no node DB is open. */
fun telemetryWidgetState(
    nodeNum: Int?,
    hidden: Set<TelemetryReading>,
    seen: Set<TelemetryReading>,
    inputs: TelemetryWidgetInputs,
    history: List<Telemetry>,
    lastKnown: TelemetryLastKnown? = null,
    now: Long = nowSeconds,
    showRaw: Boolean = false,
): TelemetryWidgetState {
    val node = nodeNum?.let { inputs.nodes[it] }
    val known =
        when {
            node != null -> TelemetryLastKnown.of(node, telemetrySnapshot(node, history))

            // An empty node DB means no radio's DB is open (disconnected, or no device selected), not that the node
            // left.
            nodeNum != null && inputs.nodes.isEmpty() -> lastKnown?.takeIf { it.nodeNum == nodeNum }

            else -> null
        } ?: return TelemetryWidgetState.NodeNotFound
    val snapshot = known.snapshot.copy(aqi = nowCastAqi(history, now))
    val reported = seen + everReported(history) + snapshot.reported
    val updatedAt = known.snapshot.time
    val threshold = now - STALE_AFTER.inWholeSeconds
    // Without a logged time the node's last heard is an upper bound: when even that is old, so is every reading.
    val isStale = if (updatedAt != null) updatedAt < threshold else known.lastHeard > 0 && known.lastHeard < threshold
    return TelemetryWidgetState.Showing(
        nodeNum = known.nodeNum,
        shortName = known.shortName,
        colors = known.colors,
        channelLabels = known.channelLabels,
        snapshot = snapshot,
        readings =
        TelemetryReading.all.filter { reading ->
            reading in reported &&
                reading !in hidden &&
                (reading != TelemetryReading.Aqi || snapshot.aqi != null) &&
                (showRaw || !snapshot.isBehindIndex(reading, hidden))
        },
        updatedAt = updatedAt,
        isStale = isStale,
        units = inputs.units,
        isFahrenheit = inputs.temperatureUnit == TemperatureUnit.FAHRENHEIT,
    )
}

/** What an instance last rendered from a node DB, kept for when no DB is open. */
data class TelemetryLastKnown(
    val nodeNum: Int,
    val shortName: String,
    val colors: Pair<Int, Int>,
    val channelLabels: List<String>,
    val snapshot: TelemetrySnapshot,
    val lastHeard: Int,
) {
    companion object {
        fun of(node: Node, snapshot: TelemetrySnapshot) = TelemetryLastKnown(
            nodeNum = node.num,
            shortName = node.user.short_name.ifEmpty { "???" },
            colors = node.colors,
            // No label at all reads back from Glance state as no list, so it is stored that way too.
            channelLabels = node.powerChannelLabels.takeIf { labels -> labels.any { it.isNotBlank() } }.orEmpty(),
            // The AQI is worked out from the log on every render, so it is not stored with the readings.
            snapshot = snapshot.copy(aqi = null),
            lastHeard = node.lastHeard,
        )
    }
}
