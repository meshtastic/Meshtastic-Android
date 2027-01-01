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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.core.model.alert.areaName
import org.meshtastic.core.model.alert.eventName
import org.meshtastic.core.model.alert.statusNote
import org.meshtastic.core.repository.AlertSenderRequest
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.public_alerts
import org.meshtastic.core.resources.public_alerts_accept
import org.meshtastic.core.resources.public_alerts_empty
import org.meshtastic.core.resources.public_alerts_empty_body
import org.meshtastic.core.resources.public_alerts_ignore
import org.meshtastic.core.resources.public_alerts_key_changed
import org.meshtastic.core.resources.public_alerts_sender
import org.meshtastic.core.resources.public_alerts_senders
import org.meshtastic.core.ui.component.EmptyState
import org.meshtastic.core.ui.component.MainAppBar
import org.meshtastic.core.ui.icon.Groups
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Notifications

private val SCREEN_PADDING = 16.dp
private val BUTTON_SPACING = 8.dp

/** Active public alerts from accepted senders, with the requests waiting for a decision above them. */
@Composable
fun PublicAlertsScreen(
    onNavigateUp: () -> Unit,
    onOpenAlert: (String?) -> Unit,
    onOpenSenders: () -> Unit,
    modifier: Modifier = Modifier,
    alertKey: String? = null,
    viewModel: PublicAlertsViewModel = metroViewModel(),
) {
    val alerts by viewModel.alerts.collectAsStateWithLifecycle()
    val requests by viewModel.requests.collectAsStateWithLifecycle()
    val names by viewModel.senderNames.collectAsStateWithLifecycle()
    var acceptNodeNum by rememberSaveable { mutableStateOf<Int?>(null) }

    Scaffold(
        modifier = modifier,
        topBar = {
            MainAppBar(
                title = stringResource(Res.string.public_alerts),
                ourNode = null,
                showNodeChip = false,
                canNavigateUp = true,
                onNavigateUp = onNavigateUp,
                onClickChip = {},
                actions = {
                    IconButton(onClick = onOpenSenders) {
                        Icon(
                            imageVector = MeshtasticIcons.Groups,
                            contentDescription = stringResource(Res.string.public_alerts_senders),
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        AlertsList(
            alerts = alerts,
            requests = requests,
            names = names,
            onOpenAlert = onOpenAlert,
            onAccept = { acceptNodeNum = it },
            onIgnore = { viewModel.ignore(it) },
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

    val opened = alertKey?.let { key -> alerts.firstOrNull { it.key == key } }
    if (opened != null) {
        PublicAlertDetailSheet(group = opened, names = names, onDismiss = onNavigateUp)
    }
}

@Composable
internal fun AlertsList(
    alerts: List<AlertGroup>,
    requests: List<AlertSenderRequest>,
    names: Map<Int, AlertSenderName>,
    onOpenAlert: (String?) -> Unit,
    onAccept: (Int) -> Unit,
    onIgnore: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    // The list keeps its place by key, so a new card on top would otherwise land out of sight.
    LaunchedEffect(requests.firstOrNull()?.sender?.nodeNum, alerts.firstOrNull()?.key) {
        if (listState.firstVisibleItemIndex <= 1) listState.animateScrollToItem(0)
    }
    LazyColumn(
        modifier = modifier,
        state = listState,
        contentPadding = PaddingValues(SCREEN_PADDING),
        verticalArrangement = Arrangement.spacedBy(BUTTON_SPACING),
    ) {
        items(items = requests, key = { "request:${it.sender.nodeNum}" }) { request ->
            RequestCard(
                request = request,
                name = names.nameOf(request.sender.nodeNum),
                onAccept = { onAccept(request.sender.nodeNum) },
                onIgnore = { onIgnore(request.sender.nodeNum) },
            )
        }
        if (alerts.isEmpty() && requests.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = MeshtasticIcons.Notifications,
                    title = stringResource(Res.string.public_alerts_empty),
                    supportingText = stringResource(Res.string.public_alerts_empty_body),
                )
            }
        }
        items(items = alerts, key = { it.key }) { group ->
            AlertRow(group = group, names = names, onClick = { onOpenAlert(group.key) })
        }
    }
}

@Composable
internal fun RequestCard(
    request: AlertSenderRequest,
    name: AlertSenderName,
    onAccept: () -> Unit,
    onIgnore: () -> Unit,
) {
    val alert = request.newest.alert
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(CARD_PADDING),
            verticalArrangement = Arrangement.spacedBy(CARD_SPACING),
        ) {
            SenderNameLines(name)
            Text(
                text = alert.eventName().asString(),
                style = MaterialTheme.typography.bodyLarge,
            )
            SeverityLine(alert.severity)
            alert.statusNote()?.let { AlertStatusBanner(it) }
            if (request.sender.keyChanged) {
                WarningLine(stringResource(Res.string.public_alerts_key_changed))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(BUTTON_SPACING)) {
                Button(onClick = onAccept, modifier = Modifier.heightIn(min = TOUCH_TARGET)) {
                    Text(stringResource(Res.string.public_alerts_accept))
                }
                OutlinedButton(onClick = onIgnore, modifier = Modifier.heightIn(min = TOUCH_TARGET)) {
                    Text(stringResource(Res.string.public_alerts_ignore))
                }
            }
        }
    }
}

@Composable
internal fun AlertRow(group: AlertGroup, names: Map<Int, AlertSenderName>, onClick: () -> Unit) {
    val alert = group.shown.alert
    val sender = names.nameOf(group.shown.senderNum).longName
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(CARD_PADDING).semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(CARD_SPACING),
        ) {
            Text(text = alert.eventName().asString(), style = MaterialTheme.typography.titleMedium)
            SeverityLine(alert.severity)
            alert.statusNote()?.let { AlertStatusBanner(it) }
            Text(text = alert.areaName().asString(), style = MaterialTheme.typography.bodyMedium)
            Text(
                text = expiryLabel(group),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = stringResource(Res.string.public_alerts_sender, sender),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
