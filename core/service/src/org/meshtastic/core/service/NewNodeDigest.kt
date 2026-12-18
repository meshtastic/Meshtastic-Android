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
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The new nodes one notification stands for, and whether its next post may alert.
 *
 * A digest lasts while its notification shows; once the user dismisses or opens it, the next node starts a fresh one.
 * Alerts are rate-limited across digests: at most one per [alertWindow], every other post updates silently.
 * [timeSource] must keep counting while the device sleeps, or the window stretches by the time spent asleep. Not
 * thread-safe; the caller serializes access.
 */
internal class NewNodeDigest(
    private val timeSource: TimeSource.WithComparableMarks,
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
    private var lastPost: ComparableTimeMark? = null

    /** Adds [entry]; [listed] is whether the platform lists the digest's notification as showing. */
    fun add(entry: Entry, listed: Boolean): Post {
        val now = timeSource.markNow()
        if (!isShowing(listed, now)) entries.clear()
        entries.remove(entry.num)
        entries[entry.num] = entry
        val alert = lastAlert.let { it == null || now - it >= alertWindow }
        if (alert) lastAlert = now
        lastPost = now
        return Post(current(), alert)
    }

    /**
     * Drops [num]. The result is what the showing notification should list now, empty when it should go, or null when
     * it is not showing or never listed [num].
     */
    fun remove(num: Int, listed: Boolean): List<Entry>? {
        val now = timeSource.markNow()
        if (entries.remove(num) == null || !isShowing(listed, now)) return null
        if (entries.isNotEmpty()) lastPost = now
        return current()
    }

    private fun isShowing(listed: Boolean, now: ComparableTimeMark) =
        listed || lastPost.let { it != null && now - it < SHOWING_GRACE }

    private fun current(): List<Entry> = entries.values.reversed()

    companion object {
        /**
         * Firmware broadcasts NodeInfo every 3 hours by default (never more than hourly), so on joining a busy mesh new
         * nodes trickle in for hours. 15 minutes caps that at four alerts an hour, while a lone arrival on a quiet mesh
         * still alerts at once.
         */
        val ALERT_WINDOW: Duration = 15.minutes

        /** A post reaches the system server asynchronously, so the platform may not list it as showing yet. */
        val SHOWING_GRACE: Duration = 2.seconds
    }
}
