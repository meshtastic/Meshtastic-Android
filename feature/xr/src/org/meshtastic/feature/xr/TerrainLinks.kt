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
package org.meshtastic.feature.xr

import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.neighborInfo
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialSignal
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.floor
import kotlin.math.min
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/** How long a link is kept after its last report: reports come every four to six hours. */
val LINK_REPORT_MAX_AGE: Duration = 1.days

/** One entry of a Neighbor Info report: [reporter] heard [neighbor] at [snr] dB, as received at [receivedSeconds]. */
data class NeighborReport(
    val reporter: Long,
    val neighbor: Long,
    val snr: Float,
    val receivedSeconds: Long,
    val viaMqtt: Boolean,
)

/**
 * Two nodes that hear each other directly, [a] the lower number: [signal] rates the worse of the two directions, and
 * [isOneWay] says only one of them is known.
 */
data class TerrainLink(val a: Long, val b: Long, val signal: SpatialSignal, val isOneWay: Boolean)

/** The entries of every Neighbor Info report in [logs]. A request for one carries no neighbors and gives none. */
fun neighborReports(logs: List<MeshLog>): List<NeighborReport> = logs.flatMap { log ->
    val packet = log.fromRadio.packet ?: return@flatMap emptyList()
    packet.neighborInfo?.neighbors.orEmpty().map {
        NeighborReport(
            reporter = packet.from.toLong(),
            neighbor = it.node_id.toLong(),
            snr = it.snr,
            receivedSeconds = log.received_date / MILLIS_PER_SECOND,
            viaMqtt = packet.via_mqtt,
        )
    }
}

/**
 * One link for each pair of [nodes] that a report in [reports] joins, as the 2D map of the Apple client builds them:
 * reports that came over MQTT or are older than a day are left out, the newest report of a direction is the one that
 * counts, and [quality] rates the worse direction. The connected radio's own links to the nodes it hears are left out,
 * since the table already draws those.
 */
fun terrainLinks(
    reports: List<NeighborReport>,
    nodes: List<SpatialNodeSnapshot>,
    nowSeconds: Long,
    quality: (Float) -> SpatialSignal,
): List<TerrainLink> {
    val byId = nodes.associateBy { it.id }
    // The newest report of each direction, keyed by who heard whom.
    val newest = HashMap<Pair<Long, Long>, NeighborReport>()
    for (report in reports) {
        val usable =
            !report.viaMqtt &&
                report.reporter != 0L &&
                report.neighbor != 0L &&
                report.reporter != report.neighbor &&
                nowSeconds - report.receivedSeconds <= LINK_REPORT_MAX_AGE.inWholeSeconds &&
                report.reporter in byId &&
                report.neighbor in byId
        val key = report.reporter to report.neighbor
        if (usable && (newest[key]?.receivedSeconds ?: Long.MIN_VALUE) < report.receivedSeconds) newest[key] = report
    }
    return newest.keys
        .map { (heardBy, heard) -> min(heardBy, heard) to maxOf(heardBy, heard) }
        .distinct()
        .filterNot { (a, b) -> drawnAsRadioLink(byId.getValue(a), byId.getValue(b)) }
        .sortedWith(compareBy({ it.first }, { it.second }))
        .map { (a, b) ->
            val atA = newest[a to b]?.snr
            val atB = newest[b to a]?.snr
            TerrainLink(a, b, quality(listOfNotNull(atA, atB).min()), isOneWay = atA == null || atB == null)
        }
}

private fun drawnAsRadioLink(a: SpatialNodeSnapshot, b: SpatialNodeSnapshot) =
    (a.isConnectedRadio && b.isDirect) || (b.isConnectedRadio && a.isDirect)

/** A straight line between two pin tops for a link, broken into dashes when only one direction is known. */
internal class LinkLine(val from: Vec3, val to: Vec3, val color: Rgb, val isDashed: Boolean)

/** The lines for [links] whose two nodes both stand on the table. */
internal fun linkLines(markers: List<NodeMarker>, links: List<TerrainLink>): List<LinkLine> {
    val tops = markers.associate { it.node.id to it.top }
    return links.mapNotNull { link ->
        val from = tops[link.a] ?: return@mapNotNull null
        val to = tops[link.b] ?: return@mapNotNull null
        LinkLine(from, to, signalColor(link.signal), link.isOneWay)
    }
}

/**
 * Where the dashes of a line [length] long start and end: as many whole dashes of [dash] with [gap] between as fit,
 * centered, so both ends of the line look alike. A line no longer than one dash is drawn whole.
 */
internal fun dashes(length: Float, dash: Float, gap: Float): List<ClosedFloatingPointRange<Float>> = when {
    length <= 0 -> emptyList()

    dash <= 0 || gap < 0 || length <= dash -> listOf(0f..length)

    else -> {
        val period = dash + gap
        // A little slack, so a length that fits a whole number of dashes is not one short to rounding.
        val count = floor((length + gap) / period + DASH_SLACK).toInt()
        val start = (length - (count * period - gap)) / 2
        List(count) { (start + it * period)..min(start + it * period + dash, length) }
    }
}

private const val MILLIS_PER_SECOND = 1000L
private const val DASH_SLACK = 1e-4f
