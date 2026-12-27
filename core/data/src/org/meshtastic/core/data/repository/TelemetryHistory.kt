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
package org.meshtastic.core.data.repository

import org.meshtastic.core.database.dao.LogExtent
import org.meshtastic.core.database.dao.MeshLogDao
import org.meshtastic.core.database.entity.MeshLogRow
import org.meshtastic.core.database.entity.asExternalModel
import org.meshtastic.core.model.MeshLog
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry

/**
 * The newest [maxItem] telemetry readings of one node, kept decoded so a new one costs one row. Anything but added
 * newest rows, such as a delete or a merge, reads the history again.
 */
internal class TelemetryHistory(
    private val dao: MeshLogDao,
    private val fromNum: Int,
    private val maxItem: Int,
    private val parse: (MeshLog) -> Telemetry?,
) {
    /** By arrival, newest first. */
    private var readings: List<Telemetry> = emptyList()
    private var newest: MeshLogRow? = null
    private var rows = 0

    /** Brings the history up to [extent] and returns it. */
    suspend fun follow(extent: LogExtent): List<Telemetry> {
        val added = newest?.let { rowsNewerThan(it, atMost = extent.count - rows) }
        if (added != null && rows + added.size == extent.count) {
            readings = (added.mapNotNull { parse(it.log.asExternalModel()) } + readings).take(maxItem)
            newest = added.firstOrNull() ?: newest
            rows = extent.count
        } else {
            reload(extent)
        }
        return readings.sortedByDescending { it.time }
    }

    /** The rows that arrived after [known], or null when there are more than [atMost] or [known] is gone. */
    private suspend fun rowsNewerThan(known: MeshLogRow, atMost: Int): List<MeshLogRow>? {
        if (atMost !in 0..PAGE_SIZE) return null
        val page = page(last = null, size = atMost + 1)
        return page
            .takeWhile { it.rowId != known.rowId || it.log.uuid != known.log.uuid }
            .takeIf { it.size < page.size }
    }

    private suspend fun reload(extent: LogExtent) {
        val read = mutableListOf<Telemetry>()
        var count = 0
        var first: MeshLogRow? = null
        var last: MeshLogRow? = null
        do {
            val page = page(last, PAGE_SIZE)
            if (first == null) first = page.firstOrNull()
            last = page.lastOrNull()
            count += page.size
            page.mapNotNullTo(read) { parse(it.log.asExternalModel()) }
            val more = page.size == PAGE_SIZE && read.size < maxItem
        } while (more)
        readings = read.take(maxItem)
        newest = first
        // A read stopped at [maxItem] never learns how many rows are behind it.
        rows = if (read.size < maxItem) count else extent.count
    }

    private suspend fun page(last: MeshLogRow?, size: Int) =
        dao.getPortLogsBefore(fromNum, PortNum.TELEMETRY_APP.value, last, size)

    private companion object {
        const val PAGE_SIZE = 512
    }
}
