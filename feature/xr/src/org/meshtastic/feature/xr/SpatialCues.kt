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

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged

/** The sounds the spatial shell plays for mesh events, each a file under `composeResources/files/cues`. */
enum class SpatialCue(internal val file: String) {
    MessageReceived("message_received.ogg"),
    NodeHeard("node_heard.ogg"),
    RouteSent("route_sent.ogg"),
    RouteReturned("route_returned.ogg"),
}

/** The unread message total and the local node it counts for. */
data class UnreadMessages(val myNodeNum: Int?, val count: Int)

/**
 * Pairs [counts] with [myNodeNum], held until both have been still for [settleMillis]: a database switch moves both
 * through separate queries, and settling keeps a new count from arriving under the old node.
 */
@OptIn(FlowPreview::class)
fun settledUnreadMessages(
    myNodeNum: Flow<Int?>,
    counts: Flow<Int>,
    settleMillis: Long = UNREAD_SETTLE_MILLIS,
): Flow<UnreadMessages> =
    combine(myNodeNum.distinctUntilChanged(), counts.distinctUntilChanged(), ::UnreadMessages).debounce(settleMillis)

/** Turns unread totals into cues: one when the count rises, none for the first count, a fall or a new local node. */
internal class UnreadCueTracker {
    private var previous: UnreadMessages? = null

    fun cue(unread: UnreadMessages?): SpatialCue? {
        if (unread == null) return null
        val before = previous
        previous = unread
        val rose = before != null && before.myNodeNum == unread.myNodeNum && unread.count > before.count
        return if (rose) SpatialCue.MessageReceived else null
    }
}

/** Decides whether a cue sounds: never while spatial audio is off, and each cue at most once per [minGapMillis]. */
internal class CueGate(private val minGapMillis: Long = CUE_MIN_GAP_MILLIS) {
    private val lastPlayed = mutableMapOf<SpatialCue, Long>()

    /** Calls [start] if [cue] may sound now; only a nonzero stream id from it holds the cue back for the gap. */
    fun sound(cue: SpatialCue, nowMillis: Long, audioEnabled: Boolean, start: () -> Int) {
        val last = lastPlayed[cue]
        if (!audioEnabled || (last != null && nowMillis - last < minGapMillis)) return
        if (start() != 0) lastPlayed[cue] = nowMillis
    }
}

/** Longer than any cue, so a cue never overlaps itself. */
internal const val CUE_MIN_GAP_MILLIS = 1_000L

/** How long the node number and the count must hold still before a change in them is believed. */
internal const val UNREAD_SETTLE_MILLIS = 500L
