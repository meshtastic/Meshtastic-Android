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
package org.meshtastic.feature.map.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.model.util.PUSHPIN_CODE_POINT
import org.meshtastic.core.model.util.toCodePointString
import org.meshtastic.core.model.util.toDistanceString
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.delete_for_me
import org.meshtastic.core.resources.edit
import org.meshtastic.core.resources.geofence
import org.meshtastic.core.resources.geofence_alerts_opt_in
import org.meshtastic.core.resources.geofence_alerts_opt_in_desc
import org.meshtastic.core.resources.geofence_radius
import org.meshtastic.core.resources.geofence_set_area
import org.meshtastic.core.ui.component.BasicListItem
import org.meshtastic.core.ui.component.MeshtasticAlertDialog
import org.meshtastic.proto.Waypoint

/**
 * Read-only view of a geofence waypoint the local device did NOT create. Editing/re-broadcasting someone else's
 * geofence is not offered here; the one interactive control is the receiver-local opt-in that decides whether THIS
 * device raises crossing notifications for it (foreign geofences are silent by default — see
 * [org.meshtastic.core.data.manager .GeofenceMonitor]). Reached for both locked and unlocked foreign geofences, so the
 * locked case gets a view at all. Unlocked foreign geofences are still editable — [onEdit], when non-null, opens the
 * full editor. [onDeleteForMe] drops only our local copy, so it needs no mesh-wide permission and is offered even when
 * the geofence is locked to its creator.
 */
@Composable
fun WaypointInfoDialog(
    waypoint: Waypoint,
    displayUnits: MeasurementSystem,
    alertsEnabled: Boolean,
    onToggleAlerts: (Boolean) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = null,
    onDeleteForMe: (() -> Unit)? = null,
) {
    // waypoint.icon is untrusted input; toCodePointString substitutes a fallback rather than throwing.
    val emoji = if (waypoint.icon == 0) PUSHPIN_CODE_POINT.toCodePointString() else waypoint.icon.toCodePointString()
    val title = waypoint.name.takeIf { it.isNotBlank() } ?: stringResource(Res.string.geofence)

    MeshtasticAlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = "$emoji  $title", style = MaterialTheme.typography.headlineSmallEmphasized) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (waypoint.description.isNotBlank()) {
                    Text(waypoint.description, style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.size(8.dp))
                }
                if (waypoint.geofence_radius > 0) {
                    Text(
                        "${stringResource(Res.string.geofence_radius)}: " +
                            waypoint.geofence_radius.toDistanceString(displayUnits),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (waypoint.bounding_box != null) {
                    Text(stringResource(Res.string.geofence_set_area), style = MaterialTheme.typography.bodyMedium)
                }

                Spacer(modifier = Modifier.size(8.dp))
                HorizontalDivider()

                // The one interactive control: whether this device alerts on crossings of a geofence it didn't create.
                BasicListItem(
                    text = stringResource(Res.string.geofence_alerts_opt_in),
                    supportingText = stringResource(Res.string.geofence_alerts_opt_in_desc),
                    modifier =
                    Modifier.semantics {
                        role = Role.Switch
                        toggleableState = ToggleableState(alertsEnabled)
                    },
                    trailingContent = { Switch(checked = alertsEnabled, onCheckedChange = null) },
                    onClick = { onToggleAlerts(!alertsEnabled) },
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismissRequest) { Text(stringResource(Res.string.close)) } },
        // Unlocked foreign geofences stay editable; the edit button is absent for locked ones. The local delete sits
        // alongside it because it is always available.
        dismissButton =
        if (onEdit != null || onDeleteForMe != null) {
            {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (onDeleteForMe != null) {
                        TextButton(
                            onClick = onDeleteForMe,
                            colors =
                            ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) {
                            Text(text = stringResource(Res.string.delete_for_me))
                        }
                    }
                    if (onEdit != null) {
                        TextButton(onClick = onEdit) { Text(stringResource(Res.string.edit)) }
                    }
                }
            }
        } else {
            null
        },
        modifier = modifier,
    )
}
