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
package org.meshtastic.core.service

import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * The new nodes one notification stands for, and whether its next post may alert.
 *
 * A digest lasts while its notification shows; once the user dismisses or opens it, the next node starts a fresh one.
 * Alerts are rate-limited across digests: at most one per [alertWindow], every other post updates silently. Not
 * thread-safe; the caller serializes access.
 */
internal class NewNodeDigest(
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val alertWindow: Duration = ALERT_WINDOW,
) {
    /**
     * [title] is the single-node title the caller resolved; [name] is the line the node gets in a multi-node digest.
     */
    data class Entry(val num: Int, val title: String, val name: String)

    /** [nodes] is most recent first. */
    data class Post(val nodes: List<Entry>, val alert: Boolean)

    private val entries = LinkedHashMap<Int, Entry>()
    private var lastAlert: ComparableTimeMark? = null

    /** Adds [entry]; [showing] is whether the digest's notification is still in the tray. */
    fun add(entry: Entry, showing: Boolean): Post {
        if (!showing) entries.clear()
        entries.remove(entry.num)
        entries[entry.num] = entry
        val now = timeSource.markNow()
        val alert = lastAlert.let { it == null || now - it >= alertWindow }
        if (alert) lastAlert = now
        return Post(current(), alert)
    }

    /** Drops [num]; the result is what is left, empty when the notification should go. */
    fun remove(num: Int): List<Entry> {
        entries.remove(num)
        return current()
    }

    private fun current(): List<Entry> = entries.values.reversed()

    companion object {
        /**
         * Firmware broadcasts NodeInfo every 3 hours by default (never more than hourly), so on joining a busy mesh new
         * nodes trickle in for hours. 15 minutes caps that at four alerts an hour, while a lone arrival on a quiet mesh
         * still alerts at once.
         */
        val ALERT_WINDOW: Duration = 15.minutes
    }
}
