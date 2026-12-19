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

import org.meshtastic.core.repository.SpatialAnchorRecord
import kotlin.time.Duration.Companion.days

/** How loading the table's persisted anchor came out. */
enum class DeskAnchorLoad {
    /** The anchor came back and is tracking. */
    LOADED,

    /** The anchor came back but the headset did not find it in the room in time. */
    NOT_TRACKING,

    /** The system has no anchor with this id. */
    NOT_FOUND,

    /** Scene understanding was withdrawn. */
    NOT_AUTHORIZED,

    /** Any other failure, which may pass. */
    FAILED,
}

/** Where the table goes. */
enum class DeskAnchorAction {
    /** Load the stored anchor. */
    LOAD,

    /** Put the table on the loaded anchor. */
    RESTORE,

    /** Float the table where it opens, ready to snap to a real table when dropped on one. */
    PLACE,

    /** Float the table with no snapping, as without scene understanding. */
    FLOAT,
}

/** What asks the policy whether to show the scene understanding prompt. */
enum class DeskAnchorTrigger {
    /** The table appears; no user gesture. */
    START,

    /** The user drops the table. */
    DROP,
}

/** An [action] and the record to store after it; a null [record] forgets the stored one. */
data class DeskAnchorStep(val action: DeskAnchorAction, val record: SpatialAnchorRecord?)

/** Decides whether the terrain table comes back to its real table, is placed afresh, or floats. */
object DeskAnchorPolicy {
    /** Session starts in a row that may fail to bring the anchor back before it is forgotten. */
    const val MAX_FAILED_LOADS = 3

    /** How long an anchor that is neither placed nor restored is kept. */
    val MAX_IDLE_MILLIS = 60.days.inWholeMilliseconds

    /** Whether [trigger] shows the permission prompt; only a drop does, and once per session. */
    fun shouldPrompt(trigger: DeskAnchorTrigger, granted: Boolean, askedThisSession: Boolean): Boolean =
        trigger == DeskAnchorTrigger.DROP && !granted && !askedThisSession

    /**
     * What to do at session start with the stored [record]. Without the permission the record is forgotten; without
     * scene understanding ([sceneAvailable] false) it is kept.
     */
    fun start(
        record: SpatialAnchorRecord?,
        permissionGranted: Boolean,
        nowMillis: Long,
        sceneAvailable: Boolean = true,
    ): DeskAnchorStep = when {
        !permissionGranted -> DeskAnchorStep(DeskAnchorAction.FLOAT, null)

        !sceneAvailable -> DeskAnchorStep(DeskAnchorAction.FLOAT, record)

        record == null || nowMillis - record.savedAtMillis > MAX_IDLE_MILLIS ->
            DeskAnchorStep(DeskAnchorAction.PLACE, null)

        else -> DeskAnchorStep(DeskAnchorAction.LOAD, record)
    }

    /** What to do once loading [record] came out as [result]. */
    fun loaded(record: SpatialAnchorRecord, result: DeskAnchorLoad, nowMillis: Long): DeskAnchorStep = when (result) {
        DeskAnchorLoad.LOADED ->
            DeskAnchorStep(DeskAnchorAction.RESTORE, record.copy(savedAtMillis = nowMillis, failedLoads = 0))

        DeskAnchorLoad.NOT_FOUND -> DeskAnchorStep(DeskAnchorAction.PLACE, null)

        DeskAnchorLoad.NOT_AUTHORIZED -> DeskAnchorStep(DeskAnchorAction.FLOAT, null)

        DeskAnchorLoad.NOT_TRACKING,
        DeskAnchorLoad.FAILED,
        -> {
            val failed = record.failedLoads + 1
            DeskAnchorStep(
                DeskAnchorAction.PLACE,
                if (failed >= MAX_FAILED_LOADS) null else record.copy(failedLoads = failed),
            )
        }
    }
}
