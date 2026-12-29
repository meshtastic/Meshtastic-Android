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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.alert.AlertSender
import org.meshtastic.core.model.alert.AlertSenderDecision
import org.meshtastic.core.repository.AlertSenderRequest
import org.meshtastic.core.repository.PUBLIC_ALERT_EMERGENCY_CHANNEL
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.public_alerts_accepted_senders
import org.meshtastic.core.resources.public_alerts_emergency_settings
import org.meshtastic.core.resources.public_alerts_emergency_settings_body
import org.meshtastic.core.resources.public_alerts_forget
import org.meshtastic.core.resources.public_alerts_ignored_senders
import org.meshtastic.core.resources.public_alerts_no_senders
import org.meshtastic.core.resources.public_alerts_requests
import org.meshtastic.core.resources.public_alerts_senders
import org.meshtastic.core.ui.component.EmptyState
import org.meshtastic.core.ui.component.MainAppBar
import org.meshtastic.core.ui.icon.Groups
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.util.rememberOpenNotificationChannel

private val SCREEN_PADDING = 16.dp
private val ROW_SPACING = 8.dp

/** Senders waiting for a decision, accepted senders with their emergency switch, and ignored senders. */
@Composable
fun AlertSendersScreen(
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PublicAlertsViewModel = metroViewModel(),
) {
    val requests by viewModel.requests.collectAsStateWithLifecycle()
    val senders by viewModel.senders.collectAsStateWithLifecycle()
    val names by viewModel.senderNames.collectAsStateWithLifecycle()
    var acceptNodeNum by rememberSaveable { mutableStateOf<Int?>(null) }

    Scaffold(
        modifier = modifier,
        topBar = {
            MainAppBar(
                title = stringResource(Res.string.public_alerts_senders),
                ourNode = null,
                showNodeChip = false,
                canNavigateUp = true,
                onNavigateUp = onNavigateUp,
                onClickChip = {},
                actions = {},
            )
        },
    ) { paddingValues ->
        SenderList(
            requests = requests,
            senders = senders,
            names = names,
            onAccept = { acceptNodeNum = it },
            onIgnore = { viewModel.ignore(it) },
            onAskAgain = { viewModel.forget(it) },
            onAllowUnverifiedChange = { num, allowed -> viewModel.setAllowUnverifiedEmergency(num, allowed) },
            onOpenEmergencySettings = rememberOpenNotificationChannel(PUBLIC_ALERT_EMERGENCY_CHANNEL),
            modifier = Modifier.fillMaxSize().padding(paddingValues),
        )
    }

    acceptNodeNum?.let { num ->
        requests
            .firstOrNull { it.sender.nodeNum == num }
            ?.let { request ->
                AcceptSenderDialog(
                    request = request,
                    name = names.nameOf(num),
                    onConfirm = { allow ->
                        viewModel.accept(num, allow)
                        acceptNodeNum = null
                    },
                    onDismiss = { acceptNodeNum = null },
                )
            }
    }
}

@Composable
internal fun SenderList(
    requests: List<AlertSenderRequest>,
    senders: List<AlertSender>,
    names: Map<Int, AlertSenderName>,
    onAccept: (Int) -> Unit,
    onIgnore: (Int) -> Unit,
    onAskAgain: (Int) -> Unit,
    onAllowUnverifiedChange: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onOpenEmergencySettings: (() -> Unit)? = null,
) {
    val accepted = senders.filter { it.decision == AlertSenderDecision.Accepted }
    val ignored = senders.filter { it.decision == AlertSenderDecision.Ignored }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(SCREEN_PADDING),
        verticalArrangement = Arrangement.spacedBy(ROW_SPACING),
    ) {
        if (requests.isEmpty() && senders.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = MeshtasticIcons.Groups,
                    title = stringResource(Res.string.public_alerts_no_senders),
                )
            }
        }
        if (requests.isNotEmpty()) {
            item(key = "header:requests") { SectionTitle(stringResource(Res.string.public_alerts_requests)) }
            items(items = requests, key = { "waiting:${it.sender.nodeNum}" }) { request ->
                RequestCard(
                    request = request,
                    name = names.nameOf(request.sender.nodeNum),
                    onAccept = { onAccept(request.sender.nodeNum) },
                    onIgnore = { onIgnore(request.sender.nodeNum) },
                )
            }
        }
        if (accepted.isNotEmpty()) {
            item(key = "header:accepted") { SectionTitle(stringResource(Res.string.public_alerts_accepted_senders)) }
            items(items = accepted, key = { "accepted:${it.nodeNum}" }) { sender ->
                AcceptedRow(
                    name = names.nameOf(sender.nodeNum),
                    allowUnverified = sender.allowUnverifiedEmergency,
                    onAllowUnverifiedChange = { onAllowUnverifiedChange(sender.nodeNum, it) },
                    onAskAgain = { onAskAgain(sender.nodeNum) },
                )
            }
        }
        if (accepted.isNotEmpty() && onOpenEmergencySettings != null) {
            item(key = "emergency-settings") {
                Column {
                    TextButton(
                        onClick = onOpenEmergencySettings,
                        modifier = Modifier.heightIn(min = TOUCH_TARGET),
                    ) {
                        Text(stringResource(Res.string.public_alerts_emergency_settings))
                    }
                    Text(
                        text = stringResource(Res.string.public_alerts_emergency_settings_body),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        if (ignored.isNotEmpty()) {
            item(key = "header:ignored") { SectionTitle(stringResource(Res.string.public_alerts_ignored_senders)) }
            items(items = ignored, key = { "ignored:${it.nodeNum}" }) { sender ->
                IgnoredRow(
                    name = names.nameOf(sender.nodeNum),
                    onAskAgain = { onAskAgain(sender.nodeNum) },
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = ROW_SPACING))
}

@Composable
private fun AcceptedRow(
    name: AlertSenderName,
    allowUnverified: Boolean,
    onAllowUnverifiedChange: (Boolean) -> Unit,
    onAskAgain: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(CARD_PADDING), verticalArrangement = Arrangement.spacedBy(CARD_SPACING)) {
            SenderNameLines(name)
            AllowUnverifiedRow(checked = allowUnverified, onCheckedChange = onAllowUnverifiedChange)
            AskAgainButton(onAskAgain)
        }
    }
}

@Composable
private fun IgnoredRow(name: AlertSenderName, onAskAgain: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(CARD_PADDING), verticalArrangement = Arrangement.spacedBy(CARD_SPACING)) {
            SenderNameLines(name)
            AskAgainButton(onAskAgain)
        }
    }
}

@Composable
private fun AskAgainButton(onAskAgain: () -> Unit) {
    OutlinedButton(onClick = onAskAgain, modifier = Modifier.heightIn(min = TOUCH_TARGET)) {
        Text(stringResource(Res.string.public_alerts_forget))
    }
}
