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
package org.meshtastic.core.testing.platform

import org.meshtastic.core.model.FirmwareUpdateNotice
import org.meshtastic.core.model.MeshBeaconOffer
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.Notification
import org.meshtastic.core.repository.PublicAlertNotice
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.Telemetry
import org.meshtastic.sdk.ConnectionState

/** Records every notification posted or cancelled. The `accepts*` flags stand in for a platform that declines. */
@Suppress("TooManyFunctions")
class FakeMeshNotificationManager : MeshNotificationManager {
    data class ClientPost(val notification: ClientNotification, val title: String, val severity: Notification.Type)

    data class MessagePost(
        val contactKey: String,
        val name: String,
        val message: String,
        val isBroadcast: Boolean,
        val channelName: String?,
        val isSilent: Boolean,
    )

    data class WaypointPost(
        val contactKey: String,
        val name: String,
        val message: String,
        val waypointId: Int,
        val isSilent: Boolean,
    )

    data class ReactionPost(
        val contactKey: String,
        val name: String,
        val emoji: String,
        val isBroadcast: Boolean,
        val channelName: String?,
        val isSilent: Boolean,
    )

    data class AlertPost(val contactKey: String, val name: String, val alert: String)

    data class NewNodePost(val node: Node, val title: String)

    data class LowBatteryPost(val node: Node, val isRemote: Boolean)

    val messagePosts = mutableListOf<MessagePost>()
    val waypointPosts = mutableListOf<WaypointPost>()
    val reactionPosts = mutableListOf<ReactionPost>()
    val alertPosts = mutableListOf<AlertPost>()
    val newNodePosts = mutableListOf<NewNodePost>()
    val lowBatteryPosts = mutableListOf<LowBatteryPost>()
    val cancelledMessages = mutableListOf<String>()
    val refreshedConversations = mutableListOf<String>()
    val transparentModeBlocked = mutableListOf<String>()

    /** Runs in every [updateMessageNotification] after it is recorded, so a test can assert state or hold it. */
    var onMessagePost: suspend (MessagePost) -> Unit = {}

    /** Answers [suppressClientNotificationModal]. */
    var suppressClientModal: (ClientNotification) -> Boolean = { false }

    var initChannelsCount = 0
        private set

    var acceptsFirmwareUpdate = true
    var acceptsReconnectBlocked = true

    val meshBeacons = mutableListOf<MeshBeaconOffer>()
    val newNodes = mutableListOf<Node>()
    val cancelledNewNodes = mutableListOf<Int>()
    val lowBatteryNotified = mutableListOf<Node>()
    val lowBatteryCancelled = mutableListOf<Int>()
    val clientPosts = mutableListOf<ClientPost>()
    val clearedClientNotifications = mutableListOf<ClientNotification>()
    val firmwareUpdateNotices = mutableListOf<FirmwareUpdateNotice>()
    val reconnectBlocked = mutableListOf<Pair<String, String>>()
    val publicAlertPosts = mutableListOf<PublicAlertNotice>()
    val cancelledPublicAlerts = mutableListOf<String>()
    val senderRequests = mutableListOf<Pair<String, String>>()
    var senderRequestCancelCount = 0
        private set

    var clearCount = 0
        private set

    override fun clearNotifications() {
        clearCount++
    }

    override fun initChannels() {
        initChannelsCount++
    }

    override fun updateServiceStateNotification(state: ConnectionState, telemetry: Telemetry?) = Unit

    override suspend fun updateMessageNotification(
        contactKey: String,
        name: String,
        message: String,
        isBroadcast: Boolean,
        channelName: String?,
        isSilent: Boolean,
    ) {
        val post = MessagePost(contactKey, name, message, isBroadcast, channelName, isSilent)
        messagePosts += post
        onMessagePost(post)
    }

    override suspend fun updateWaypointNotification(
        contactKey: String,
        name: String,
        message: String,
        waypointId: Int,
        isSilent: Boolean,
    ) {
        waypointPosts += WaypointPost(contactKey, name, message, waypointId, isSilent)
    }

    override suspend fun updateReactionNotification(
        contactKey: String,
        name: String,
        emoji: String,
        isBroadcast: Boolean,
        channelName: String?,
        isSilent: Boolean,
    ) {
        reactionPosts += ReactionPost(contactKey, name, emoji, isBroadcast, channelName, isSilent)
    }

    override suspend fun showAlertNotification(contactKey: String, name: String, alert: String) {
        alertPosts += AlertPost(contactKey, name, alert)
    }

    override suspend fun showPublicAlertNotification(notice: PublicAlertNotice) {
        publicAlertPosts += notice
    }

    override fun cancelPublicAlertNotification(key: String) {
        cancelledPublicAlerts += key
    }

    override suspend fun showAlertSenderRequestNotification(title: String, message: String, silent: Boolean) {
        senderRequests += title to message
        if (!silent) audibleSenderRequestCount++
    }

    var audibleSenderRequestCount = 0
        private set

    override fun cancelAlertSenderRequestNotification() {
        senderRequestCancelCount++
    }

    override suspend fun showTransparentModeSendBlocked(contactKey: String) {
        transparentModeBlocked += contactKey
    }

    override suspend fun showMeshBeaconNotification(offer: MeshBeaconOffer) {
        meshBeacons += offer
    }

    override suspend fun showNewNodeSeenNotification(node: Node, title: String) {
        newNodes += node
        newNodePosts += NewNodePost(node, title)
    }

    override fun cancelNewNodeNotification(nodeNum: Int) {
        cancelledNewNodes += nodeNum
    }

    override suspend fun notifyLowBattery(node: Node, isRemote: Boolean) {
        lowBatteryNotified += node
        lowBatteryPosts += LowBatteryPost(node, isRemote)
    }

    override fun cancelLowBatteryNotification(nodeNum: Int) {
        lowBatteryCancelled += nodeNum
    }

    override suspend fun showClientNotification(
        clientNotification: ClientNotification,
        title: String,
        severity: Notification.Type,
    ) {
        clientPosts += ClientPost(clientNotification, title, severity)
    }

    override fun clearClientNotification(clientNotification: ClientNotification) {
        clearedClientNotifications += clientNotification
    }

    override fun suppressClientNotificationModal(clientNotification: ClientNotification): Boolean =
        suppressClientModal(clientNotification)

    override suspend fun showFirmwareUpdateNotification(notice: FirmwareUpdateNotice): Boolean {
        if (acceptsFirmwareUpdate) firmwareUpdateNotices += notice
        return acceptsFirmwareUpdate
    }

    override suspend fun showReconnectBlockedNotification(title: String, message: String): Boolean {
        if (acceptsReconnectBlocked) reconnectBlocked += title to message
        return acceptsReconnectBlocked
    }

    override suspend fun cancelMessageNotification(contactKey: String) {
        cancelledMessages += contactKey
    }

    /** Recorded on its own: it does not fall through to [cancelMessageNotification] as the interface default does. */
    override suspend fun refreshConversationAfterReply(contactKey: String) {
        refreshedConversations += contactKey
    }
}
