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
package org.meshtastic.feature.node.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconToggleButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.isLicensedLocal
import org.meshtastic.core.model.showsDirectMessageAction
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.actions
import org.meshtastic.core.resources.direct_message
import org.meshtastic.core.resources.favorite
import org.meshtastic.core.resources.ignore
import org.meshtastic.core.resources.key_verification_action
import org.meshtastic.core.resources.live_update_track_in
import org.meshtastic.core.resources.mute_notifications
import org.meshtastic.core.resources.remove
import org.meshtastic.core.resources.security_verified_contact
import org.meshtastic.core.resources.share_contact
import org.meshtastic.core.ui.component.ListItem
import org.meshtastic.core.ui.component.SwitchListItem
import org.meshtastic.core.ui.icon.Delete
import org.meshtastic.core.ui.icon.Favorite
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Message
import org.meshtastic.core.ui.icon.NotFavorite
import org.meshtastic.core.ui.icon.Notifications
import org.meshtastic.core.ui.icon.QrCode2
import org.meshtastic.core.ui.icon.ShieldCheck
import org.meshtastic.core.ui.icon.VolumeMute
import org.meshtastic.core.ui.icon.VolumeOff
import org.meshtastic.core.ui.icon.VolumeUp
import org.meshtastic.feature.node.model.LogsType
import org.meshtastic.feature.node.model.NodeDetailAction
import org.meshtastic.feature.node.model.SecondaryChannel
import org.meshtastic.proto.Telemetry

@Composable
fun DeviceActions(
    node: Node,
    ourNode: Node?,
    lastTracerouteTime: Long?,
    lastRequestNeighborsTime: Long?,
    availableLogs: Set<LogsType>,
    onAction: (NodeDetailAction) -> Unit,
    displayUnits: MeasurementSystem,
    isFahrenheit: Boolean,
    modifier: Modifier = Modifier,
    isLocal: Boolean = false,
    hasConversation: Boolean = false,
    airQualityHistory: List<Telemetry> = emptyList(),
    trackedInLiveUpdate: Boolean? = null,
    canRequestNeighborInfo: Boolean = false,
    secondaryChannels: List<SecondaryChannel> = emptyList(),
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionCard(title = Res.string.actions) {
            PrimaryActionsRow(
                node = node,
                ourNode = ourNode,
                isLocal = isLocal,
                hasConversation = hasConversation,
                onAction = onAction,
            )

            if (!isLocal) {
                SectionDivider(Modifier.padding(vertical = 8.dp))
                ManagementActions(
                    node = node,
                    canMute = canMuteFrom(ourNode),
                    canVerifyKey = canVerifyKeyFrom(ourNode, node),
                    trackedInLiveUpdate = trackedInLiveUpdate,
                    onAction = onAction,
                )
            }
        }

        TelemetricActionsSection(
            node = node,
            ourNode = ourNode,
            availableLogs = availableLogs,
            lastTracerouteTime = lastTracerouteTime,
            lastRequestNeighborsTime = lastRequestNeighborsTime,
            displayUnits = displayUnits,
            isFahrenheit = isFahrenheit,
            onAction = onAction,
            isLocal = isLocal,
            airQualityHistory = airQualityHistory,
            canRequestNeighborInfo = canRequestNeighborInfo,
            secondaryChannels = secondaryChannels,
        )
    }
}

@Composable
private fun PrimaryActionsRow(
    node: Node,
    ourNode: Node?,
    isLocal: Boolean,
    hasConversation: Boolean,
    onAction: (NodeDetailAction) -> Unit,
) {
    // Hidden for a node our radio would refuse to send to: unmessagable, or no public key on file unless we are
    // licensed. An existing thread keeps it visible so a conversation is never stranded.
    val showMessageAction =
        !isLocal &&
            node.showsDirectMessageAction(hasConversation = hasConversation, localIsLicensed = ourNode.isLicensedLocal)
    Row(
        modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showMessageAction) {
            Button(
                onClick = { onAction(NodeDetailAction.HandleNodeMenuAction(NodeMenuAction.DirectMessage(node))) },
                modifier = Modifier.weight(1f),
                colors =
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            ) {
                Icon(MeshtasticIcons.Message, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.direct_message))
            }
        }

        OutlinedButton(
            onClick = { onAction(NodeDetailAction.ShareContact) },
            modifier = if (showMessageAction) Modifier else Modifier.weight(1f),
        ) {
            Icon(MeshtasticIcons.QrCode2, contentDescription = null)
            if (!showMessageAction) {
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.share_contact))
            }
        }

        if (!isLocal) {
            OutlinedIconToggleButton(
                checked = node.isFavorite,
                onCheckedChange = { onAction(NodeDetailAction.HandleNodeMenuAction(NodeMenuAction.Favorite(node))) },
            ) {
                Icon(
                    imageVector = if (node.isFavorite) MeshtasticIcons.Favorite else MeshtasticIcons.NotFavorite,
                    contentDescription = stringResource(Res.string.favorite),
                )
            }
        }
    }
}

@Composable
private fun ManagementActions(
    node: Node,
    canMute: Boolean,
    canVerifyKey: Boolean,
    trackedInLiveUpdate: Boolean?,
    onAction: (NodeDetailAction) -> Unit,
) {
    Column {
        // Null where Live Updates do not exist; an ignored node cannot be tracked.
        if (trackedInLiveUpdate != null && !node.isIgnored) {
            SwitchListItem(
                text = stringResource(Res.string.live_update_track_in),
                leadingIcon = MeshtasticIcons.Notifications,
                checked = trackedInLiveUpdate,
                onClick = { onAction(NodeDetailAction.TrackInLiveUpdate(node.num, track = !trackedInLiveUpdate)) },
            )
        }

        if (canVerifyKey) {
            ListItem(
                text = stringResource(Res.string.key_verification_action),
                supportingText =
                if (node.manuallyVerified) stringResource(Res.string.security_verified_contact) else null,
                leadingIcon = MeshtasticIcons.ShieldCheck,
                onClick = { onAction(NodeDetailAction.HandleNodeMenuAction(NodeMenuAction.VerifyKey(node))) },
            )
        }

        SwitchListItem(
            text = stringResource(Res.string.ignore),
            leadingIcon =
            if (node.isIgnored) {
                MeshtasticIcons.VolumeMute
            } else {
                MeshtasticIcons.VolumeUp
            },
            checked = node.isIgnored,
            onClick = { onAction(NodeDetailAction.HandleNodeMenuAction(NodeMenuAction.Ignore(node))) },
        )

        if (canMute) {
            SwitchListItem(
                text = stringResource(Res.string.mute_notifications),
                leadingIcon =
                if (node.isMuted) {
                    MeshtasticIcons.VolumeOff
                } else {
                    MeshtasticIcons.VolumeUp
                },
                checked = node.isMuted,
                onClick = { onAction(NodeDetailAction.HandleNodeMenuAction(NodeMenuAction.Mute(node))) },
            )
        }

        ListItem(
            text = stringResource(Res.string.remove),
            leadingIcon = MeshtasticIcons.Delete,
            trailingIcon = null,
            textColor = MaterialTheme.colorScheme.error,
            leadingIconTint = MaterialTheme.colorScheme.error,
            onClick = { onAction(NodeDetailAction.HandleNodeMenuAction(NodeMenuAction.Remove(node))) },
        )
    }
}

/** The connected radio runs the verification, and a licensed radio on either side has no key to compare. */
internal fun canVerifyKeyFrom(ourNode: Node?, node: Node): Boolean =
    ourNode?.capabilities?.supportsKeyVerification == true && !ourNode.isLicensedLocal && !node.user.is_licensed
