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
@file:Suppress("TooManyFunctions")

package org.meshtastic.core.model.alert

private const val DAY_SECONDS = 24L * 60 * 60
private const val MAX_HELD_PER_SENDER = 32
private const val MAX_HELD_PER_UNDECIDED = 8
private const val MAX_UNDECIDED_SENDERS = 16

/** Everything the app knows about alert senders and their copies. Pure state; the repository persists it. */
data class AlertBook(val senders: Map<Int, AlertSender> = emptyMap(), val alerts: List<HeldAlert> = emptyList())

sealed interface AlertReceipt {
    data object Dropped : AlertReceipt

    data class AskSender(val nodeNum: Int, val firstTime: Boolean) : AlertReceipt

    data class Show(val groupKey: String, val silent: Boolean) : AlertReceipt

    data class Removed(val groupKey: String) : AlertReceipt

    data object Stored : AlertReceipt
}

/** Takes one arrived alert. Returns the new book and what the app should do about it. */
@Suppress("ReturnCount")
fun AlertBook.receive(
    alert: PublicAlert,
    packet: AlertPacketInfo,
    position: AlertPoint?,
): Pair<AlertBook, AlertReceipt> {
    val num = packet.senderNum
    val prior = senders[num] ?: AlertSender(nodeNum = num)
    if (prior.decision == AlertSenderDecision.Ignored) return this to AlertReceipt.Dropped
    val keyChanged =
        prior.decision == AlertSenderDecision.Accepted &&
            prior.publicKey.isNotEmpty() &&
            packet.publicKey.isNotEmpty() &&
            packet.publicKey != prior.publicKey
    val base = if (keyChanged) copy(alerts = alerts.filterNot { it.senderNum == num }) else this
    var sender =
        if (keyChanged) {
            prior.copy(
                decision = AlertSenderDecision.Undecided,
                publicKey = "",
                hasSigned = false,
                allowUnverifiedEmergency = false,
                keyChanged = true,
            )
        } else {
            prior
        }
    if (sender.hasSigned && !packet.signed && !packet.channelAuthenticates) return this to AlertReceipt.Dropped
    // Anyone on an authenticated channel can use this node number, so an unsigned copy never changes a signed one.
    if (!packet.signed && base.holdsVerified(num, alert.alertId)) return this to AlertReceipt.Dropped
    if (sender.publicKey.isEmpty() && packet.publicKey.isNotEmpty()) sender = sender.copy(publicKey = packet.publicKey)
    if (packet.signed) sender = sender.copy(hasSigned = true)
    sender = sender.copy(lastHeard = packet.receivedAt)
    val room =
        if (base.senders[num] == null && base.undecidedCount() >= MAX_UNDECIDED_SENDERS) {
            base.evictUndecided(packet.receivedAt) ?: return this to AlertReceipt.Dropped
        } else {
            base
        }
    // A forged unsigned copy with a huge revision would otherwise block every signed one after it.
    val trusted = if (packet.signed) room.dropUnverified(num, alert.alertId) else room
    if (trusted.hasCancelledEverythingUpTo(num, alert)) return trusted.withSender(sender) to AlertReceipt.Dropped
    return trusted.cancelOtherStatuses(num, alert, packet.receivedAt).storeCopy(alert, packet, position, sender)
}

/** A cancellation may leave the status out, and then it ends every copy of the alert whatever its status. */
private val PublicAlert.cancelsEveryStatus: Boolean
    get() = cancelled && status == AlertStatus.Unspecified

private fun AlertBook.hasCancelledEverythingUpTo(nodeNum: Int, alert: PublicAlert): Boolean = alerts.any {
    it.senderNum == nodeNum &&
        it.alert.alertId == alert.alertId &&
        it.alert.cancelsEveryStatus &&
        it.alert.revision >= alert.revision
}

private fun AlertBook.cancelOtherStatuses(nodeNum: Int, alert: PublicAlert, now: Long): AlertBook {
    if (!alert.cancelsEveryStatus) return this
    return copy(
        alerts =
        alerts.map {
            val covered =
                it.senderNum == nodeNum &&
                    it.alert.alertId == alert.alertId &&
                    it.alert.status != AlertStatus.Unspecified &&
                    it.alert.revision < alert.revision
            if (covered) {
                it.copy(alert = it.alert.copy(revision = alert.revision, cancelled = true), receivedAt = now)
            } else {
                it
            }
        },
    )
}

private fun AlertBook.holdsVerified(nodeNum: Int, alertId: Int): Boolean = alerts.any {
    it.senderNum == nodeNum && it.alert.alertId == alertId && it.verified
}

private fun AlertBook.dropUnverified(nodeNum: Int, alertId: Int): AlertBook =
    copy(alerts = alerts.filterNot { it.senderNum == nodeNum && it.alert.alertId == alertId && !it.verified })

/** Accepts [nodeNum] and returns the group keys of its active alerts, which the caller notifies about. */
fun AlertBook.accept(
    nodeNum: Int,
    publicKey: String,
    allowUnverifiedEmergency: Boolean,
    now: Long,
): Pair<AlertBook, List<String>> {
    val sender =
        (senders[nodeNum] ?: AlertSender(nodeNum = nodeNum)).copy(
            decision = AlertSenderDecision.Accepted,
            publicKey = publicKey.ifEmpty { senders[nodeNum]?.publicKey.orEmpty() },
            keyChanged = false,
            allowUnverifiedEmergency = allowUnverifiedEmergency,
        )
    val known =
        acceptedAlerts()
            .filter { it.senderNum != nodeNum && it.notified && it.isActive(now) }
            .map { it.groupKey() }
            .toSet()
    val keys = alerts.filter { it.senderNum == nodeNum && it.isActive(now) }.map { it.groupKey() }.distinct() - known
    val marked = alerts.map { if (it.senderNum == nodeNum && it.isActive(now)) it.copy(notified = true) else it }
    return AlertBook(senders + (nodeNum to sender), marked) to keys
}

fun AlertBook.ignore(nodeNum: Int): AlertBook {
    val sender = (senders[nodeNum] ?: AlertSender(nodeNum = nodeNum)).copy(decision = AlertSenderDecision.Ignored)
    return AlertBook(senders + (nodeNum to sender), alerts.filterNot { it.senderNum == nodeNum })
}

fun AlertBook.forget(nodeNum: Int): AlertBook =
    AlertBook(senders - nodeNum, alerts.filterNot { it.senderNum == nodeNum })

/** Drops alerts that ended more than a day ago, then undecided senders that have nothing left. */
fun AlertBook.prune(now: Long): AlertBook {
    val kept = alerts.filterNot { now - it.endedAt() > DAY_SECONDS }
    val held = kept.map { it.senderNum }.toSet()
    val remaining = senders.filterValues {
        it.decision != AlertSenderDecision.Undecided || it.keyChanged || it.nodeNum in held
    }
    return AlertBook(remaining, kept)
}

/** The accepted senders' copies. The only ones the app shows or notifies about. */
fun AlertBook.acceptedAlerts(): List<HeldAlert> = alerts.filter {
    senders[it.senderNum]?.decision == AlertSenderDecision.Accepted
}

/** A cancelled alert ends when its cancellation arrived. */
private fun HeldAlert.endedAt(): Long = if (alert.cancelled) receivedAt else expiresAt()

private fun AlertBook.undecidedCount(): Int = senders.values.count { it.decision == AlertSenderDecision.Undecided }

private fun AlertBook.withSender(sender: AlertSender): AlertBook = copy(senders = senders + (sender.nodeNum to sender))

/** Makes room for a new undecided sender: first one with no active alert goes, then one that never signed. */
private fun AlertBook.evictUndecided(now: Long): AlertBook? {
    val undecided = senders.values.filter { it.decision == AlertSenderDecision.Undecided }
    val idle = undecided.filter { sender -> alerts.none { it.senderNum == sender.nodeNum && it.isActive(now) } }
    val victim = idle.ifEmpty { undecided.filterNot { it.hasSigned } }.minByOrNull { it.lastHeard } ?: return null
    return forget(victim.nodeNum)
}

/** The alerts after making room for one more from [sender], or null when all it has are active and verified. */
@Suppress("ReturnCount")
private fun AlertBook.roomFor(sender: AlertSender, now: Long): List<HeldAlert>? {
    val mine = alerts.filter { it.senderNum == sender.nodeNum }
    val limit = if (sender.decision == AlertSenderDecision.Undecided) MAX_HELD_PER_UNDECIDED else MAX_HELD_PER_SENDER
    if (mine.size < limit) return alerts
    val ended = mine.filterNot { it.isActive(now) }
    val victim =
        ended.minByOrNull { it.receivedAt }
            ?: mine.filterNot { it.verified }.minWithOrNull(compareBy({ it.alert.severity }, { it.expiresAt() }))
    return victim?.let { alerts - it }
}

@Suppress("ReturnCount")
private fun AlertBook.storeCopy(
    alert: PublicAlert,
    packet: AlertPacketInfo,
    position: AlertPoint?,
    sender: AlertSender,
): Pair<AlertBook, AlertReceipt> {
    val now = packet.receivedAt
    val num = packet.senderNum
    val held = alerts.firstOrNull {
        it.senderNum == num && it.alert.alertId == alert.alertId && it.alert.status == alert.status
    }
    val base = withSender(sender)
    if (held != null && alert.revision <= held.alert.revision) return base to AlertReceipt.Dropped
    val room = if (held != null) alerts - held else roomFor(sender, now) ?: return base to AlertReceipt.Dropped
    val merged =
        if (alert.cancelled && held != null) {
            held.alert.copy(revision = alert.revision, cancelled = true)
        } else {
            alert
        }
    val copy =
        HeldAlert(
            senderNum = num,
            alert = merged,
            receivedAt = now,
            firstReceivedAt = held?.firstReceivedAt ?: now,
            verified = packet.signed,
            viaMqtt = packet.viaMqtt,
            notified = held?.notified ?: false,
        )
    val key = copy.groupKey()
    val active = copy.isActive(now)
    val notifies = sender.decision == AlertSenderDecision.Accepted && active && !packet.senderMuted
    val stored = if (notifies) copy.copy(notified = true) else copy
    val next = base.copy(alerts = room + stored)
    val receipt =
        when {
            sender.decision == AlertSenderDecision.Undecided ->
                if (active) {
                    AlertReceipt.AskSender(num, firstTime = alerts.none { it.senderNum == num && it.isActive(now) })
                } else {
                    AlertReceipt.Stored
                }

            !active -> endedReceipt(next, key, now)

            else -> {
                // Only copies still active count, so an alert that ended and came back is announced again.
                val notifiedBefore = acceptedAlerts().filter { it.groupKey() == key && it.notified && it.isActive(now) }
                AlertReceipt.Show(key, silent = isQuietRefresh(copy, held, position, notifiedBefore))
            }
        }
    return next to receipt
}

/** An ended copy removes its notification unless another accepted copy of the group is still active. */
private fun endedReceipt(book: AlertBook, key: String, now: Long): AlertReceipt {
    val stillActive = book.acceptedAlerts().any { it.groupKey() == key && it.isActive(now) }
    return if (stillActive) AlertReceipt.Stored else AlertReceipt.Removed(key)
}

/** Quiet unless the group was never notified, the severity rose, or the position newly falls inside the area. */
private fun isQuietRefresh(
    copy: HeldAlert,
    held: HeldAlert?,
    position: AlertPoint?,
    notifiedBefore: List<HeldAlert>,
): Boolean {
    if (notifiedBefore.isEmpty()) return false
    val highest = notifiedBefore.maxOf { it.alert.severity }
    val severityRose = copy.alert.severity > highest
    val coversNow =
        held != null &&
            position != null &&
            copy.alert.area.contains(position.latitude, position.longitude) &&
            !held.alert.area.contains(position.latitude, position.longitude)
    // The first verified copy can be an emergency where the unverified ones before it could not.
    val newlyVerified =
        copy.verified &&
            notifiedBefore.none { it.verified } &&
            copy.alert.status == AlertStatus.Actual &&
            copy.alert.severity >= AlertSeverity.Severe
    return !severityRose && !coversNow && !newlyVerified
}
