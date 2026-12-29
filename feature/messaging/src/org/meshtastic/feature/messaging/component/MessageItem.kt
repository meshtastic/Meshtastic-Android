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
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.DateFormatter
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.isAckProofForged
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.a11y_message_from
import org.meshtastic.core.resources.action_react_with_emoji
import org.meshtastic.core.resources.action_select_message
import org.meshtastic.core.resources.action_show_message_status
import org.meshtastic.core.resources.action_view_original_message
import org.meshtastic.core.resources.filter_message_label
import org.meshtastic.core.resources.message_translated_label
import org.meshtastic.core.resources.reply
import org.meshtastic.core.resources.security_channel_key_message
import org.meshtastic.core.resources.security_signed_verified
import org.meshtastic.core.ui.component.AutoLinkText
import org.meshtastic.core.ui.component.HighlightedText
import org.meshtastic.core.ui.component.NODE_TINT_EMPHASIZED
import org.meshtastic.core.ui.component.NODE_TINT_MUTED
import org.meshtastic.core.ui.component.NODE_TINT_NORMAL
import org.meshtastic.core.ui.component.NodeChip
import org.meshtastic.core.ui.component.Rssi
import org.meshtastic.core.ui.component.Snr
import org.meshtastic.core.ui.component.TransportIcon
import org.meshtastic.core.ui.component.nodeBorderStroke
import org.meshtastic.core.ui.component.nodeTintedContainer
import org.meshtastic.core.ui.emoji.EmojiPickerDialog
import org.meshtastic.core.ui.icon.FormatQuote
import org.meshtastic.core.ui.icon.HopCount
import org.meshtastic.core.ui.icon.LockOpen
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Reply
import org.meshtastic.core.ui.icon.ShieldCheck
import org.meshtastic.core.ui.theme.MessageItemColors
import org.meshtastic.core.ui.theme.StatusColors.StatusGreen
import org.meshtastic.core.ui.theme.StatusColors.StatusYellow
import org.meshtastic.core.ui.theme.StatusColors.StatusYellowText
import org.meshtastic.core.ui.util.createClipEntry
import org.meshtastic.feature.messaging.receivedRelayNode

internal const val MESSAGE_STATUS_LABEL_TEST_TAG = "message_status_label"

/** Selects the persisted compact label or formats the raw display instant with platform date/time conventions. */
internal fun formatMessageTimestamp(
    message: Message,
    showFullMessageTimestamp: Boolean,
    fullDateTimeFormatter: (Long) -> String = DateFormatter::formatDateTimeShort,
): String = if (showFullMessageTimestamp) {
    fullDateTimeFormatter(message.displayTime)
} else {
    message.time
}

@OptIn(ExperimentalMaterial3Api::class)
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun MessageItem(
    modifier: Modifier = Modifier,
    node: Node,
    ourNode: Node,
    message: Message,
    selected: Boolean,
    inSelectionMode: Boolean = false,
    onReply: () -> Unit = {},
    sendReaction: (String) -> Unit = {},
    onShowReactions: () -> Unit = {},
    showUserName: Boolean = true,
    showFullMessageTimestamp: Boolean = false,
    emojis: List<Reaction> = emptyList(),
    quickEmojis: List<String> = DEFAULT_QUICK_EMOJIS,
    /** False for an archived conversation: existing reactions still render, but none can be added. */
    canReact: Boolean = true,
    /** False for an archived conversation: its channel is gone, so there is nothing to reply into. */
    canReply: Boolean = true,
    /**
     * The row's own database token, keyed into the emoji picker's state so a same-uuid row from another database cannot
     * inherit an open picker (same lifetime rule as [activeSheet]). Defaults to the row's own token so an omitted
     * parameter still guards the picker.
     */
    rowSource: DatabaseSource? = message.source,
    /**
     * Hoisted so the list can keep at most one bar open and close it on a tap anywhere else; owning it here would leave
     * every row's bar independent, and none of them able to see a tap outside their own bubble.
     */
    quickReactionsOpen: Boolean = false,
    onQuickReactionsOpenChange: (Boolean) -> Unit = {},
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    onDoubleClick: () -> Unit = {},
    onSelect: () -> Unit = {},
    onDelete: () -> Unit = {},
    onClickChip: (Node) -> Unit = {},
    resolveMention: (String) -> Node? = { null },
    onNavigateToOriginalMessage: (Int) -> Unit = {},
    onStatusClick: () -> Unit = {},
    hasSamePrev: Boolean = false,
    hasSameNext: Boolean = false,
    searchQuery: String = "",
    translationAvailable: Boolean = false,
    isDirectMessage: Boolean = false,
    /** Names the node behind a relay byte; called only when the actions sheet opens. */
    resolveRelay: (Int?) -> String? = { null },
    onTranslate: () -> Unit = {},
    onToggleTranslation: () -> Unit = {},
) = Column(
    modifier =
    modifier
        .fillMaxWidth()
        // Wider gap between sender groups, tight spacing within a group, so runs read as one unit.
        .padding(
            top =
            if (hasSamePrev) {
                2.dp
            } else {
                10.dp
            },
        ),
) {
    // Keyed on the row's own database token: a same-uuid row from another database is a different row and cannot
    // inherit this slot's sheet, while a same-database reload re-carries the token and keeps the sheet open.
    var activeSheet by remember(message.source) { mutableStateOf<ActiveSheet?>(null) }
    val clipboardManager = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    val isLocal = node.num == ourNode.num
    val timestamp = formatMessageTimestamp(message, showFullMessageTimestamp)
    val statusString = message.getStatusStringRes(isDirectMessage)
    val isDirectImplicitAck = message.status == MessageStatus.DELIVERED && isDirectMessage
    val isRetryableFailure = message.status == MessageStatus.ERROR && message.isStatusRetryable(isDirectMessage)
    val isForgedAck = isAckProofForged(message.ackProofStatus)
    // While searching, always show the original text — FTS matches and highlights apply to it, not the translation.
    val showsTranslation = message.showTranslated && message.translatedText != null && searchQuery.isEmpty()
    val bodyText = message.displayedText(searching = searchQuery.isNotEmpty())
    if (activeSheet != null) {
        KeepRowInList()
        ModalBottomSheet(onDismissRequest = { activeSheet = null }, sheetState = sheetState) {
            when (activeSheet) {
                ActiveSheet.Actions -> {
                    MessageActionsContent(
                        quickEmojis = if (canReact) quickEmojis else emptyList(),
                        canReply = canReply,
                        onReply = {
                            activeSheet = null
                            onReply()
                        },
                        onReact = { emoji ->
                            activeSheet = null
                            sendReaction(emoji)
                        },
                        onMoreReactions = { activeSheet = ActiveSheet.Emoji },
                        onCopy = {
                            activeSheet = null
                            coroutineScope.launch {
                                clipboardManager.setClipEntry(createClipEntry(bodyText, "message"))
                            }
                        },
                        onSelect = {
                            activeSheet = null
                            onSelect()
                        },
                        onDelete = {
                            activeSheet = null
                            onDelete()
                        },
                        statusString = statusString,
                        status =
                        if (isLocal) {
                            message.status
                        } else {
                            null
                        },
                        // Mesh time (rx_time), matching the bubble header. receivedTime is when this phone
                        // pulled the packet off the node, which is misleading after an offline backlog sync.
                        timestamp = timestamp,
                        // A sent message's relay is the ack's, shown in its status dialog instead.
                        relay =
                        if (message.fromLocal) {
                            null
                        } else {
                            resolveRelay(
                                receivedRelayNode(
                                    message.relayNode,
                                    message.hopsAway,
                                    message.viaMqtt,
                                    message.transportMechanism,
                                ),
                            )
                        },
                        xeddsaSigned = message.xeddsaSigned,
                        channelKeyEncrypted = message.channelKeyEncrypted,
                        ackProofStatus = message.ackProofStatus,
                        onStatus = onStatusClick,
                        translationRowState = translationRowStateFor(message, translationAvailable),
                        onTranslate = {
                            activeSheet = null
                            onTranslate()
                        },
                        onToggleTranslation = {
                            activeSheet = null
                            onToggleTranslation()
                        },
                    )
                }

                ActiveSheet.Emoji -> {
                    EmojiPickerDialog(
                        onDismiss = { activeSheet = null },
                        onConfirm = { emoji ->
                            activeSheet = null
                            sendReaction(emoji)
                        },
                    )
                }

                null -> {}
            }
        }
    }

    val containsBel = message.text.contains('\u0007')

    val nodeColor = Color(if (message.fromLocal) ourNode.colors.second else node.colors.second)
    // Match the node card: a faint node wash over the neutral surface + a node outline (more AA than a saturated
    // fill).
    val tintFraction =
        when {
            inSelectionMode && selected -> NODE_TINT_EMPHASIZED
            message.filtered || (inSelectionMode && !selected) -> NODE_TINT_MUTED
            else -> NODE_TINT_NORMAL
        }
    val containerColor = nodeTintedContainer(nodeColor, fraction = tintFraction)
    val cardBorder = nodeBorderStroke(nodeColor, active = selected)
    val contentColor = MaterialTheme.colorScheme.onSurface
    val metadataStyle = MaterialTheme.typography.labelSmall
    val messageShape =
        getMessageBubbleShape(
            cornerRadius = 18.dp,
            isSender = message.fromLocal,
            hasSamePrev = hasSamePrev,
            hasSameNext = hasSameNext,
        )
    val messageModifier =
        Modifier.padding(horizontal = 12.dp)
            .then(
                if (containsBel) {
                    Modifier.border(2.dp, color = MessageItemColors.Red, shape = messageShape)
                } else {
                    Modifier
                },
            )
    val senderName = if (message.fromLocal) ourNode.effectiveLongName else node.effectiveLongName
    val messageA11yText = stringResource(Res.string.a11y_message_from, senderName, bodyText)
    val selectLabel = stringResource(Res.string.action_select_message)
    val reactLabel = stringResource(Res.string.action_react_with_emoji)
    // Timestamp lives in the group header (Google Chat pattern) rather than inside every bubble; grouping is
    // time-windowed upstream, so the header time is always close to every message in the run.
    if (showUserName) {
        if (message.fromLocal) {
            Text(
                text = timestamp,
                modifier = Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 2.dp),
                style = metadataStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                NodeChip(node = node, onClick = onClickChip)
                Text(
                    text = node.effectiveLongName,
                    modifier = Modifier.weight(1f, fill = false),
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(text = timestamp, style = metadataStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    // Reactions live on the bubble, where the eye already is, instead of behind a modal that covers the
    // conversation.
    // Reached by long press or double tap; neither sends anything on its own, because a reaction is a real packet
    // on a
    // duty-cycled radio. The overflow button keeps the full actions sheet one tap away.
    AnimatedVisibility(
        // Stays available on an archived conversation even though its emoji are gone: this bar carries the only
        // route to the actions sheet, and copy, select, delete and status all still apply to archived messages.
        visible = quickReactionsOpen && !inSelectionMode,
        modifier = Modifier.align(if (message.fromLocal) Alignment.End else Alignment.Start),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
            shape = MaterialTheme.shapes.largeIncreased,
            tonalElevation = 3.dp,
            shadowElevation = 2.dp,
        ) {
            QuickEmojiRow(
                quickEmojis = quickEmojis,
                onReact = { emoji ->
                    onQuickReactionsOpenChange(false)
                    sendReaction(emoji)
                },
                onMoreReactions = {
                    onQuickReactionsOpenChange(false)
                    activeSheet = ActiveSheet.Emoji
                },
                onMoreActions = {
                    onQuickReactionsOpenChange(false)
                    activeSheet = ActiveSheet.Actions
                },
            )
        }
    }

    val haptics = LocalHapticFeedback.current
    val swipeThresholdPx = with(LocalDensity.current) { REPLY_SWIPE_THRESHOLD.toPx() }
    // Drag toward the reading direction, so the gesture reads the same way under RTL.
    val swipeSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val swipeOffset = remember(message.uuid) { Animatable(0f) }
    val settleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    var swipeArmed by remember(message.uuid) { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        // An archived conversation cannot send, so the swipe neither renders nor arms. Left in place it would buzz
        // at the threshold and then drop the reply silently.
        if (canReply) {
            ReplySwipeAffordance(
                progress = (swipeOffset.value * swipeSign / swipeThresholdPx).coerceIn(0f, 1f),
                modifier = Modifier.align(if (message.fromLocal) Alignment.CenterEnd else Alignment.CenterStart),
            )
        }
        Surface(
            modifier =
            Modifier.align(if (message.fromLocal) Alignment.CenterEnd else Alignment.CenterStart)
                .graphicsLayer { translationX = swipeOffset.value }
                .pointerInput(message.uuid, inSelectionMode, canReply) {
                    if (inSelectionMode || !canReply) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val reached = swipeOffset.value * swipeSign >= swipeThresholdPx
                            swipeArmed = false
                            // Fire before animating home: Animatable serializes mutations, so a fresh drag
                            // would
                            // cancel the settle coroutine and take the reply with it.
                            if (reached) onReply()
                            coroutineScope.launch { swipeOffset.animateTo(0f, settleSpec) }
                        },
                        onDragCancel = {
                            swipeArmed = false
                            coroutineScope.launch { swipeOffset.animateTo(0f, settleSpec) }
                        },
                    ) { change, dragAmount ->
                        // detectHorizontalDragGestures already applies horizontal touch slop, so this tests
                        // direction, not axis: claim the gesture only while dragging toward reply, so a
                        // back-swipe still reaches whatever is behind.
                        val next = (swipeOffset.value + dragAmount) * swipeSign
                        if (next > 0f) change.consume()
                        val clamped = next.coerceIn(0f, swipeThresholdPx * REPLY_SWIPE_OVERDRAG) * swipeSign
                        coroutineScope.launch { swipeOffset.snapTo(clamped) }
                        val reached = clamped * swipeSign >= swipeThresholdPx
                        if (reached != swipeArmed) {
                            swipeArmed = reached
                            if (reached) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    }
                }
                // Reserve space on the opposite side and cap the width so bubbles never span the
                // whole screen (keeps sender sides scannable on phones and wide layouts alike).
                .padding(
                    start = if (!message.fromLocal) 0.dp else 36.dp,
                    end = if (message.fromLocal) 0.dp else 36.dp,
                )
                .widthIn(max = 480.dp)
                .then(messageModifier)
                .clip(messageShape)
                .combinedClickable(
                    onClickLabel = if (inSelectionMode) selectLabel else null,
                    onClick = { if (quickReactionsOpen) onQuickReactionsOpenChange(false) else onClick() },
                    onLongClickLabel = if (inSelectionMode) selectLabel else reactLabel,
                    onLongClick = {
                        onLongClick()
                        if (!inSelectionMode) {
                            onQuickReactionsOpenChange(true)
                        }
                    },
                    onDoubleClick = {
                        onDoubleClick()
                        if (!inSelectionMode) onQuickReactionsOpenChange(!quickReactionsOpen)
                    },
                )
                .semantics(mergeDescendants = true) {
                    contentDescription = messageA11yText
                    role = Role.Button
                    isSensitiveData = true
                },
            color = containerColor,
            contentColor = contentColor,
            // Bubble corners follow the sender side and grouping with neighboring messages.
            shape = messageShape,
            border = cardBorder,
        ) {
            Column(modifier = Modifier.width(IntrinsicSize.Max)) {
                OriginalMessageSnippet(
                    modifier = Modifier.fillMaxWidth(),
                    message = message,
                    ourNode = ourNode,
                    onNavigateToOriginalMessage = onNavigateToOriginalMessage,
                )

                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (searchQuery.isNotEmpty()) {
                        HighlightedText(
                            text = message.text,
                            query = searchQuery,
                            style = MaterialTheme.typography.bodyLarge,
                            color = contentColor,
                        )
                    } else {
                        val mentionDisplayName =
                            remember(resolveMention) {
                                { id: String ->
                                    resolveMention(id)?.let { it.effectiveLongName.ifEmpty { it.user.short_name } }
                                }
                            }
                        AutoLinkText(
                            text = bodyText,
                            style = MaterialTheme.typography.bodyLarge,
                            color = contentColor,
                            mentionName = mentionDisplayName,
                            onMentionClick = { id -> resolveMention(id)?.let(onClickChip) },
                        )
                    }

                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (!message.fromLocal) {
                            // All mesh diagnostics (signature, signal or hops, transport) grouped in one compact
                            // run.
                            DiagnosticsRow {
                                // XEdDSA is only set on verified broadcasts, never DMs — so this never shows on a
                                // DM.
                                if (message.xeddsaSigned) {
                                    Icon(
                                        imageVector = MeshtasticIcons.ShieldCheck,
                                        contentDescription = stringResource(Res.string.security_signed_verified),
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.StatusGreen,
                                    )
                                }
                                // The conversation's lock claims public-key encryption; this reply did not have it.
                                if (message.channelKeyEncrypted) {
                                    Icon(
                                        imageVector = MeshtasticIcons.LockOpen,
                                        contentDescription =
                                        stringResource(Res.string.security_channel_key_message),
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.StatusYellow,
                                    )
                                }
                                TransportIcon(
                                    transport = message.transportMechanism,
                                    viaMqtt = message.viaMqtt,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (message.hopsAway == 0 && !message.viaMqtt) {
                                    Snr(message.snr)
                                    Rssi(message.rssi)
                                } else {
                                    Icon(
                                        imageVector = MeshtasticIcons.HopCount,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = if (message.hopsAway >= 0) message.hopsAway.toString() else "?",
                                        style = metadataStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (containsBel) {
                            Text(text = "\uD83D\uDD14")
                        }
                        if (message.filtered) {
                            Text(
                                text = stringResource(Res.string.filter_message_label),
                                style = metadataStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (showsTranslation) {
                            Text(
                                text = stringResource(Res.string.message_translated_label),
                                style = metadataStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (message.fromLocal) {
                            MessageStatusLabel(
                                status = message.status ?: MessageStatus.UNKNOWN,
                                text = stringResource(statusString.second),
                                metadataStyle = metadataStyle,
                                isWarning = isDirectImplicitAck || isRetryableFailure || isForgedAck,
                                onStatusClick = onStatusClick,
                            )
                        }
                    }
                }
            }
        }
    }

    ReactionRow(
        modifier =
        Modifier.align(if (message.fromLocal) Alignment.End else Alignment.Start)
            .padding(
                top = 2.dp,
                start = if (!message.fromLocal) 12.dp else 48.dp,
                end = if (message.fromLocal) 12.dp else 48.dp,
            ),
        reactions = if (message.fromLocal) emojis.reversed() else emojis,
        myId = ourNode.user.id,
        canReact = canReact,
        rowSource = rowSource,
        onSendReaction = sendReaction,
        onShowReactions = onShowReactions,
        onReact = { if (!inSelectionMode) onQuickReactionsOpenChange(true) },
    )
}

/** Drag distance at which a horizontal swipe on a bubble commits to a reply. */
private val REPLY_SWIPE_THRESHOLD = 64.dp

/** How far past the threshold the bubble may still be dragged, so the gesture has some give. */
private const val REPLY_SWIPE_OVERDRAG = 1.5f

/** Reply arrow revealed behind a bubble as it is dragged; [progress] runs 0..1 up to the commit threshold. */
@Composable
private fun ReplySwipeAffordance(progress: Float, modifier: Modifier = Modifier) {
    if (progress <= 0f) return
    Icon(
        imageVector = MeshtasticIcons.Reply,
        contentDescription = null,
        modifier = modifier.padding(horizontal = 14.dp).size(20.dp).alpha(progress),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private enum class ActiveSheet {
    Actions,
    Emoji,
}

internal val MessageStatusColorKey = SemanticsPropertyKey<Color>("MessageStatusColor")

/** Row grouping a received message's mesh diagnostics (signature, signal or hops, transport). */
@Composable
private fun DiagnosticsRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

@Composable
private fun MessageStatusLabel(
    status: MessageStatus,
    text: String,
    metadataStyle: TextStyle,
    isWarning: Boolean,
    onStatusClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColor = messageStatusColor(status, isWarning = isWarning)
    val colorScheme = MaterialTheme.colorScheme
    val textColor = if (statusColor == colorScheme.StatusYellow) colorScheme.StatusYellowText else statusColor
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(MESSAGE_STATUS_LABEL_TEST_TAG)
            .semantics { this[MessageStatusColorKey] = statusColor }
            .clickable(
                onClickLabel = stringResource(Res.string.action_show_message_status),
                role = Role.Button,
                onClick = onStatusClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        MessageStatusIcon(
            status = status,
            modifier = Modifier.size(14.dp),
            tint = statusColor,
            includeContentDescription = false,
        )
        Text(
            text = text,
            modifier = Modifier.weight(1f, fill = false),
            style = metadataStyle,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun translationRowStateFor(message: Message, translationAvailable: Boolean): TranslationRowState? = when {
    // Toggling a persisted translation is just a DB flag flip — offer it even when
    // the translation engine is no longer available for the current locale.
    message.translatedText != null ->
        if (message.showTranslated) TranslationRowState.ShowOriginal else TranslationRowState.ShowTranslation

    !translationAvailable || message.text.isBlank() -> null

    else -> TranslationRowState.Translate
}

@Composable
private fun OriginalMessageSnippet(
    message: Message,
    ourNode: Node,
    onNavigateToOriginalMessage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val originalMessage = message.originalMessage
    if (originalMessage != null && originalMessage.packetId != 0) {
        val originalMessageNode = if (originalMessage.fromLocal) ourNode else originalMessage.node
        // Same node-tinted treatment as the bubble (keeps onSurface text AA), but at the emphasized tint so the quoted
        // header still reads as distinct from the bubble body below it.
        val replyContainerColor =
            nodeTintedContainer(Color(originalMessageNode.colors.second), fraction = NODE_TINT_EMPHASIZED)
        val replyContentColor = MaterialTheme.colorScheme.onSurface
        // Rectangle shape — the outer message bubble's Surface clips to its
        // rounded corners, so the reply header inherits the correct top radii
        // automatically and stays square on the bottom where body text follows.
        val viewOriginalLabel = stringResource(Res.string.action_view_original_message)
        Surface(
            modifier =
            modifier
                .fillMaxWidth()
                // clickable makes this its own a11y node, so the bubble's isSensitiveData doesn't reach it
                .clickable(onClickLabel = viewOriginalLabel, role = Role.Button) {
                    onNavigateToOriginalMessage(originalMessage.packetId)
                }
                .semantics { isSensitiveData = true },
            contentColor = replyContentColor,
            color = replyContainerColor,
            shape = RectangleShape,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    MeshtasticIcons.FormatQuote,
                    contentDescription = stringResource(Res.string.reply),
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = originalMessageNode.user.short_name,
                    style = MaterialTheme.typography.labelMediumEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = originalMessage.text,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
