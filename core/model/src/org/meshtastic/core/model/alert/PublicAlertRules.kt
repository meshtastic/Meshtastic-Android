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
package org.meshtastic.core.model.alert

private const val DEFAULT_LIFETIME_SECONDS = 2L * 60 * 60
private const val MAX_LIFETIME_SECONDS = 7L * 24 * 60 * 60
private const val MIN_POLYGON_VERTICES = 3

private val GROUP_ORDER =
    compareBy<AlertGroup>(
        { it.shown.alert.status != AlertStatus.Actual },
        { -it.shown.alert.severity.ordinal },
        { it.expiresAt },
        { it.key },
    )

/** Seconds since the epoch. An alert with no issue time counts from its first arrival. */
fun HeldAlert.expiresAt(): Long {
    val start = if (alert.issued == 0L) firstReceivedAt else minOf(alert.issued, firstReceivedAt)
    val lifetime =
        if (alert.expiresAfter == 0L) {
            DEFAULT_LIFETIME_SECONDS
        } else {
            minOf(alert.expiresAfter, MAX_LIFETIME_SECONDS)
        }
    return start + lifetime
}

fun HeldAlert.isActive(now: Long): Boolean = !alert.cancelled && now < expiresAt()

/** Copies are the ones from accepted senders; only active copies form groups. */
fun List<HeldAlert>.toAlertGroups(now: Long): List<AlertGroup> = filter {
    it.isActive(now)
}
    .groupBy { it.groupKey() }
    .map { (key, copies) ->
        AlertGroup(
            key = key,
            shown = copies.maxWith(compareBy({ it.verified }, { it.alert.revision })),
            copies = copies,
            expiresAt = copies.maxOf { it.expiresAt() },
        )
    }
    .sortedWith(GROUP_ORDER)

fun AlertGroup.level(sender: AlertSender?): AlertLevel {
    val alert = shown.alert
    return when {
        alert.status != AlertStatus.Actual -> AlertLevel.Routine

        alert.severity == AlertSeverity.Minor -> AlertLevel.Routine

        alert.severity == AlertSeverity.Extreme || alert.severity == AlertSeverity.Severe ->
            if (alert.urgency != AlertUrgency.Past && (shown.verified || sender?.allowUnverifiedEmergency == true)) {
                AlertLevel.Emergency
            } else {
                AlertLevel.Important
            }

        else -> AlertLevel.Important
    }
}

/** Ray casting. An area with fewer than three vertices covers nothing. */
fun AlertArea.contains(latitude: Double, longitude: Double): Boolean {
    if (polygon.size < MIN_POLYGON_VERTICES) return false
    var inside = false
    var previous = polygon.lastIndex
    for (current in polygon.indices) {
        val a = polygon[current]
        val b = polygon[previous]
        val straddles = (a.latitude > latitude) != (b.latitude > latitude)
        val crossing = (b.longitude - a.longitude) * (latitude - a.latitude) / (b.latitude - a.latitude) + a.longitude
        if (straddles && longitude < crossing) inside = !inside
        previous = current
    }
    return inside
}

/** Relays that compute the same id group by it; otherwise the sender is part of the key. Status always separates. */
internal fun HeldAlert.groupKey(): String {
    val id = alert.alertId.toUInt()
    val status = alert.status.name
    return if (alert.hasIssuerId) "i:$id:$status" else "s:$senderNum:$id:$status"
}
