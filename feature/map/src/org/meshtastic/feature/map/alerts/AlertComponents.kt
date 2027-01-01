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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.DateFormatter
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.core.model.alert.AlertSeverity
import org.meshtastic.core.model.alert.HeldAlert
import org.meshtastic.core.model.alert.label
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.public_alerts_allow_unverified
import org.meshtastic.core.resources.public_alerts_allow_unverified_body
import org.meshtastic.core.resources.public_alerts_expires
import org.meshtastic.core.resources.public_alerts_expiry_unknown
import org.meshtastic.core.resources.public_alerts_unverified
import org.meshtastic.core.resources.public_alerts_verified
import org.meshtastic.core.ui.icon.Info
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Warning
import kotlin.math.abs

internal val TOUCH_TARGET = 48.dp
internal val CARD_PADDING = 16.dp
internal val CARD_SPACING = 8.dp
private val SMALL_GAP = 8.dp
private const val MILLIS_PER_SECOND = 1000L

/** The severity word with its icon and color. Never color alone. */
@Composable
internal fun SeverityLine(severity: AlertSeverity) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = severityIcon(severity),
            contentDescription = null,
            tint = alertSeverityColor(severity),
        )
        Spacer(Modifier.width(SMALL_GAP))
        Text(text = severity.label().asString(), style = MaterialTheme.typography.bodyMedium)
    }
}

/** A banner for an alert that is not a real one: a test, an exercise or a system message. */
@Composable
internal fun AlertStatusBanner(note: UiText) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.inverseSurface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = CARD_PADDING, vertical = SMALL_GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MeshtasticIcons.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.inverseOnSurface,
            )
            Spacer(Modifier.width(SMALL_GAP))
            Text(
                text = note.asString(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.inverseOnSurface,
            )
        }
    }
}

@Composable
internal fun WarningLine(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = MeshtasticIcons.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.width(SMALL_GAP))
        Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
}

/** The sender's long name, with its short name under it when the node database has one. */
@Composable
internal fun SenderNameLines(name: AlertSenderName) {
    Column {
        Text(text = name.longName, style = MaterialTheme.typography.titleMedium)
        if (name.shortName.isNotBlank()) {
            Text(text = name.shortName, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** A switch that lets an alert from an unverified packet be an emergency. Its row is a full touch target. */
@Composable
internal fun AllowUnverifiedRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SMALL_GAP),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.public_alerts_allow_unverified),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(Res.string.public_alerts_allow_unverified_body),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun verificationLabel(copy: HeldAlert): String = stringResource(
    if (copy.verified) Res.string.public_alerts_verified else Res.string.public_alerts_unverified,
)

/** When the alert ends. The app stops showing one without an expiry after a while, but that isn't the issuer's word. */
@Composable
internal fun expiryLabel(group: AlertGroup): String = if (group.shown.alert.expiresAfter == 0L) {
    stringResource(Res.string.public_alerts_expiry_unknown)
} else {
    stringResource(Res.string.public_alerts_expires, formatAlertTime(group.expiresAt))
}

/** Time alone within half a day of now, on either side, and the date with it beyond that. */
internal fun formatAlertTime(seconds: Long): String {
    val millis = seconds * MILLIS_PER_SECOND
    val isNear = abs(seconds - nowSeconds) < HALF_DAY_SECONDS
    return if (isNear) DateFormatter.formatTime(millis) else DateFormatter.formatDateTime(millis)
}

private const val HALF_DAY_SECONDS = 12 * 60 * 60
