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

import android.content.Context
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.Channel
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.nodeColorsFromNum
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.unknown_username
import org.meshtastic.proto.ChannelSet
import java.util.concurrent.ConcurrentHashMap

/**
 * Single owner of the dynamic conversation shortcuts that link Meshtastic conversations to their notifications.
 *
 * Publishing lives here in `core:service` (rather than in a feature module) so that shortcuts exist whenever the mesh
 * service is running — not only during an Android Auto session. This is what lets [MeshNotificationManagerImpl] attach
 * `setShortcutId`/`setLocusId` to message notifications so Android ranks them in the shade's Conversations section and
 * surfaces them to Android Auto/Wear.
 *
 * Two publishing paths, both keyed by `contactKey`:
 * - [startObserving] keeps a full set of DM + channel shortcuts in sync with the database for the service lifetime.
 * - [ensureConversationShortcut] publishes a single shortcut on demand when a notification is about to reference one
 *   that the observer has not emitted yet (e.g. the very first message of a brand-new conversation).
 */
@SingleIn(AppScope::class)
class ConversationShortcutPublisher
internal constructor(
    private val sink: ShortcutSink,
    private val strings: NotificationText,
    private val nodeRepository: NodeRepository,
    private val packetRepository: PacketRepository,
    private val radioConfigRepository: RadioConfigRepository,
    private val dispatchers: CoroutineDispatchers,
) {

    @Inject
    constructor(
        context: Context,
        nodeRepository: NodeRepository,
        packetRepository: PacketRepository,
        radioConfigRepository: RadioConfigRepository,
        dispatchers: CoroutineDispatchers,
    ) : this(
        sink = AndroidShortcutSink(context),
        strings = ComposeNotificationText,
        nodeRepository = nodeRepository,
        packetRepository = packetRepository,
        radioConfigRepository = radioConfigRepository,
        dispatchers = dispatchers,
    )

    private var observeJob: Job? = null

    /**
     * On-demand shortcut ids published ahead of the observed contacts snapshot (a brand-new conversation's first
     * notification). Protected from pruning until a snapshot includes them, so [publishShortcuts] can't sever a live
     * notification's shortcut link during the window before the flow catches up.
     */
    private val pendingOnDemandIds = ConcurrentHashMap.newKeySet<String>()

    fun startObserving(scope: CoroutineScope) {
        observeJob?.cancel()
        observeJob =
            // The caller's scope may be Main-bound (MeshService); shortcut publishing does ShortcutManager IPC and
            // rasterizes avatar bitmaps on every recency-affecting DB change, so keep it off the Main thread.
            scope.launch(dispatchers.io) {
                // Combine the message DB (recency + DM peers) with the channel config (names). Ranking both by
                // last-activity time lets launchers / Android Auto surface the *recently active* conversations first
                // (the shortcut display cap is small), instead of an arbitrary slice of stale channels.
                // DM labels come from the node's display name, so a rename alone has to republish too.
                val displayNames =
                    nodeRepository.nodeDBbyNum
                        .map { db -> db.mapValues { it.value.displayName } }
                        .distinctUntilChanged()
                combine(packetRepository.getContacts(), radioConfigRepository.channelSetFlow, displayNames) {
                        contacts,
                        channelSet,
                        names,
                    ->
                    rankConversationsByRecency(contacts, channelSet) to names
                }
                    .distinctUntilChanged()
                    .collect { (conversations, _) -> publishShortcuts(conversations) }
            }
    }

    private fun rankConversationsByRecency(
        contacts: Map<String, DataPacket>,
        channelSet: ChannelSet,
    ): List<Conversation> {
        val lora = channelSet.lora_config ?: Channel.default.loraConfig
        val dms =
            contacts.entries
                // DM contacts are those whose key does NOT contain the broadcast ID.
                .filter { (key, _) -> !key.contains(NodeAddress.ID_BROADCAST) }
                .map { (key, packet) -> Conversation.Dm(key, packet.from.orEmpty(), packet.time) }
        val channels =
            channelSet.settings.mapIndexedNotNull { index, settings ->
                if (index == 0 || settings.name.isNotEmpty()) {
                    val contactKey = "$index${NodeAddress.ID_BROADCAST}"
                    // Effective name: an empty primary shows its modem-preset name ("LongFast", …). Recency comes from
                    // the channel's broadcast contact entry, if any.
                    Conversation.Channel(
                        contactKey,
                        index,
                        Channel(settings, lora).name,
                        contacts[contactKey]?.time ?: 0L,
                    )
                } else {
                    null
                }
            }
        // Most recently active first; conversations with no messages (time 0) sort last.
        return (dms + channels).sortedByDescending { it.time }
    }

    fun stopObserving() {
        observeJob?.cancel()
        observeJob = null
    }

    private suspend fun publishShortcuts(conversations: List<Conversation>) {
        val limit = sink.maxShortcuts()
        // rank == list position, so the most recent conversation is rank 0 and shown first.
        val shortcuts =
            conversations.take(limit).mapIndexedNotNull { rank, conversation ->
                when (conversation) {
                    is Conversation.Dm -> buildDmShortcut(conversation, rank)
                    is Conversation.Channel -> buildChannelShortcut(conversation, rank)
                }
            }

        try {
            val currentKeys = shortcuts.map { it.id }.toSet()
            // The snapshot now covers these conversations; normal pruning applies to them from here on.
            pendingOnDemandIds.removeAll(currentKeys)
            val stale = sink.dynamicIds().filter { it !in currentKeys && it !in pendingOnDemandIds }
            if (stale.isNotEmpty()) {
                sink.remove(stale)
            }
            for (shortcut in shortcuts) {
                sink.push(shortcut)
            }
            Logger.d(tag = TAG) { "Published ${shortcuts.size} conversation shortcuts (recency-ranked)" }
        } catch (e: IllegalArgumentException) {
            Logger.e(tag = TAG, throwable = e) { "Failed to publish conversation shortcuts" }
        } catch (e: IllegalStateException) {
            Logger.e(tag = TAG, throwable = e) { "Failed to publish conversation shortcuts" }
        }
    }

    private suspend fun buildDmShortcut(dm: Conversation.Dm, rank: Int): ShortcutSpec {
        val node = nodeRepository.nodeDBbyNum.value.values.find { it.user.id == dm.userId }
        // Android Auto and the shade title a conversation by its shortLabel, so both labels carry the full node name
        // and the short name goes on the avatar. Fall back to a localized generic name when node metadata is missing:
        // the raw contactKey is a user-traceable identifier and must stay confined to internal ids and deep-link
        // metadata (privacy-first convention).
        val shortName = node?.user?.short_name?.takeIf { it.isNotBlank() }
        val longName = node?.effectiveLongName?.takeIf { it.isNotBlank() }
        val label = longName ?: shortName ?: strings.string(Res.string.unknown_username)

        // A node-colored pill avatar showing the short name identifies the person and matches the in-app node chip.
        // Set it on the shortcut itself (not just the Person) so launchers/Android Auto render it instead of a generic
        // head silhouette.
        val icon = node?.let {
            val (foregroundColor, backgroundColor) = nodeColorsFromNum(it.num)
            AvatarSpec(shortName ?: label, backgroundColor, foregroundColor, AvatarKind.Label)
        }
        val person =
            PersonSpec(
                name = label,
                key = dm.contactKey,
                // Favorite nodes feed the system's conversation-priority ranking.
                important = node?.isFavorite == true,
                avatar = icon,
            )
        return ShortcutSpec(id = dm.contactKey, label = label, rank = rank, person = person)
    }

    private fun buildChannelShortcut(channel: Conversation.Channel, rank: Int): ShortcutSpec {
        // channel.name is the effective name and never empty: Channel.name resolves an empty settings.name to the
        // modem-preset display name (or "Custom" for non-preset configs), so no fallback placeholder is needed.
        val channelName = channel.name
        // A black rounded-square badge with the channel number visually separates channels from the node-colored DM
        // pills.
        val person =
            PersonSpec(name = channelName, key = "channel-${channel.index}", avatar = channelIcon(channel.index))
        return ShortcutSpec(id = channel.contactKey, label = channelName, rank = rank, person = person)
    }

    /** Black chip with a white channel [index] — a consistent, uncolored channel marker. */
    private fun channelIcon(index: Int) = AvatarSpec(index.toString(), BLACK, WHITE, AvatarKind.ChannelBadge)

    /**
     * Ensures a long-lived conversation shortcut exists for [contactKey] before a notification references it. A no-op
     * when [startObserving] has already published the shortcut; otherwise publishes a minimal one so the notification's
     * `setShortcutId`/`setLocusId` resolve immediately (the observer replaces it with a richer version on its next
     * emission).
     */
    suspend fun ensureConversationShortcut(contactKey: String, displayName: String) {
        // Protect this conversation from the observer's pruning until a contacts snapshot includes it.
        pendingOnDemandIds += contactKey
        val alreadyPublished = sink.dynamicIds().any { it == contactKey }
        if (alreadyPublished) return
        // A shortcut needs a non-blank short label. On-demand callers derive the name from packet metadata that can be
        // empty (an unnamed node, or a reaction that arrives before the NodeDB knows the sender), so fall back to the
        // same localized placeholder the observer uses rather than letting the push throw.
        val label = displayName.takeIf { it.isNotBlank() } ?: strings.string(Res.string.unknown_username)
        // Match the styling the observer will republish so there is no generic-head flash: rounded channel badge with
        // its number, or a circular initial for a DM. Color is derived from the key (the node object may not be known
        // yet at on-demand time).
        val isChannel = contactKey.contains(NodeAddress.ID_BROADCAST)
        val icon =
            if (isChannel) {
                channelIcon(contactKey.substringBefore(NodeAddress.ID_BROADCAST).toIntOrNull() ?: 0)
            } else {
                val (foregroundColor, backgroundColor) = nodeColorsFromNum(contactKey.hashCode())
                AvatarSpec(label, backgroundColor, foregroundColor, AvatarKind.Initial)
            }
        val person = PersonSpec(name = label, key = contactKey, avatar = icon)
        // The push enforces the shortcut builder's invariants, so it stays inside the guard: an escaping throw here
        // cancels the caller's coroutine and drops the notification it was about to post.
        try {
            sink.push(ShortcutSpec(id = contactKey, label = label, rank = null, person = person))
        } catch (e: IllegalArgumentException) {
            // Don't log the contactKey: node/channel identifiers are user-traceable (privacy-first convention).
            Logger.e(tag = TAG, throwable = e) { "Failed to publish on-demand shortcut" }
        } catch (e: IllegalStateException) {
            Logger.e(tag = TAG, throwable = e) { "Failed to publish on-demand shortcut" }
        }
    }

    /** A publishable conversation with its last-activity [time], used to rank shortcuts by recency. */
    private sealed interface Conversation {
        val contactKey: String
        val time: Long

        data class Dm(override val contactKey: String, val userId: String, override val time: Long) : Conversation

        data class Channel(override val contactKey: String, val index: Int, val name: String, override val time: Long) :
            Conversation
    }

    companion object {
        private const val TAG = "ConversationShortcuts"
        private val BLACK = 0xFF000000.toInt()
        private val WHITE = 0xFFFFFFFF.toInt()
    }
}
