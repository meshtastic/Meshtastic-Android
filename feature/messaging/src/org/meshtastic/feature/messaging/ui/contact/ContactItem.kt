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
package org.meshtastic.feature.messaging.ui.contact

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.DateFormatter
import org.meshtastic.core.model.Contact
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.archived_channel
import org.meshtastic.core.resources.contact_draft_prefix
import org.meshtastic.core.resources.contact_pinned
import org.meshtastic.core.resources.muted_on_radio
import org.meshtastic.core.resources.select
import org.meshtastic.core.ui.component.SecurityIcon
import org.meshtastic.core.ui.icon.History
import org.meshtastic.core.ui.icon.Keep
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.VolumeOff
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.proto.ChannelSet

@Suppress("LongMethod")
@Composable
fun ContactItem(
    contact: Contact,
    selected: Boolean,
    modifier: Modifier = Modifier,
    isActive: Boolean = false,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    onNodeChipClick: () -> Unit = {},
    channels: ChannelSet? = null,
    inSelectionMode: Boolean = false,
) = with(contact) {
    val isOutlined = !selected && !isActive

    val colors =
        if (isOutlined) {
            CardDefaults.outlinedCardColors(containerColor = Color.Transparent)
        } else {
            val containerColor =
                if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }
            CardDefaults.cardColors(containerColor = containerColor)
        }

    val border =
        if (isOutlined) {
            CardDefaults.outlinedCardBorder()
        } else {
            null
        }

    val shape = CardDefaults.shape
    Card(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(shape)
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = stringResource(Res.string.select),
                onLongClick = onLongClick,
            )
            .semantics { if (inSelectionMode) this.selected = selected },
        shape = shape,
        colors = colors,
        border = border,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
            ContactHeader(contact = contact, channels = channels, onNodeChipClick = onNodeChipClick)

            ChatMetadata(modifier = Modifier.padding(top = 4.dp), contact = contact)
        }
    }
}

@Composable
private fun ContactHeader(
    contact: Contact,
    channels: ChannelSet?,
    modifier: Modifier = Modifier,
    onNodeChipClick: () -> Unit = {},
) {
    val colors =
        contact.nodeColors?.let {
            AssistChipDefaults.assistChipColors(labelColor = Color(it.first), containerColor = Color(it.second))
        } ?: AssistChipDefaults.assistChipColors()

    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        AssistChip(
            onClick = onNodeChipClick,
            modifier = Modifier.width(IntrinsicSize.Min).semantics { contentDescription = contact.shortName },
            label = {
                Text(
                    text = contact.shortName,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                )
            },
            colors = colors,
        )

        // Show unlock icon for broadcast with default PSK
        val isBroadcast = with(contact.contactKey) { getOrNull(1) == '^' || endsWith("^all") || endsWith("^broadcast") }

        if (contact.isRetired) {
            // The channel is gone, so there is no key state left to report; say the conversation is archived instead.
            Icon(
                imageVector = MeshtasticIcons.History,
                contentDescription = stringResource(Res.string.archived_channel),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        } else if (isBroadcast && channels != null) {
            ContactKey(contact.contactKey).channelOrNull?.let { index -> SecurityIcon(channels, index) }
        }

        Text(
            modifier = Modifier.padding(start = 8.dp).weight(1f),
            style = MaterialTheme.typography.bodyLargeEmphasized,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            text = contact.longName,
        )
        Text(
            text = contact.lastMessageTime?.let { DateFormatter.formatShortDate(it) }.orEmpty(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier,
        )
    }
}

private const val UNREAD_MESSAGE_LIMIT = 99

@Composable
private fun ChatMetadata(contact: Contact, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // An unsent draft outranks the last message: it is the thing this row is waiting on the user for.
        val hasDraft = contact.draft.isNotBlank()
        Text(
            text =
            if (hasDraft) {
                stringResource(Res.string.contact_draft_prefix, contact.draft)
            } else {
                contact.lastMessageText.orEmpty()
            },
            modifier = Modifier.weight(1f).semantics { isSensitiveData = true },
            style = MaterialTheme.typography.bodyMedium,
            color = if (hasDraft) MaterialTheme.colorScheme.tertiary else Color.Unspecified,
            overflow = TextOverflow.Ellipsis,
            maxLines = 2,
        )
        AnimatedVisibility(visible = contact.isPinned) {
            Icon(
                modifier = Modifier.padding(start = 4.dp).size(18.dp),
                imageVector = MeshtasticIcons.Keep,
                contentDescription = stringResource(Res.string.contact_pinned),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        AnimatedVisibility(visible = contact.isMuted || contact.isRadioMuted) {
            Icon(
                modifier = Modifier.padding(start = 4.dp).size(20.dp),
                imageVector = MeshtasticIcons.VolumeOff,
                contentDescription = if (contact.isRadioMuted) stringResource(Res.string.muted_on_radio) else null,
            )
        }
        AnimatedVisibility(modifier = Modifier.padding(start = 4.dp), visible = contact.unreadCount > 0) {
            val text =
                if (contact.unreadCount > UNREAD_MESSAGE_LIMIT) {
                    "$UNREAD_MESSAGE_LIMIT+"
                } else {
                    contact.unreadCount.toString()
                }

            Text(
                text = text,
                modifier =
                Modifier.background(MaterialTheme.colorScheme.primary, shape = CircleShape)
                    .defaultMinSize(minWidth = 20.dp)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
    }
}

/**
 * A live channel row above the same conversation once its channel has left the radio.
 *
 * The archived row is the point: it keeps the name the channel had (its slot now belongs to someone else), swaps the
 * key-state lock for a history icon, and is flagged unmessageable.
 */
@PreviewLightDark
@Composable
fun ContactItemArchivedPreview() {
    AppTheme {
        Surface {
            Column {
                ContactItem(
                    contact =
                    Contact(
                        contactKey = ContactKey.broadcast(0).value,
                        shortName = "0",
                        longName = "LongFast",
                        lastMessageTime = null,
                        lastMessageText = "On the air",
                        unreadCount = 0,
                        messageCount = 1,
                        isMuted = false,
                        isUnmessageable = false,
                    ),
                    selected = false,
                )
                ContactItem(
                    contact =
                    Contact(
                        contactKey = ContactKey.retiredBroadcast("a1b2c3d4").value,
                        shortName = "VCFM",
                        longName = "VCFMW",
                        lastMessageTime = null,
                        lastMessageText = "See you next year",
                        unreadCount = 0,
                        messageCount = 42,
                        isMuted = false,
                        isUnmessageable = true,
                        isRetired = true,
                    ),
                    selected = false,
                )
            }
        }
    }
}
