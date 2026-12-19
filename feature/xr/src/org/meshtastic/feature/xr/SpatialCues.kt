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

/** The sounds the spatial shell plays for mesh events, each a file under `composeResources/files/cues`. */
enum class SpatialCue(internal val file: String) {
    MessageReceived("message_received.ogg"),
    NodeHeard("node_heard.ogg"),
    RouteSent("route_sent.ogg"),
    RouteReturned("route_returned.ogg"),
}

/** Turns unread message counts into cues: one when the count rises, none for the first count or a fall. */
internal class UnreadCueTracker {
    private var previous: Int? = null

    fun cue(unread: Int?): SpatialCue? {
        if (unread == null) return null
        val before = previous
        previous = unread
        return if (before != null && unread > before) SpatialCue.MessageReceived else null
    }
}

/** Decides whether a cue sounds: never while spatial audio is off, and each cue at most once per [minGapMillis]. */
internal class CueGate(private val minGapMillis: Long = CUE_MIN_GAP_MILLIS) {
    private val lastPlayed = mutableMapOf<SpatialCue, Long>()

    fun admit(cue: SpatialCue, nowMillis: Long, audioEnabled: Boolean): Boolean {
        val last = lastPlayed[cue]
        val admitted = audioEnabled && (last == null || nowMillis - last >= minGapMillis)
        if (admitted) lastPlayed[cue] = nowMillis
        return admitted
    }
}

/** Longer than any cue, so a cue never overlaps itself. */
internal const val CUE_MIN_GAP_MILLIS = 1_000L
