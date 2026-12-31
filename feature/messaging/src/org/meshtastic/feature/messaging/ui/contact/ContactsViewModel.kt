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
package org.meshtastic.feature.messaging.ui.contact

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.model.Contact
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.hasDirectMessagePath
import org.meshtastic.core.model.isBroadcast
import org.meshtastic.core.model.isFromLocal
import org.meshtastic.core.model.isLicensedLocal
import org.meshtastic.core.model.util.getChannel
import org.meshtastic.core.model.util.isRadioMuted
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.core.ui.viewmodel.safeLaunch
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.feature.messaging.image.ImageDraftStore
import org.meshtastic.feature.messaging.image.NoImageDrafts
import org.meshtastic.feature.messaging.image.deleteDrafts
import org.meshtastic.proto.ChannelSet
import kotlin.collections.map as collectionsMap

@AssistedInject
class ContactsViewModel(
    @Assisted private val savedStateHandle: SavedStateHandle,
    private val nodeRepository: NodeRepository,
    private val packetRepository: PacketRepository,
    private val snackbarManager: SnackbarManager,
    radioConfigRepository: RadioConfigRepository,
    connectionStateProvider: ConnectionStateProvider,
    private val radioPrefs: RadioPrefs,
    private val imageDrafts: ImageDraftStore = NoImageDrafts(),
) : ViewModel() {
    @AssistedFactory
    @ViewModelAssistedFactoryKey(ContactsViewModel::class)
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ViewModelAssistedFactory {
        override fun create(extras: CreationExtras): ContactsViewModel = create(extras.createSavedStateHandle())

        fun create(savedStateHandle: SavedStateHandle): ContactsViewModel
    }

    val ourNodeInfo = nodeRepository.ourNodeInfo

    private val collapsedSectionsCsv = savedStateHandle.getStateFlow(KEY_COLLAPSED_SECTIONS, "")

    /** Collapsed conversation-list section keys (see [ContactSection]), persisted across process death. */
    val collapsedSections: StateFlow<Set<String>> =
        collapsedSectionsCsv.map { it.toSectionSet() }.stateInWhileSubscribed(initialValue = emptySet())

    fun toggleSectionCollapse(sectionKey: String) {
        // Read the authoritative saved value, not collapsedSections.value (which is emptySet when unsubscribed).
        val current = collapsedSectionsCsv.value.toSectionSet()
        val updated = if (sectionKey in current) current - sectionKey else current + sectionKey
        savedStateHandle[KEY_COLLAPSED_SECTIONS] = updated.joinToString(",")
    }

    val connectionState = connectionStateProvider.connectionState

    val unreadCountTotal = packetRepository.getUnreadCountTotal().stateInWhileSubscribed(0)

    val channels =
        radioConfigRepository.channelSetFlow.stateInWhileSubscribed(initialValue = ChannelSet.Builder().build())

    // Combine node info and myId to reduce argument count in subsequent combines
    private val identityFlow: Flow<Pair<MyNodeInfo?, String?>> =
        combine(nodeRepository.myNodeInfo, nodeRepository.myId) { info, id -> Pair(info, id) }

    /**
     * Node numbers we hold a public key for. Narrowed to a set and de-duplicated on purpose: the contact list has to
     * recompute when a key arrives, but observing the whole node DB would rebuild it on every position and telemetry
     * packet.
     */
    private val keyedNodeNums: Flow<Set<Int>> =
        nodeRepository.nodeDBbyNum
            .map { db -> db.values.filter { it.hasPKC }.mapTo(mutableSetOf()) { node -> node.num } }
            .distinctUntilChanged()

    /** Local display names by node number, so a rename recomputes the list without observing the whole node DB. */
    private val displayNames: Flow<Map<Int, String>> =
        nodeRepository.nodeDBbyNum.map { db -> db.mapValues { (_, node) -> node.displayName } }.distinctUntilChanged()

    /** Whether our own node is licensed; a licensed radio sends direct messages on the channel without a key. */
    private val localIsLicensed: Flow<Boolean> =
        nodeRepository.ourNodeInfo.map { it.isLicensedLocal }.distinctUntilChanged()

    private val nodeProjection: Flow<Boolean> =
        combine(keyedNodeNums, displayNames, localIsLicensed) { _, _, licensed -> licensed }

    /**
     * Flat contact list (channels + DMs) with empty-channel placeholders merged in, consumed by both ContactsScreen and
     * ShareScreen. ContactsScreen groups it into collapsible Channels/DirectMessages sections at render time.
     */
    val contactList =
        combine(
            identityFlow,
            packetRepository.getContacts(),
            channels,
            packetRepository.getContactSettings(),
            nodeProjection,
        ) { identity, contacts, channelSet, settings, projection ->
            val localIsLicensed = projection
            val (myNodeInfo, _) = identity
            val myNodeNum = myNodeInfo?.myNodeNum ?: return@combine emptyList<Contact>()
            // Add empty channel placeholders (always show Broadcast contacts, even when empty)
            val placeholder =
                (0 until channelSet.settings.size).associate { ch ->
                    val contactKey = ContactKey.broadcast(ch).value
                    val data = DataPacket(bytes = null, dataType = 1, time = 0L, channel = ch)
                    contactKey to data
                }

            (contacts + (placeholder - contacts.keys)).entries.collectionsMap { entry ->
                val contactKey = entry.key
                val packetData = entry.value
                // Determine if this is my message (originated on this device)
                val fromLocal = packetData.isFromLocal(myNodeNum)
                val toBroadcast = packetData.isBroadcast
                // A retired conversation's channel has left the radio. Its rows keep the index they were retired
                // from, so labelling it by slot would name whichever channel took the slot over.
                val isRetired = ContactKey(contactKey).isRetired

                // grab usernames from NodeInfo
                val userId = if (fromLocal) packetData.to else packetData.from
                val user = nodeRepository.getUser(userId ?: NodeAddress.ID_BROADCAST)
                val node = nodeRepository.getNode(userId ?: NodeAddress.ID_BROADCAST)

                val shortName = user.short_name
                val longName =
                    when {
                        isRetired -> settings[contactKey]?.displayName.orEmpty()

                        toBroadcast ->
                            channelSet.getChannel(packetData.channel)?.name ?: "Channel ${packetData.channel}"

                        else -> node.effectiveLongName
                    }

                Contact(
                    contactKey = contactKey,
                    shortName =
                    when {
                        isRetired -> longName.take(RETIRED_SHORT_NAME_LENGTH)
                        toBroadcast -> packetData.channel.toString()
                        else -> shortName
                    },
                    longName = longName,
                    lastMessageTime = if (packetData.time != 0L) packetData.time else null,
                    lastMessageText = if (fromLocal) packetData.text else "$shortName: ${packetData.text}",
                    unreadCount = packetRepository.getUnreadCount(contactKey),
                    messageCount = packetRepository.getMessageCount(contactKey),
                    isMuted = settings[contactKey]?.isMuted == true,
                    draft = settings[contactKey]?.draft.orEmpty(),
                    isPinned = settings[contactKey]?.pinned == true,
                    // Threads we cannot send to stay in the list (never hide a conversation) but are flagged. A
                    // retired channel has no slot at all, so nothing can be sent there either.
                    isUnmessageable =
                    isRetired ||
                        (user.is_unmessagable ?: false) ||
                        (!toBroadcast && !node.hasDirectMessagePath(localIsLicensed)),
                    isRetired = isRetired,
                    isRadioMuted = channelSet.isRadioMuted(contactKey),
                    nodeColors =
                    if (!toBroadcast) {
                        node.colors
                    } else {
                        null
                    },
                )
            }
        }
            .stateInWhileSubscribed(initialValue = emptyList())

    fun getNode(userId: String?) = nodeRepository.getNode(userId ?: NodeAddress.ID_BROADCAST)

    fun deleteContacts(contacts: List<String>) = safeLaunch(context = ioDispatcher, tag = "deleteContacts") {
        packetRepository.deleteContacts(contacts)
        imageDrafts.deleteDrafts(radioPrefs, contacts)
    }

    fun markAllAsRead() =
        safeLaunch(context = ioDispatcher, tag = "markAllAsRead") { packetRepository.clearAllUnreadCounts() }

    fun setMuteUntil(contacts: List<String>, until: Long) =
        safeLaunch(context = ioDispatcher, tag = "setMuteUntil") { packetRepository.setMuteUntil(contacts, until) }

    fun showSnackbar(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) =
        snackbarManager.showSnackbar(message = message, actionLabel = actionLabel, onAction = onAction)

    fun setPinned(contacts: List<String>, pinned: Boolean) =
        safeLaunch(context = ioDispatcher, tag = "setPinned") { packetRepository.setPinned(contacts, pinned) }

    fun markUnread(contacts: List<String>) = safeLaunch(context = ioDispatcher, tag = "markUnread") {
        contacts.forEach { packetRepository.markContactUnread(it) }
    }

    fun getContactSettings() = packetRepository.getContactSettings()

    fun setContactFilteringDisabled(contactKey: String, disabled: Boolean) {
        safeLaunch(context = ioDispatcher, tag = "setContactFilteringDisabled") {
            packetRepository.setContactFilteringDisabled(contactKey, disabled)
        }
    }

    /**
     * Get the total message count for a list of contact keys. This queries the repository directly, so it works even if
     * a contact isn't currently loaded in the list.
     */
    suspend fun getTotalMessageCount(contactKeys: List<String>): Int = if (contactKeys.isEmpty()) {
        0
    } else {
        contactKeys.sumOf { contactKey -> packetRepository.getMessageCount(contactKey) }
    }

    companion object {
        private const val KEY_COLLAPSED_SECTIONS = "collapsed_contact_sections"

        /** A retired channel has no slot number to show as an avatar, so its name is abbreviated instead. */
        private const val RETIRED_SHORT_NAME_LENGTH = 4
    }
}

private fun String.toSectionSet(): Set<String> = split(",").filter { it.isNotEmpty() }.toSet()

/** The two conversation-list sections a [Contact] is grouped into. */
enum class ContactSection(val key: String) {
    CHANNELS("channels"),
    DIRECT_MESSAGES("direct_messages"),
}

/**
 * Channel/broadcast contact keys carry a leading channel-digit prefix (e.g. `"0^all"`); DM keys don't. A retired
 * channel still ends `^all`, so it stays with the channels it used to be one of.
 */
fun Contact.section(): ContactSection =
    if (contactKey.getOrNull(1) == '^' || contactKey.endsWith("^all") || contactKey.endsWith("^broadcast")) {
        ContactSection.CHANNELS
    } else {
        ContactSection.DIRECT_MESSAGES
    }
