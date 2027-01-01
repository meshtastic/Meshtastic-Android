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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AlertBookTest {

    @Test
    fun real_sequence_leaves_only_the_severe_thunderstorm() {
        var book = bookOf(accepted())
        listOf(TORNADO_TEST, TORNADO_UPDATE, THUNDERSTORM_TEST, TORNADO_CANCEL).forEach { hex ->
            book = book.receive(decoded(hex), packet(), position = null).first
        }

        val active = book.acceptedAlerts().filter { it.isActive(NOW) }
        assertEquals(listOf("SVR"), active.map { it.alert.eventCode })
    }

    @Test
    fun late_tornado_after_its_cancellation_stays_gone_even_after_a_rebuild() {
        var book = bookOf(accepted())
        listOf(TORNADO_TEST, TORNADO_UPDATE, THUNDERSTORM_TEST, TORNADO_CANCEL).forEach { hex ->
            book = book.receive(decoded(hex), packet(), position = null).first
        }
        val late = decoded(TORNADO_TEST)

        val (after, receipt) = book.receive(late, packet(), position = null)
        assertEquals(AlertReceipt.Dropped, receipt)
        val rebuilt = AlertBook(senders = after.senders, alerts = after.alerts.toList())
        assertEquals(AlertReceipt.Dropped, rebuilt.receive(late, packet(), position = null).second)
        assertTrue(rebuilt.acceptedAlerts().none { it.alert.eventCode == "TOR" && it.isActive(NOW) })
    }

    @Test
    fun unsigned_packet_from_a_sender_that_signed_is_dropped() {
        val book = bookOf(AlertSender(nodeNum = SENDER, hasSigned = true))

        val (_, receipt) = book.receive(alert(), packet(signed = false), position = null)

        assertEquals(AlertReceipt.Dropped, receipt)
    }

    @Test
    fun unsigned_packet_on_an_authenticating_channel_is_kept_but_not_verified() {
        val undecided = bookOf(AlertSender(nodeNum = SENDER, hasSigned = true))
        val (_, askReceipt) =
            undecided.receive(
                alert(),
                packet(signed = false, channelAuthenticates = true),
                position = null,
            )
        assertIs<AlertReceipt.AskSender>(askReceipt)

        val (shown, receipt) =
            bookOf(accepted())
                .receive(
                    alert(),
                    packet(signed = false, channelAuthenticates = true),
                    position = null,
                )
        assertIs<AlertReceipt.Show>(receipt)
        assertFalse(shown.alerts.single().verified)
    }

    @Test
    fun changed_key_asks_again_and_removes_that_senders_alerts() {
        val (first, _) = bookOf(accepted()).receive(alert(id = 42), packet(), position = null)

        val (changed, receipt) = first.receive(alert(id = 43), packet(publicKey = OTHER_KEY), position = null)

        assertEquals(AlertReceipt.AskSender(SENDER, firstTime = true), receipt)
        val sender = changed.senders.getValue(SENDER)
        assertEquals(AlertSenderDecision.Undecided, sender.decision)
        assertTrue(sender.keyChanged)
        assertEquals(listOf(43), changed.alerts.map { it.alert.alertId })
    }

    @Test
    fun exercise_with_the_same_id_as_an_actual_alert_does_not_silence_it() {
        val (actual, _) = bookOf(accepted()).receive(alert(id = 42, status = AlertStatus.Actual), packet(), null)

        val (both, receipt) = actual.receive(alert(id = 42, status = AlertStatus.Exercise), packet(), null)

        assertFalse(receipt.silentShow())
        val groups = both.acceptedAlerts().toAlertGroups(NOW)
        assertEquals(setOf(AlertStatus.Actual, AlertStatus.Exercise), groups.map { it.shown.alert.status }.toSet())
    }

    @Test
    fun severity_rise_notifies_and_a_plain_update_is_silent() {
        val moderate = alert(revision = 100, severity = AlertSeverity.Moderate)
        val (first, r1) = bookOf(accepted()).receive(moderate, packet(), null)
        val (second, r2) = first.receive(alert(revision = 200, severity = AlertSeverity.Moderate), packet(), null)
        val (_, r3) = second.receive(alert(revision = 300, severity = AlertSeverity.Extreme), packet(), null)

        assertFalse(r1.silentShow())
        assertTrue(r2.silentShow())
        assertFalse(r3.silentShow())
    }

    @Test
    fun newly_covering_the_position_notifies_and_staying_covered_is_silent() {
        val here = AlertPoint(0.5, 0.5)
        val far = square(south = 10.0, west = 10.0)
        val near = square(south = 0.0, west = 0.0)
        val (first, r1) = bookOf(accepted()).receive(alert(revision = 100, area = far), packet(), here)
        val (second, r2) = first.receive(alert(revision = 200, area = near), packet(), here)
        val (_, r3) = second.receive(alert(revision = 300, area = near), packet(), here)

        assertFalse(r1.silentShow())
        assertFalse(r2.silentShow())
        assertTrue(r3.silentShow())
    }

    @Test
    fun alert_expired_on_arrival_never_notifies() {
        val stale = alert(issued = NOW - 7_200, expiresAfter = 3_600)

        val (book, receipt) = bookOf(accepted()).receive(stale, packet(), position = null)

        assertIs<AlertReceipt.Removed>(receipt)
        assertFalse(book.alerts.single().isActive(NOW))
    }

    @Test
    fun alert_dated_far_in_the_future_ends_seven_days_after_arrival_at_most() {
        val future = alert(issued = NOW + 365 * DAY, expiresAfter = 365 * DAY)

        val (book, _) = bookOf(accepted()).receive(future, packet(), position = null)

        assertEquals(NOW + 7 * DAY, book.alerts.single().expiresAt())
    }

    @Test
    fun one_senders_cancellation_leaves_another_senders_copy() {
        val (both, _) =
            bookOf(accepted(SENDER), accepted(OTHER))
                .receive(alert(revision = 100), packet(sender = SENDER), position = null)
        val (withOther, _) = both.receive(alert(revision = 100), packet(sender = OTHER), position = null)
        val (afterCancel, _) =
            withOther.receive(
                alert(revision = 200, cancelled = true),
                packet(sender = SENDER),
                position = null,
            )

        val groups = afterCancel.acceptedAlerts().toAlertGroups(NOW)
        assertEquals(1, groups.size)
        assertEquals(OTHER, groups.single().shown.senderNum)
    }

    @Test
    fun extreme_unverified_is_important_unless_the_sender_allows_it_and_a_test_is_always_routine() {
        val extreme = alert(severity = AlertSeverity.Extreme)
        val unverified = packet(signed = false, channelAuthenticates = true)

        val (strict, _) = bookOf(accepted(allowUnverified = false)).receive(extreme, unverified, position = null)
        val (trusting, _) = bookOf(accepted(allowUnverified = true)).receive(extreme, unverified, position = null)
        val (test, _) =
            bookOf(accepted())
                .receive(
                    alert(severity = AlertSeverity.Extreme, status = AlertStatus.Test),
                    packet(),
                    position = null,
                )

        assertEquals(AlertLevel.Important, levelOf(strict))
        assertEquals(AlertLevel.Emergency, levelOf(trusting))
        assertEquals(AlertLevel.Routine, levelOf(test))
    }

    @Test
    fun a_full_sender_can_still_update_and_cancel_what_it_sent() {
        val full = (1..32).fold(bookOf(accepted())) { book, id -> book.receive(alert(id = id), packet(), null).first }

        val (after, receipt) = full.receive(alert(id = 1, revision = 200, cancelled = true), packet(), null)

        assertIs<AlertReceipt.Removed>(receipt)
        assertEquals(31, after.acceptedAlerts().toAlertGroups(NOW).size)
        assertEquals(AlertReceipt.Dropped, after.receive(alert(id = 1), packet(), null).second)
    }

    @Test
    fun a_muted_senders_copy_does_not_silence_the_same_alert_from_another() {
        val (muted, _) =
            bookOf(accepted(SENDER), accepted(OTHER)).receive(alert(), packet().copy(senderMuted = true), null)

        assertFalse(muted.receive(alert(), packet(sender = OTHER), null).second.silentShow())
    }

    @Test
    fun a_forged_revision_from_before_the_first_signature_does_not_block_the_real_alert() {
        val neverSigned = accepted().copy(hasSigned = false)
        val (forged, _) = bookOf(neverSigned).receive(alert(revision = 0xFFFFFFFFL), packet(signed = false), null)

        val (real, receipt) = forged.receive(alert(revision = 100), packet(), null)

        assertIs<AlertReceipt.Show>(receipt)
        assertEquals(100, real.alerts.single().alert.revision)
    }

    @Test
    fun a_verified_copy_after_an_unverified_one_is_shown_and_sounds_as_an_emergency() {
        val neverSigned = accepted(OTHER).copy(hasSigned = false)
        val (unverified, first) =
            bookOf(accepted(), neverSigned).receive(alert(revision = 200), packet(sender = OTHER, signed = false), null)

        val (both, second) = unverified.receive(alert(revision = 100), packet(), null)

        assertFalse(first.silentShow())
        assertFalse(second.silentShow())
        assertEquals(SENDER, both.acceptedAlerts().toAlertGroups(NOW).single().shown.senderNum)
        assertEquals(AlertLevel.Emergency, levelOf(both))
    }

    @Test
    fun an_unsigned_cancellation_on_an_authenticated_channel_does_not_end_a_signed_alert() {
        val forged = packet(signed = false).copy(channelAuthenticates = true)
        val (signed, _) = bookOf(accepted()).receive(alert(revision = 100), packet(), null)

        for (status in listOf(AlertStatus.Actual, AlertStatus.Unspecified)) {
            val cancel = alert(revision = 900, status = status, cancelled = true)
            assertEquals(1, signed.receive(cancel, forged, null).first.acceptedAlerts().toAlertGroups(NOW).size)
        }
    }

    @Test
    fun an_unsigned_sender_with_no_room_left_loses_its_least_serious_alert() {
        val neverSigned = accepted().copy(hasSigned = false)
        val unsigned = packet(signed = false)
        val full =
            (1..32).fold(bookOf(neverSigned)) { book, id ->
                val severity = if (id == 20) AlertSeverity.Minor else AlertSeverity.Extreme
                book.receive(alert(id = id, severity = severity), unsigned, null).first
            }

        val (after, _) = full.receive(alert(id = 33), unsigned, null)

        assertEquals((1..33).toSet() - 20, after.alerts.map { it.alert.alertId }.toSet())
    }

    @Test
    fun a_cancellation_without_a_status_ends_the_alert_and_blocks_a_late_older_copy() {
        val (shown, _) = bookOf(accepted()).receive(alert(revision = 100), packet(), null)
        val cancel = alert(revision = 300, status = AlertStatus.Unspecified, cancelled = true)

        val (after, _) = shown.receive(cancel, packet(), null)
        val (late, receipt) = after.receive(alert(revision = 200), packet(), null)

        assertEquals(emptyList(), after.acceptedAlerts().toAlertGroups(NOW))
        assertEquals(AlertReceipt.Dropped, receipt)
        assertEquals(emptyList(), late.acceptedAlerts().toAlertGroups(NOW))
        val (neverHeld, _) = bookOf(accepted()).receive(cancel, packet(), null)
        assertEquals(AlertReceipt.Dropped, neverHeld.receive(alert(revision = 200), packet(), null).second)
    }

    @Test
    fun unsigned_strangers_cannot_crowd_out_a_new_sender() {
        val crowded =
            (1..16).fold(AlertBook()) { book, num ->
                book.receive(alert(id = num), packet(sender = num, signed = false), null).first
            }

        assertIs<AlertReceipt.AskSender>(crowded.receive(alert(), packet(), null).second)
    }

    @Test
    fun an_undecided_sender_is_asked_about_once_even_for_tests() {
        val (first, asked) = AlertBook().receive(alert(status = AlertStatus.Test), packet(), null)
        val (_, again) = first.receive(alert(revision = 200, status = AlertStatus.Test), packet(), null)

        assertEquals(AlertReceipt.AskSender(SENDER, firstTime = true), asked)
        assertEquals(AlertReceipt.AskSender(SENDER, firstTime = false), again)
    }

    private fun levelOf(book: AlertBook): AlertLevel {
        val group = book.acceptedAlerts().toAlertGroups(NOW).single()
        return group.level(book.senders[SENDER])
    }

    private fun AlertReceipt.silentShow(): Boolean = (this as AlertReceipt.Show).silent

    private fun square(south: Double, west: Double): AlertArea = AlertArea(
        polygon =
        listOf(
            AlertPoint(south, west),
            AlertPoint(south, west + 1.0),
            AlertPoint(south + 1.0, west + 1.0),
            AlertPoint(south + 1.0, west),
        ),
    )

    private fun alert(
        id: Int = 42,
        revision: Long = 100,
        severity: AlertSeverity = AlertSeverity.Severe,
        status: AlertStatus = AlertStatus.Actual,
        cancelled: Boolean = false,
        issued: Long = NOW - 60,
        expiresAfter: Long = 3_600,
        area: AlertArea = AlertArea(),
    ) = PublicAlert(
        alertId = id,
        revision = revision,
        status = status,
        cancelled = cancelled,
        eventCode = "SVR",
        severity = severity,
        issued = issued,
        expiresAfter = expiresAfter,
        area = area,
        hasIssuerId = true,
    )

    private fun packet(
        sender: Int = SENDER,
        signed: Boolean = true,
        channelAuthenticates: Boolean = false,
        publicKey: String = KEY,
    ) = AlertPacketInfo(
        senderNum = sender,
        signed = signed,
        channelAuthenticates = channelAuthenticates,
        viaMqtt = false,
        publicKey = publicKey,
        receivedAt = NOW,
    )

    private fun accepted(sender: Int = SENDER, allowUnverified: Boolean = false) = AlertSender(
        nodeNum = sender,
        decision = AlertSenderDecision.Accepted,
        publicKey = KEY,
        hasSigned = true,
        allowUnverifiedEmergency = allowUnverified,
    )

    private fun bookOf(vararg senders: AlertSender) = AlertBook(senders = senders.associateBy { it.nodeNum })

    private companion object {
        const val NOW = 1_797_981_200L
        const val DAY = 86_400L
        const val SENDER = 0x1234
        const val OTHER = 0x5678
        const val KEY = "key-a"
        const val OTHER_KEY = "key-b"
    }
}
