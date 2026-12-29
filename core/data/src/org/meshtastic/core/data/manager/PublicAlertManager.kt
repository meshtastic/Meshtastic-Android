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
package org.meshtastic.core.data.manager

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.meshtastic.core.common.di.ServiceScope
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.alert.AlertBook
import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.core.model.alert.AlertLevel
import org.meshtastic.core.model.alert.AlertPacketInfo
import org.meshtastic.core.model.alert.AlertPoint
import org.meshtastic.core.model.alert.AlertReceipt
import org.meshtastic.core.model.alert.AlertSender
import org.meshtastic.core.model.alert.AlertSenderDecision
import org.meshtastic.core.model.alert.HeldAlert
import org.meshtastic.core.model.alert.PublicAlert
import org.meshtastic.core.model.alert.accept
import org.meshtastic.core.model.alert.acceptedAlerts
import org.meshtastic.core.model.alert.areaName
import org.meshtastic.core.model.alert.decodePublicAlert
import org.meshtastic.core.model.alert.eventName
import org.meshtastic.core.model.alert.expiresAt
import org.meshtastic.core.model.alert.forget
import org.meshtastic.core.model.alert.ignore
import org.meshtastic.core.model.alert.isActive
import org.meshtastic.core.model.alert.level
import org.meshtastic.core.model.alert.prune
import org.meshtastic.core.model.alert.receive
import org.meshtastic.core.model.alert.statusNote
import org.meshtastic.core.model.alert.toAlertGroups
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.repository.AlertSenderRequest
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PublicAlertNotice
import org.meshtastic.core.repository.PublicAlertPacketHandler
import org.meshtastic.core.repository.PublicAlertRepository
import org.meshtastic.core.repository.PublicAlertStore
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.StringResolver
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.public_alerts_request_body
import org.meshtastic.core.resources.public_alerts_request_body_many
import org.meshtastic.core.resources.public_alerts_request_title
import org.meshtastic.core.resources.unknown_username
import org.meshtastic.proto.MeshPacket

/**
 * Receives public alerts from the alert port, keeps them and the user's sender decisions through [PublicAlertStore],
 * and raises the notifications. Every change runs under one [Mutex], so the book, the saved copy and the notifications
 * stay in the order the packets arrived. The next expiry is one timer job, not a poll.
 */
@Suppress("TooManyFunctions")
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<PublicAlertRepository>())
@ContributesBinding(AppScope::class, binding = binding<PublicAlertPacketHandler>())
class PublicAlertManager(
    private val store: PublicAlertStore,
    private val nodeManager: NodeManager,
    private val packetRepository: Lazy<PacketRepository>,
    private val radioConfigRepository: RadioConfigRepository,
    private val serviceNotifications: MeshNotificationManager,
    private val radioInterfaceService: RadioInterfaceService,
    private val scope: ServiceScope,
    private val strings: StringResolver,
) : PublicAlertRepository,
    PublicAlertPacketHandler {

    private val mutex = Mutex()

    // Guarded by [mutex]. Loaded from the store before the first change.
    private var book = AlertBook()
    private var loaded = false
    private var expiryJob: Job? = null

    private var requestNoticeShown = false
    private var lastAudibleRequestAt = 0L

    private val alertsState = MutableStateFlow<List<AlertGroup>>(emptyList())
    private val requestsState = MutableStateFlow<List<AlertSenderRequest>>(emptyList())
    private val sendersState = MutableStateFlow<List<AlertSender>>(emptyList())

    override val alerts: StateFlow<List<AlertGroup>> = alertsState.asStateFlow()
    override val requests: StateFlow<List<AlertSenderRequest>> = requestsState.asStateFlow()
    override val senders: StateFlow<List<AlertSender>> = sendersState.asStateFlow()

    init {
        // Shows the alerts saved before this start; the next expiry is scheduled from them.
        scope.launch {
            mutex.withLock {
                ensureLoaded()
                publish(book, nowSeconds)
            }
        }
    }

    @Suppress("ReturnCount")
    override fun handlePublicAlert(
        packet: MeshPacket,
        dataPacket: DataPacket,
        myNodeNum: Int,
        session: RadioSessionContext,
    ) {
        if (packet.from == myNodeNum) return
        val alert = dataPacket.bytes?.let { decodePublicAlert(it) }
        if (alert == null) {
            Logger.w { "Dropped a public alert packet that did not decode" }
            return
        }
        radioInterfaceService.launchSessionWork(scope, session) {
            if (nodeManager.nodeDBbyNodeNum[packet.from]?.isIgnored == true) return@launchSessionWork
            val info = packetInfo(packet, dataPacket)
            val position = ownPosition(myNodeNum)
            change(
                update = { current, _ -> current.receive(alert, info, position) },
                notify = { receipt, current, now -> notifyReceipt(receipt, current, now) },
            )
        }
    }

    override fun accept(nodeNum: Int, allowUnverifiedEmergency: Boolean) {
        scope.launch {
            change(
                update = { current, now ->
                    current.accept(nodeNum, publicKeyOf(nodeNum), allowUnverifiedEmergency, now)
                },
                notify = { keys, current, now -> keys.forEach { showGroup(it, silent = false, current, now) } },
            )
        }
    }

    override fun ignore(nodeNum: Int) {
        scope.launch { change(update = { current, _ -> current.ignore(nodeNum) to Unit }) }
    }

    override fun forget(nodeNum: Int) {
        scope.launch { change(update = { current, _ -> current.forget(nodeNum) to Unit }) }
    }

    override fun setAllowUnverifiedEmergency(nodeNum: Int, allowed: Boolean) {
        scope.launch {
            change(
                update = { current, _ ->
                    val sender = current.senders[nodeNum]
                    val updated = sender?.copy(allowUnverifiedEmergency = allowed)
                    val next =
                        if (updated == null) current else current.copy(senders = current.senders + (nodeNum to updated))
                    next to Unit
                },
            )
        }
    }

    override suspend fun hasAlertForText(senderNum: Int, packetId: Int): Boolean = mutex.withLock {
        ensureLoaded()
        val now = nowSeconds
        packetId != 0 &&
            book.acceptedAlerts().any {
                it.senderNum == senderNum && it.alert.textId == packetId && it.notified && it.isActive(now)
            }
    }

    private suspend fun ensureLoaded() {
        if (loaded) return
        book = AlertBook(senders = store.loadSenders().associateBy { it.nodeNum }, alerts = store.loadAlerts())
        // The last run may have left its notice showing for a sender still waiting.
        requestNoticeShown = book.senders.values.any { it.decision == AlertSenderDecision.Undecided }
        loaded = true
    }

    /** Applies [update] under the lock, republishes, runs [notify] and saves last, so a failed save can't hide it. */
    private suspend fun <T> change(
        update: (AlertBook, Long) -> Pair<AlertBook, T>,
        notify: suspend (T, AlertBook, Long) -> Unit = { _, _, _ -> },
    ) {
        mutex.withLock {
            ensureLoaded()
            val now = nowSeconds
            val (next, result) = update(book.prune(now), now)
            val previous = book
            book = next
            publish(next, now)
            notify(result, next, now)
            safeCatching {
                if (next.senders != previous.senders) store.saveSenders(next.senders.values.toList())
                if (next.alerts != previous.alerts) store.saveAlerts(next.alerts)
            }
                .onFailure { Logger.e(it) { "Saving public alerts failed" } }
        }
    }

    private suspend fun publish(current: AlertBook, now: Long) {
        val groups = current.acceptedAlerts().toAlertGroups(now)
        val previousKeys = alertsState.value.map { it.key }
        alertsState.value = groups
        previousKeys
            .filter { key -> groups.none { it.key == key } }
            .forEach { serviceNotifications.cancelPublicAlertNotification(it) }
        val requests = requestsOf(current, now)
        requestsState.value = requests
        sendersState.value =
            current.senders.values.filter { it.decision != AlertSenderDecision.Undecided }.sortedBy { it.nodeNum }
        if (requests.isEmpty() && requestNoticeShown) {
            requestNoticeShown = false
            serviceNotifications.cancelAlertSenderRequestNotification()
        }
        scheduleExpiry(current, now)
    }

    private fun requestsOf(current: AlertBook, now: Long): List<AlertSenderRequest> = current.senders.values
        .filter { it.decision == AlertSenderDecision.Undecided }
        .sortedBy { it.nodeNum }
        .mapNotNull { sender ->
            current.alerts
                .filter { it.senderNum == sender.nodeNum && it.isActive(now) }
                .maxByOrNull { it.alert.revision }
                ?.let { AlertSenderRequest(sender, it) }
        }

    /** One job for the next moment an active alert ends. Publishing again replaces it. */
    private fun scheduleExpiry(current: AlertBook, now: Long) {
        expiryJob?.cancel()
        expiryJob = null
        val next = current.alerts.filter { it.isActive(now) }.minOfOrNull { it.expiresAt() } ?: return
        expiryJob = scope.launch {
            // A sleeping phone stops the delay but not the clock, so check the clock at least every minute.
            while (nowSeconds < next) delay(minOf(next - nowSeconds, MAX_WAIT_SECONDS) * MILLIS_PER_SECOND)
            // Cleared under the lock, so the publish this pass triggers doesn't cancel this job.
            change(
                update = { snapshot, _ ->
                    expiryJob = null
                    snapshot to Unit
                },
            )
        }
    }

    private suspend fun notifyReceipt(receipt: AlertReceipt, current: AlertBook, now: Long) {
        when (receipt) {
            is AlertReceipt.AskSender -> if (receipt.firstTime) postRequestNotice(receipt.nodeNum)

            is AlertReceipt.Show -> showGroup(receipt.groupKey, receipt.silent, current, now)

            is AlertReceipt.Removed -> serviceNotifications.cancelPublicAlertNotification(receipt.groupKey)

            AlertReceipt.Dropped,
            AlertReceipt.Stored,
            -> Unit
        }
    }

    /** One request notice for every undecided sender, replacing the last one. A silenced sender posts nothing. */
    private suspend fun postRequestNotice(nodeNum: Int) {
        val requests = requestsState.value
        if (requests.isEmpty() || silenced(nodeNum)) return
        val single = requests.singleOrNull()
        val message =
            if (single == null) {
                strings.resolve(Res.string.public_alerts_request_body_many)
            } else {
                strings.resolve(
                    Res.string.public_alerts_request_body,
                    senderName(single.sender.nodeNum),
                    single.newest.alert.eventName().text(),
                )
            }
        // Anyone can send from a new node number, so a run of them must not keep the phone ringing.
        val now = nowSeconds
        val silent = now - lastAudibleRequestAt < REQUEST_SOUND_INTERVAL_SECONDS
        if (!silent) lastAudibleRequestAt = now
        serviceNotifications.showAlertSenderRequestNotification(
            strings.resolve(Res.string.public_alerts_request_title),
            message,
            silent,
        )
        requestNoticeShown = true
    }

    /** Notifies about the group [key] when it is still active and has a copy from a sender that isn't silenced. */
    private suspend fun showGroup(key: String, silent: Boolean, current: AlertBook, now: Long) {
        // A muted sender's copy must not hold back, or stand in for, one from a sender that isn't muted.
        val heard = current.acceptedAlerts().filterNot { silenced(it.senderNum) }
        val group = heard.toAlertGroups(now).firstOrNull { it.key == key } ?: return
        val level = group.level(current.senders[group.shown.senderNum])
        val quiet = silent || (level != AlertLevel.Emergency && textAlreadyNotified(group.shown))
        serviceNotifications.showPublicAlertNotification(noticeFor(group, level, quiet, now))
    }

    private suspend fun noticeFor(
        group: AlertGroup,
        level: AlertLevel,
        silent: Boolean,
        now: Long,
    ): PublicAlertNotice {
        val alert: PublicAlert = group.shown.alert
        val body =
            listOfNotNull(
                alert.areaName().text(),
                alert.statusNote()?.text(),
                alert.text.takeIf { it.isNotBlank() },
            )
                .joinToString("\n")
        return PublicAlertNotice(
            key = group.key,
            title = alert.eventName().text(),
            body = body,
            level = level,
            silent = silent,
            endsInSeconds = group.expiresAt - now,
        )
    }

    /** True when the sender's plain-text copy already notified. One in a muted conversation did not. */
    @Suppress("ReturnCount")
    private suspend fun textAlreadyNotified(held: HeldAlert): Boolean {
        val textId = held.alert.textId
        if (textId == 0) return false
        val senderId = nodeManager.toNodeID(held.senderNum)
        val text = packetRepository.value.findPacketsWithId(textId).firstOrNull { it.from == senderId } ?: return false
        val contact = if (text.to == NodeAddress.ID_BROADCAST) text.to else senderId
        return !packetRepository.value.getContactSettings("${text.channel}$contact").isMuted
    }

    private suspend fun packetInfo(packet: MeshPacket, dataPacket: DataPacket): AlertPacketInfo {
        val channelSet = radioConfigRepository.channelSetFlow.firstOrNull()
        val authenticates =
            packet.pki_encrypted || channelSet?.settings?.getOrNull(dataPacket.channel)?.use_aead == true
        return AlertPacketInfo(
            senderNum = packet.from,
            signed = dataPacket.xeddsaSigned,
            channelAuthenticates = authenticates,
            viaMqtt = dataPacket.viaMqtt,
            publicKey = publicKeyOf(packet.from),
            receivedAt = nowSeconds,
            senderMuted = silenced(packet.from),
        )
    }

    private fun publicKeyOf(nodeNum: Int): String {
        val node = nodeManager.nodeDBbyNodeNum[nodeNum] ?: return ""
        val key = node.publicKey ?: node.user.public_key
        return if (key.size > 0) key.base64() else ""
    }

    /** Our own position, only when it is a real fix. */
    private fun ownPosition(myNodeNum: Int): AlertPoint? = nodeManager.nodeDBbyNodeNum[myNodeNum]
        ?.takeIf { it.validPosition != null }
        ?.let { AlertPoint(it.latitude, it.longitude) }

    private fun silenced(nodeNum: Int): Boolean = nodeManager.nodeDBbyNodeNum[nodeNum]?.let { node ->
        node.isMuted || node.isIgnored
    } == true

    private suspend fun senderName(nodeNum: Int): String =
        nodeManager.nodeDBbyNodeNum[nodeNum]?.effectiveLongName?.takeIf { it.isNotBlank() }
            ?: strings.resolve(Res.string.unknown_username)

    /** Resolves through [strings], so host tests get resource keys instead of compose lookups. */
    private suspend fun UiText.text(): String = when (this) {
        is UiText.DynamicString -> value
        is UiText.Resource -> strings.resolve(res, *args)
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1000L
        const val MAX_WAIT_SECONDS = 60L
        const val REQUEST_SOUND_INTERVAL_SECONDS = 15L * 60
    }
}
