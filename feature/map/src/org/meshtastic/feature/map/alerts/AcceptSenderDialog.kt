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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.repository.AlertSenderRequest
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.public_alerts_accept
import org.meshtastic.core.resources.public_alerts_accept_body
import org.meshtastic.core.resources.public_alerts_accept_title
import org.meshtastic.core.resources.public_alerts_key_changed
import org.meshtastic.core.resources.public_alerts_unsigned_sender
import org.meshtastic.core.ui.component.MeshtasticAlertDialog

/**
 * Asks whether to accept [request]'s alerts. The unverified-emergency switch is off unless the user turns it on, and
 * [onConfirm] receives its value.
 */
@Composable
fun AcceptSenderDialog(
    request: AlertSenderRequest,
    name: AlertSenderName,
    onConfirm: (allowUnverifiedEmergency: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var allowUnverified by rememberSaveable { mutableStateOf(false) }
    MeshtasticAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(Res.string.public_alerts_accept_title, name.longName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(CARD_SPACING)) {
                Text(
                    text = stringResource(Res.string.public_alerts_accept_body, name.longName),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (request.sender.keyChanged) {
                    WarningLine(stringResource(Res.string.public_alerts_key_changed))
                }
                if (!request.sender.hasSigned) {
                    WarningLine(stringResource(Res.string.public_alerts_unsigned_sender))
                }
                AllowUnverifiedRow(checked = allowUnverified, onCheckedChange = { allowUnverified = it })
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(allowUnverified) }, modifier = Modifier.heightIn(min = TOUCH_TARGET)) {
                Text(stringResource(Res.string.public_alerts_accept))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = TOUCH_TARGET)) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}
