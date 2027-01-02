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
package org.meshtastic.feature.messaging.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.model.getMessageStatusDetailRes
import org.meshtastic.core.model.getMessageStatusStringRes
import org.meshtastic.core.model.hasDisplayName
import org.meshtastic.core.model.isAckProofForged
import org.meshtastic.core.model.isMessageStatusRetryable
import org.meshtastic.core.model.util.getShortDateTime
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.ack_relayed_by
import org.meshtastic.core.resources.action_react_with_emoji
import org.meshtastic.core.resources.react
import org.meshtastic.core.resources.relayed_by
import org.meshtastic.core.resources.security_signed_verified
import org.meshtastic.core.resources.you
import org.meshtastic.core.ui.component.Rssi
import org.meshtastic.core.ui.component.Snr
import org.meshtastic.core.ui.component.TransportIcon
import org.meshtastic.core.ui.emoji.EmojiPickerDialog
import org.meshtastic.core.ui.icon.AddReaction
import org.meshtastic.core.ui.icon.HopCount
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.ShieldCheck
import org.meshtastic.core.ui.theme.StatusColors.StatusGreen
import org.meshtastic.core.ui.theme.StatusColors.StatusYellow
import org.meshtastic.feature.messaging.DeliveryInfo
import org.meshtastic.feature.messaging.MessageListPagedState
import org.meshtastic.feature.messaging.receivedRelayNode
import org.meshtastic.feature.messaging.relayNodeLabel

@Composable
internal fun ReactionItem(
    modifier: Modifier = Modifier,
    emoji: String,
    emojiCount: Int = 1,
    status: MessageStatus = MessageStatus.UNKNOWN,
    isWarning: Boolean = false,
    onClick: () -> Unit = {},
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val isSending = status == MessageStatus.QUEUED || status == MessageStatus.ENROUTE
    val isError = status == MessageStatus.ERROR

    Surface(
        modifier =
        modifier
            // Clickable wraps the M3 touch-target expansion, so the hit area meets the 44dp
            // minimum while the drawn pill stays compact.
            .combinedClickable(onClick = onClick, onLongClickLabel = onLongClickLabel, onLongClick = onLongClick)
            .minimumInteractiveComponentSize()
            .then(if (isSending) Modifier.graphicsLayer(alpha = 0.5f) else Modifier),
        color =
        when {
            isError -> MaterialTheme.colorScheme.errorContainer
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        },
        shape = if (emojiCount > 1) MaterialTheme.shapes.small else CircleShape,
        border =
        BorderStroke(
            width = 1.dp,
            color =
            when {
                isError -> MaterialTheme.colorScheme.error
                isWarning -> MaterialTheme.colorScheme.StatusYellow
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = emoji, style = MaterialTheme.typography.labelMedium)
            if (emojiCount > 1) {
                Text(
                    text = emojiCount.toString(),
                    style = MaterialTheme.typography.labelMediumEmphasized,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReactionRow(
    modifier: Modifier = Modifier,
    reactions: List<Reaction> = emptyList(),
    myId: String? = null,
    /** False for an archived conversation: existing reactions still show, but nothing new can be added. */
    canReact: Boolean = true,
    /** The row's database token, keyed into the picker's state so a replacement row cannot inherit it. */
    rowSource: DatabaseSource? = null,
    onSendReaction: (String) -> Unit = {},
    onShowReactions: () -> Unit = {},
    /** Offers emoji to pick from. A press on a badge must not send, because a reaction cannot be taken back. */
    onReact: () -> Unit = {},
) {
    val emojiGroups = reactions.groupBy { it.emoji }
    val reactLabel = stringResource(Res.string.action_react_with_emoji)

    AnimatedVisibility(emojiGroups.isNotEmpty(), modifier = modifier) {
        LazyRow(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(emojiGroups.entries.toList(), key = { it.key }) { entry ->
                val emoji = entry.key
                val reactions = entry.value
                val localReaction = reactions.find { it.user.id == NodeAddress.ID_LOCAL || it.user.id == myId }
                ReactionItem(
                    emoji = emoji,
                    emojiCount = reactions.size,
                    status = localReaction?.status ?: MessageStatus.RECEIVED,
                    isWarning = localReaction != null && isAckProofForged(localReaction.ackProofStatus),
                    onClick = onShowReactions,
                    onLongClickLabel = if (canReact) reactLabel else null,
                    onLongClick = if (canReact) onReact else null,
                )
            }
            if (canReact) {
                item { AddReactionButton(rowSource = rowSource, onSendReaction = onSendReaction) }
            }
        }
    }
}

@Composable
internal fun AddReactionButton(
    modifier: Modifier = Modifier,
    /** The row's database token: a picker on a replaced row must not survive the swap (see [ReactionRow]). */
    rowSource: DatabaseSource? = null,
    onSendReaction: (String) -> Unit = {},
) {
    var showEmojiPickerDialog by remember(rowSource) { mutableStateOf(false) }
    if (showEmojiPickerDialog) {
        KeepRowInList()
        EmojiPickerDialog(
            onConfirm = { selectedEmoji ->
                showEmojiPickerDialog = false
                onSendReaction(selectedEmoji)
            },
            onDismiss = { showEmojiPickerDialog = false },
        )
    }
    Surface(
        onClick = { showEmojiPickerDialog = true },
        modifier = modifier.minimumInteractiveComponentSize().size(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = CircleShape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)),
    ) {
        Icon(
            imageVector = MeshtasticIcons.AddReaction,
            contentDescription = stringResource(Res.string.react),
            modifier = Modifier.padding(6.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The aggregated reactions dialog for one captured reaction list, resolved under the row's own database token by the
 * caller (see MessageListPaged.ReactionDialogTarget): a superseded dialog's resend would aim at a replacement row.
 */
@Composable
internal fun ReactionsDialog(
    state: MessageListPagedState,
    reactions: List<Reaction>,
    onSendReaction: (Reaction) -> Unit,
    onDismiss: () -> Unit,
) {
    val reactorNames =
        remember(state.nodes) { state.nodes.filter { it.hasDisplayName }.associate { it.user.id to it.displayName } }
    ReactionDialog(
        reactions = reactions,
        myId = state.ourNode?.user?.id,
        reactorNames = reactorNames,
        resolveRelay = { relay -> relayNodeLabel(relay, state.nodes, state.ourNode?.num) },
        canReact = state.canReact,
        onDismiss = onDismiss,
        onResend = onSendReaction,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Suppress("LongMethod", "CyclomaticComplexity", "CyclomaticComplexMethod")
@Composable
internal fun ReactionDialog(
    reactions: List<Reaction>,
    onDismiss: () -> Unit = {},
    myId: String? = null,
    /** Reactor id to local display name, for reactors the user has renamed. */
    reactorNames: Map<String, String> = emptyMap(),
    /** Names the node behind a relay byte. */
    resolveRelay: (Int?) -> String? = { null },
    /** False for an archived conversation: a failed reaction cannot be retried there. */
    canReact: Boolean = true,
    onResend: (Reaction) -> Unit = {},
) = ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState =
    rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    ),
) {
    val groupedEmojis = reactions.groupBy { it.emoji }
    var selectedEmoji by remember { mutableStateOf<String?>(null) }
    val filteredReactions = selectedEmoji?.let { groupedEmojis[it] ?: emptyList() } ?: reactions

    var showStatusDialog by remember { mutableStateOf<Reaction?>(null) }
    showStatusDialog?.let { reaction ->
        val isDirectMessage = NodeAddress.fromString(reaction.to) !is NodeAddress.Broadcast
        val (title, text) =
            getMessageStatusStringRes(
                reaction.status,
                reaction.routingError,
                isDirectMessage,
                reaction.ackProofStatus,
            )

        DeliveryInfo(
            title = title,
            text = text,
            detail = getMessageStatusDetailRes(reaction.status, reaction.routingError),
            resendOption =
            canReact && isMessageStatusRetryable(reaction.status, reaction.routingError, isDirectMessage),
            onConfirm = {
                onResend(reaction)
                showStatusDialog = null
            },
            onDismiss = { showStatusDialog = null },
            relays = reaction.relays,
            relay =
            resolveRelay(reaction.relayNode)?.let {
                stringResource(if (isDirectMessage) Res.string.ack_relayed_by else Res.string.relayed_by, it)
            },
        )
    }

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        items(groupedEmojis.entries.toList(), key = { it.key }) { entry ->
            val emoji = entry.key
            val reactions = entry.value
            val localReaction = reactions.find { it.user.id == NodeAddress.ID_LOCAL || it.user.id == myId }
            val isSending =
                localReaction?.status == MessageStatus.QUEUED || localReaction?.status == MessageStatus.ENROUTE
            FilterChip(
                selected = selectedEmoji == emoji,
                onClick = { selectedEmoji = if (selectedEmoji == emoji) null else emoji },
                label = { Text(text = "$emoji${reactions.size}", style = MaterialTheme.typography.bodyMedium) },
                modifier = if (isSending) Modifier.graphicsLayer(alpha = 0.5f) else Modifier,
            )
        }
    }

    HorizontalDivider(Modifier.padding(vertical = 8.dp))

    LazyColumn(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(filteredReactions, key = { reaction -> "${reaction.user.id}:${reaction.emoji}" }) { reaction ->
            Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val isLocal = reaction.user.id == myId || reaction.user.id == NodeAddress.ID_LOCAL
                    val name = reactorNames[reaction.user.id] ?: reaction.user.long_name
                    val displayName =
                        if (isLocal) {
                            "$name (${stringResource(Res.string.you)})"
                        } else {
                            name
                        }
                    Row(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = displayName,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        // Set only on verified broadcasts, so a DM reaction never shows it.
                        if (!isLocal && reaction.xeddsaSigned) {
                            Icon(
                                imageVector = MeshtasticIcons.ShieldCheck,
                                contentDescription = stringResource(Res.string.security_signed_verified),
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.StatusGreen,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isLocal) {
                            MessageStatusButton(
                                status = reaction.status,
                                fromLocal = true,
                                isWarning = isAckProofForged(reaction.ackProofStatus),
                                onStatusClick = { showStatusDialog = reaction },
                            )
                        }
                        Text(text = reaction.emoji, style = MaterialTheme.typography.titleLarge)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 0.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Local reactions now carry a null rssi; pre-schema-51 rows stored 0, so a legacy
                    // 0 dBm reading stays indistinguishable from "no reading" and remains hidden.
                    val isLocalOrPreDbUpdateReaction = reaction.rssi == null || reaction.rssi == 0
                    reaction.transportMechanism?.let { transport ->
                        TransportIcon(
                            transport = transport,
                            viaMqtt = reaction.viaMqtt,
                            modifier = Modifier.padding(end = 6.dp).size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!isLocalOrPreDbUpdateReaction) {
                        if (reaction.hopsAway == 0 && !reaction.viaMqtt) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Snr(reaction.snr)
                                Rssi(reaction.rssi)
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Icon(
                                    imageVector = MeshtasticIcons.HopCount,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = reaction.hopsAway.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Text(text = getShortDateTime(reaction.timestamp), style = MaterialTheme.typography.labelSmall)
                }
                // A sent reaction's relay is the ack's, shown in its status dialog instead.
                val receivedRelay =
                    if (reaction.user.id == myId || reaction.user.id == NodeAddress.ID_LOCAL) {
                        null
                    } else {
                        resolveRelay(
                            receivedRelayNode(
                                reaction.relayNode,
                                reaction.hopsAway,
                                reaction.viaMqtt,
                                reaction.transportMechanism,
                            ),
                        )
                    }
                receivedRelay?.let {
                    Text(
                        text = stringResource(Res.string.relayed_by, it),
                        modifier = Modifier.padding(bottom = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
