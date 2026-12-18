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

/**
 * The platform as a test sees it: what is posted and still showing, which channels exist and which are blocked. Like
 * the platform, it rejects a channel whose group does not exist yet.
 */
internal class FakeNotificationSystem : NotificationSystem {
    data class Slot(val tag: String?, val id: Int)

    override var applicationLabel = "Meshtastic"
    var enabled = true

    private val blocked = mutableSetOf<String>()
    private val channelIds = mutableSetOf<String>()
    private val _active = linkedMapOf<Slot, NotificationSpec>()
    private val _posts = mutableListOf<Pair<Slot, NotificationSpec>>()

    val groups = linkedMapOf<NotificationChannelGroupSpec, GroupLabel>()
    val channels = linkedMapOf<String, ChannelLabel>()
    val active: Map<Slot, NotificationSpec>
        get() = _active

    /** Every post in order, including the ones a later post replaced. */
    val posts: List<Pair<Slot, NotificationSpec>>
        get() = _posts

    fun activeByTag(tag: String?): Map<Int, NotificationSpec> =
        _active.filterKeys { it.tag == tag }.mapKeys { it.key.id }

    /** A channel that exists with no label, as one left by an older version does. */
    fun seedChannel(id: String) {
        channelIds += id
    }

    fun block(channelId: String) {
        blocked += channelId
    }

    /** The user swiping a notification away. */
    fun dismiss(tag: String?, id: Int) {
        _active.remove(Slot(tag, id))
    }

    override fun notify(tag: String?, id: Int, spec: NotificationSpec) {
        val slot = Slot(tag, id)
        _active[slot] = spec
        _posts += slot to spec
    }

    /** Makes the first read after a [cancel] still list the cancelled notification, as the platform tray can. */
    var staleReadAfterCancel = false
    private var staleSnapshot: List<ActiveNotification>? = null

    override fun cancel(tag: String?, id: Int) {
        if (staleReadAfterCancel) staleSnapshot = activeNotifications()
        _active.remove(Slot(tag, id))
    }

    override fun cancelAll() = _active.clear()

    override fun activeNotifications(): List<ActiveNotification> {
        staleSnapshot?.let {
            staleSnapshot = null
            return it
        }
        return currentNotifications()
    }

    private fun currentNotifications(): List<ActiveNotification> = _active.map { (slot, spec) ->
        val latest =
            (spec.style as? StyleSpec.Messaging)
                ?.messages
                ?.lastOrNull { !it.historic }
                ?.let {
                    ActiveNotification.LatestMessage(it.person?.name, it.text)
                }
        ActiveNotification(slot.tag, slot.id, spec.group, spec.groupSummary, latest, spec.title, spec.text)
    }

    override fun isActive(tag: String?, id: Int) = Slot(tag, id) in _active

    override fun build(spec: NotificationSpec) = error("a platform notification cannot be built on the JVM")

    override fun notificationsEnabled() = enabled

    override fun isBlocked(channelId: String) = channelId in blocked

    override fun hasChannel(channelId: String) = channelId in channelIds

    override fun removeChannels(channelIds: List<String>) {
        this.channelIds -= channelIds.toSet()
        channels.keys.removeAll(channelIds.toSet())
    }

    override fun createGroups(groups: List<GroupLabel>) {
        groups.forEach { this.groups[it.spec] = it }
    }

    override fun createChannels(channels: List<ChannelLabel>) {
        channels.forEach {
            check(it.spec.group in groups) { "channel ${it.spec.id} needs group ${it.spec.group.id} to exist first" }
            channelIds += it.spec.id
            this.channels[it.spec.id] = it
        }
    }
}
