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
package org.meshtastic.feature.map.alerts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import org.meshtastic.core.model.alert.AlertArea
import org.meshtastic.core.model.alert.AlertCertainty
import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.core.model.alert.AlertSender
import org.meshtastic.core.model.alert.AlertSenderDecision
import org.meshtastic.core.model.alert.AlertSeverity
import org.meshtastic.core.model.alert.AlertStatus
import org.meshtastic.core.model.alert.AlertUrgency
import org.meshtastic.core.model.alert.DamageThreat
import org.meshtastic.core.model.alert.HeldAlert
import org.meshtastic.core.model.alert.PublicAlert
import org.meshtastic.core.model.alert.TornadoDetection
import org.meshtastic.core.repository.AlertSenderRequest
import org.meshtastic.core.ui.theme.AppTheme

// Far enough ahead that the screenshots always show the date.
private const val PREVIEW_NOW = 4_102_477_200L
private const val PREVIEW_ACTIVE_SECONDS = 3_600L
private const val ALERT_SENDER_NUM = 0x1234
private const val REQUEST_SENDER_NUM = 0x5678
private const val TEST_ALERT_ID = 42
private const val IGNORED_SENDER_NUM = 0x3333

private val PreviewNames =
    mapOf(
        ALERT_SENDER_NUM to AlertSenderName(longName = "TEST Ridge Node", shortName = "TRN"),
        REQUEST_SENDER_NUM to AlertSenderName(longName = "TEST Valley Node", shortName = "TVN"),
        IGNORED_SENDER_NUM to AlertSenderName(longName = "TEST Creek Node", shortName = "TCN"),
    )

private fun testAlert(status: AlertStatus = AlertStatus.Actual, severity: AlertSeverity = AlertSeverity.Severe) =
    PublicAlert(
        alertId = TEST_ALERT_ID,
        revision = 3L,
        status = status,
        eventCode = "TOR",
        eventScheme = "TEST",
        severity = severity,
        urgency = AlertUrgency.Immediate,
        certainty = AlertCertainty.Observed,
        issued = PREVIEW_NOW - PREVIEW_ACTIVE_SECONDS,
        expiresAfter = PREVIEW_ACTIVE_SECONDS,
        area = AlertArea(description = "TEST County, preview only", approximate = true),
        text = "TEST: this made-up text is only for previews.",
        language = "en-US",
        source = "TEST feed",
        hasIssuerId = true,
        maxWindGustKmh = 110,
        maxHailSizeMm = 25,
        tornado = TornadoDetection.RadarIndicated,
        damageThreat = DamageThreat.Considerable,
    )

private fun testGroup(): AlertGroup {
    val held = HeldAlert(senderNum = ALERT_SENDER_NUM, alert = testAlert(), receivedAt = PREVIEW_NOW, verified = true)
    return AlertGroup(
        key = "i:$TEST_ALERT_ID:Actual",
        shown = held,
        copies = listOf(held),
        expiresAt = PREVIEW_NOW + PREVIEW_ACTIVE_SECONDS,
    )
}

private fun testRequest(): AlertSenderRequest {
    val sender = AlertSender(nodeNum = REQUEST_SENDER_NUM, keyChanged = true)
    val newest =
        HeldAlert(
            senderNum = REQUEST_SENDER_NUM,
            alert = testAlert(status = AlertStatus.Test, severity = AlertSeverity.Minor),
            receivedAt = PREVIEW_NOW,
        )
    return AlertSenderRequest(sender = sender, newest = newest)
}

@PreviewLightDark
@Composable
@Suppress("PreviewPublic")
fun PublicAlertsListPreview() {
    AppTheme {
        Surface {
            AlertsList(
                alerts = listOf(testGroup()),
                requests = listOf(testRequest()),
                names = PreviewNames,
                onOpenAlert = {},
                onAccept = {},
                onIgnore = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@PreviewLightDark
@Composable
@Suppress("PreviewPublic")
fun PublicAlertsEmptyPreview() {
    AppTheme {
        Surface {
            AlertsList(
                alerts = emptyList(),
                requests = emptyList(),
                names = PreviewNames,
                onOpenAlert = {},
                onAccept = {},
                onIgnore = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@PreviewLightDark
@Composable
@Suppress("PreviewPublic")
fun PublicAlertDetailPreview() {
    AppTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.padding(8.dp)) {
                AlertDetailContent(group = testGroup(), names = PreviewNames)
            }
        }
    }
}

@PreviewLightDark
@Composable
@Suppress("PreviewPublic")
fun RequestCardPreview() {
    AppTheme {
        Surface {
            RequestCard(
                request = testRequest(),
                name = PreviewNames.getValue(REQUEST_SENDER_NUM),
                onAccept = {},
                onIgnore = {},
            )
        }
    }
}

@PreviewLightDark
@Composable
@Suppress("PreviewPublic")
fun AlertSendersPreview() {
    AppTheme {
        Surface {
            SenderList(
                requests = listOf(testRequest()),
                senders =
                listOf(
                    AlertSender(
                        nodeNum = ALERT_SENDER_NUM,
                        decision = AlertSenderDecision.Accepted,
                        hasSigned = true,
                    ),
                    AlertSender(nodeNum = IGNORED_SENDER_NUM, decision = AlertSenderDecision.Ignored),
                ),
                names = PreviewNames,
                onAccept = {},
                onIgnore = {},
                onAskAgain = {},
                onAllowUnverifiedChange = { _, _ -> },
                onOpenEmergencySettings = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
