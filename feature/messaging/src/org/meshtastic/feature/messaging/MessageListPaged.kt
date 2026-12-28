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
package org.meshtastic.feature.messaging

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import org.meshtastic.core.common.util.isSameLocalDay
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.ui.component.ListScrollbar
import org.meshtastic.feature.messaging.component.DateSeparator
import org.meshtastic.feature.messaging.component.MessageItem
import org.meshtastic.feature.messaging.component.MessageStatusDialog
import org.meshtastic.feature.messaging.component.ReactionsDialog
import org.meshtastic.feature.messaging.component.UnreadMessagesDivider
import kotlin.math.abs

private const val HEX_RADIX = 16

/**
 * Messages merge into one visual group only when they are from the same sender AND close in time. The group header
 * carries the run's only timestamp, so a run must never span messages minutes apart from what the header shows.
 */
internal const val GROUPING_WINDOW_MILLIS = 10 * 60 * 1000L

// Gap measured on displayTime (mesh time), not receivedTime: a backlog sync after being offline delivers hours of
// conversation with near-identical receipt times, which would otherwise collapse into one block under a single header.
internal fun isSameGroup(older: Message, newer: Message): Boolean = older.fromLocal == newer.fromLocal &&
    (newer.fromLocal || older.node.num == newer.node.num) &&
    abs(newer.displayTime - older.displayTime) <= GROUPING_WINDOW_MILLIS

internal data class MessageListHandlers(
    /** The resolved row is passed with its own database token, which the read acknowledgment is admitted against. */
    val onUnreadChanged: (Message, Long) -> Unit,
    /** Sends a reaction for a row; the row's own database token rides along and is admitted before the send. */
    val onSendReaction: (String, Int, DatabaseSource?) -> Unit,
    val onClickChip: (Node) -> Unit,
    val onDeleteMessages: (Message) -> Unit,
    /** Replaces a failed message with a fresh send of its text; the action decides whether sending is allowed. */
    val onResendMessage: (Message) -> Unit,
    val onReply: (Message?) -> Unit,
    val onTranslate: (Message) -> Unit = {},
    val onToggleTranslation: (Message) -> Unit = {},
)

internal data class MessageListPagedState(
    val nodes: List<Node>,
    val ourNode: Node?,
    val messages: LazyPagingItems<Message>,
    val selection: MessageSelection,
    val contactKey: String,
    /**
     * Token the repository currently publishes for paged rows. Invalidation only: the list drops captured state (the
     * open quick-reaction bar, an open reactions or status dialog) scoped to a superseded database with it, and the
     * unread divider only lands on rows carrying it. Rows are never labeled from it — they carry their own token.
     */
    val messageSource: DatabaseSource? = null,
    val firstUnreadMessageUuid: Long? = null,
    val hasUnreadMessages: Boolean = false,
    val filteredCount: Int = 0,
    val showFiltered: Boolean = false,
    val filteringDisabled: Boolean = false,
    val searchQuery: String = "",
    val translationAvailable: Boolean = false,
    val showFullMessageTimestamps: Boolean = false,
    /** False for an archived conversation: existing reactions still render, but none can be added. */
    val canReact: Boolean = true,
    /** False for an archived conversation: its channel is gone, so nothing can be sent or resent into it. */
    val canSend: Boolean = true,
)

@Composable
internal fun MessageListPaged(
    state: MessageListPagedState,
    handlers: MessageListHandlers,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    quickEmojis: List<String> = emptyList(),
) {
    val haptics = LocalHapticFeedback.current
    val inSelectionMode by remember { derivedStateOf { state.selection.selectedIds.value.isNotEmpty() } }

    // Optimization: Pre-calculate map for O(1) lookup in list items to avoid O(N) linear search during scrolling.
    val nodeMap = remember(state.nodes) { state.nodes.associateBy { it.num } }
    val isDirectMessageConversation =
        remember(state.contactKey) { ContactKey(state.contactKey).addressString != NodeAddress.ID_BROADCAST }

    var showStatusDialog by remember { mutableStateOf<Message?>(null) }
    // Dismissed on a differing-source publication, exactly as the pending delete dialog is dropped.
    LaunchedEffect(state.messageSource) {
        showStatusDialog?.takeIf { it.source != state.messageSource }?.let { showStatusDialog = null }
    }
    showStatusDialog?.let { clicked ->
        StatusDialog(
            state = state,
            clicked = clicked,
            isDirectMessage = isDirectMessageConversation,
            onResend = {
                handlers.onResendMessage(it)
                showStatusDialog = null
            },
            onDismiss = { showStatusDialog = null },
        )
    }

    var showReactionDialog by remember { mutableStateOf<ReactionDialogTarget?>(null) }
    // Same invalidation as the status dialog: a superseded dialog's resend would aim at a replacement row.
    LaunchedEffect(state.messageSource) {
        val open = showReactionDialog
        if (open != null && open.source != state.messageSource) showReactionDialog = null
    }
    showReactionDialog?.let { target ->
        ReactionsDialog(
            state = state,
            reactions = target.reactions,
            onSendReaction = {
                // The retry acts on the token the dialog was displayed under.
                handlers.onSendReaction(it.emoji, it.replyId, target.source)
                showReactionDialog = null
            },
            onDismiss = { showReactionDialog = null },
        )
    }

    val coroutineScope = rememberCoroutineScope()

    // Disable auto-scroll when any dialog is open to prevent list jumping
    val hasDialogOpen = showStatusDialog != null || showReactionDialog != null

    // Track unread count based on scroll position
    UpdateUnreadCountPaged(
        listState = listState,
        messages = state.messages,
        messageSource = state.messageSource,
        onUnreadChange = handlers.onUnreadChanged,
    )

    // Auto-scroll to bottom when new messages arrive
    AutoScrollToBottomPaged(
        listState = listState,
        messages = state.messages,
        hasUnreadMessages = state.hasUnreadMessages,
        hasDialogOpen = hasDialogOpen,
    )

    MessageListPagedContent(
        listState = listState,
        state = state,
        nodeMap = nodeMap,
        handlers = handlers,
        inSelectionMode = inSelectionMode,
        coroutineScope = coroutineScope,
        haptics = haptics,
        isDirectMessageConversation = isDirectMessageConversation,
        onShowStatusDialog = { showStatusDialog = it },
        onShowReactions = { reactions, source -> showReactionDialog = ReactionDialogTarget(reactions, source) },
        modifier = modifier,
        quickEmojis = quickEmojis,
    )
}

/** The reactions a dialog acts on, captured with the token of the row they were displayed under. */
private data class ReactionDialogTarget(val reactions: List<Reaction>, val source: DatabaseSource?)

/**
 * The delivery-status dialog for the clicked row. It re-resolves the live row so an ack landing while the dialog is
 * open updates its status and relay — matched on uuid AND the captured row's token, so a colliding row from another
 * database is never adopted.
 */
@Composable
private fun StatusDialog(
    state: MessageListPagedState,
    clicked: Message,
    isDirectMessage: Boolean,
    onResend: (Message) -> Unit,
    onDismiss: () -> Unit,
) {
    val message =
        state.messages.itemSnapshotList.items.firstOrNull {
            it.uuid == clicked.uuid && it.source == clicked.source
        } ?: clicked
    MessageStatusDialog(
        message = message,
        isDirectMessage = isDirectMessage,
        relayNodeLabel = relayNodeLabel(message.relayNode, state.nodes, state.ourNode?.num),
        resendOption = message.isStatusRetryable(isDirectMessage) && state.canSend,
        onResend = { onResend(message) },
        onDismiss = onDismiss,
    )
}

@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
private fun MessageListPagedContent(
    listState: LazyListState,
    state: MessageListPagedState,
    nodeMap: Map<Int, Node>,
    handlers: MessageListHandlers,
    inSelectionMode: Boolean,
    coroutineScope: CoroutineScope,
    haptics: HapticFeedback,
    isDirectMessageConversation: Boolean,
    onShowStatusDialog: (Message) -> Unit,
    onShowReactions: (List<Reaction>, DatabaseSource?) -> Unit,
    modifier: Modifier = Modifier,
    quickEmojis: List<String>,
) {
    // Calculate unread divider position using snapshot to avoid side-effects and improve performance
    // Optimized: Use full snapshot index to correctly match LazyColumn index range
    val unreadDividerIndex by
        remember(state.messages.itemCount, state.firstUnreadMessageUuid, state.messageSource) {
            derivedStateOf {
                // The anchor uuid is only unique within one database, so the divider only lands on a row the
                // published token supplied — a stale generation's colliding row never takes it.
                val uuid = state.firstUnreadMessageUuid ?: return@derivedStateOf null
                state.messages.itemSnapshotList
                    .indexOfFirst { it?.uuid == uuid && it?.source == state.messageSource }
                    .takeIf { it != -1 }
            }
        }

    // Disable animations during scroll to prevent jank/stutter
    val enableAnimations by remember { derivedStateOf { !listState.isScrollInProgress } }

    // One bar at a time, owned above the rows: a row cannot see a tap that lands on another row or on the space
    // between them, and two rows owning their own state could both be open at once.
    var openReactionBarFor by remember { mutableStateOf<Long?>(null) }

    // The bar is keyed by a bare local uuid: once a different database publishes, the rows it names are replaced,
    // so drop it instead of letting an emoji tap react to a replacement row that reused the uuid.
    LaunchedEffect(state.messageSource) { openReactionBarFor = null }

    // Back closes it too: it is transient UI, and leaving it open would make Back look unresponsive.
    val reactionBarBackState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = reactionBarBackState,
        isBackEnabled = openReactionBarFor != null,
        onBackCompleted = { openReactionBarFor = null },
    )

    Box(
        modifier =
        modifier.fillMaxSize().pointerInput(Unit) {
            // Only taps no row consumed reach here, so this closes on the background without stealing a tap meant
            // for a bubble or an emoji.
            detectTapGestures { openReactionBarFor = null }
        },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(
                count = state.messages.itemCount,
                key = state.messages.itemKey { it.uuid },
                contentType = state.messages.itemContentType { "message" },
            ) { index ->
                val message = state.messages[index]
                val visuallyPrevMessage = if (index < state.messages.itemCount - 1) state.messages[index + 1] else null
                val visuallyNextMessage = if (index > 0) state.messages[index - 1] else null

                val hasSamePrev =
                    message != null && visuallyPrevMessage != null && isSameGroup(visuallyPrevMessage, message)

                val hasSameNext =
                    message != null && visuallyNextMessage != null && isSameGroup(message, visuallyNextMessage)

                if (message != null) {
                    val isFirstUnread = state.hasUnreadMessages && unreadDividerIndex == index
                    val itemModifier = if (enableAnimations) Modifier.animateItem() else Modifier
                    // The separator belongs above the first message of each local day. At the top of the loaded
                    // range there is no older message to compare against, so only label it once paging has
                    // confirmed there is nothing older — otherwise the label would move as pages arrive.
                    val startsNewDay =
                        if (visuallyPrevMessage != null) {
                            !isSameLocalDay(visuallyPrevMessage.displayTime, message.displayTime)
                        } else {
                            state.messages.loadState.append.endOfPaginationReached
                        }

                    // One layout with or without the labels: they come and go as pages reload, and a row that changed
                    // layout would lose its open sheet.
                    Column(modifier = itemModifier) {
                        if (startsNewDay) DateSeparator(timestampMillis = message.displayTime)
                        if (isFirstUnread) UnreadMessagesDivider()
                        RenderPagedChatMessageRow(
                            message = message,
                            state = state,
                            nodeMap = nodeMap,
                            handlers = handlers,
                            inSelectionMode = inSelectionMode,
                            coroutineScope = coroutineScope,
                            haptics = haptics,
                            isDirectMessageConversation = isDirectMessageConversation,
                            listState = listState,
                            onShowStatusDialog = onShowStatusDialog,
                            onShowReactions = onShowReactions,
                            showUserName = !hasSamePrev,
                            hasSamePrev = hasSamePrev,
                            hasSameNext = hasSameNext,
                            quickEmojis = quickEmojis,
                            openReactionBarFor = openReactionBarFor,
                            onOpenReactionBarChange = { openReactionBarFor = it },
                        )
                    }
                }
            }

            // Loading indicator at the end (top when reversed) when loading more items
            state.messages.apply {
                when {
                    loadState.append is LoadState.Loading -> {
                        item(key = "append_loading", contentType = "loading") {
                            AppendLoadingIndicator()
                        }
                    }
                }
            }
        }
        ListScrollbar(listState)
    }
}

@Suppress("LongParameterList", "LongMethod")
@Composable
private fun RenderPagedChatMessageRow(
    message: Message,
    state: MessageListPagedState,
    nodeMap: Map<Int, Node>,
    handlers: MessageListHandlers,
    inSelectionMode: Boolean,
    coroutineScope: CoroutineScope,
    haptics: HapticFeedback,
    isDirectMessageConversation: Boolean,
    listState: LazyListState,
    onShowStatusDialog: (Message) -> Unit,
    onShowReactions: (List<Reaction>, DatabaseSource?) -> Unit,
    modifier: Modifier = Modifier,
    showUserName: Boolean,
    hasSamePrev: Boolean,
    hasSameNext: Boolean,
    openReactionBarFor: Long?,
    onOpenReactionBarChange: (Long?) -> Unit,
    quickEmojis: List<String>,
) {
    val ourNode = state.ourNode ?: return
    val selected by
        remember(message.uuid, state.selection.selectedIds.value) {
            derivedStateOf { state.selection.selectedIds.value.contains(message.uuid) }
        }
    val node = nodeMap[message.node.num] ?: message.node

    // Resolve an @mention token ("!<hex>" = numeric node id) back to its node for live name + tap-to-open.
    val resolveMention: (String) -> Node? =
        remember(nodeMap) { { id -> id.removePrefix("!").toLongOrNull(HEX_RADIX)?.toInt()?.let { nodeMap[it] } } }
    val resolveRelay: (Int?) -> String? =
        remember(state.nodes, ourNode.num) { { relay -> relayNodeLabel(relay, state.nodes, ourNode.num) } }

    MessageItem(
        modifier = modifier,
        node = node,
        ourNode = ourNode,
        message = message,
        selected = selected,
        inSelectionMode = inSelectionMode,
        quickReactionsOpen = openReactionBarFor == message.uuid,
        onQuickReactionsOpenChange = { open -> onOpenReactionBarChange(if (open) message.uuid else null) },
        // A tap that closes another row's bar is spent doing just that, the same way the owning row swallows it.
        onClick = {
            when {
                openReactionBarFor != null -> onOpenReactionBarChange(null)
                inSelectionMode -> state.selection.toggle(message)
            }
        },
        onLongClick = {
            if (inSelectionMode) {
                state.selection.toggle(message)
            }
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        },
        onSelect = { state.selection.toggle(message) },
        onDelete = { handlers.onDeleteMessages(message) },
        onClickChip = handlers.onClickChip,
        resolveMention = resolveMention,
        onStatusClick = { onShowStatusDialog(message) },
        onReply = { handlers.onReply(message) },
        emojis = message.emojis,
        rowSource = message.source,
        showUserName = showUserName,
        showFullMessageTimestamp = state.showFullMessageTimestamps,
        sendReaction = { emoji ->
            val hasReacted =
                message.emojis.any { reaction ->
                    (
                        reaction.user.id == ourNode.user.id ||
                            reaction.user.id == org.meshtastic.core.model.NodeAddress.ID_LOCAL
                        ) && reaction.emoji == emoji
                }
            if (!hasReacted) {
                handlers.onSendReaction(emoji, message.packetId, message.source)
            }
        },
        onShowReactions = { onShowReactions(message.emojis, message.source) },
        onNavigateToOriginalMessage = {
            coroutineScope.launch {
                // Note: With pagination, we can't guarantee the original message is loaded
                // Optimized: Use snapshot to find index to avoid side-effects during search
                val targetIndex =
                    state.messages.itemSnapshotList.indexOfFirst { it?.packetId == message.replyId }.takeIf { it != -1 }

                if (targetIndex != null) {
                    listState.animateScrollToItem(index = targetIndex)
                }
            }
        },
        hasSamePrev = hasSamePrev,
        hasSameNext = hasSameNext,
        quickEmojis = quickEmojis,
        canReact = state.canReact,
        canReply = state.canSend,
        searchQuery = state.searchQuery,
        translationAvailable = state.translationAvailable,
        isDirectMessage = isDirectMessageConversation,
        resolveRelay = resolveRelay,
        onTranslate = { handlers.onTranslate(message) },
        onToggleTranslation = { handlers.onToggleTranslation(message) },
    )
}

@Suppress("CyclomaticComplexMethod")
@Composable
private fun AutoScrollToBottomPaged(
    listState: LazyListState,
    messages: LazyPagingItems<Message>,
    hasUnreadMessages: Boolean,
    hasDialogOpen: Boolean = false,
    itemThreshold: Int = 3,
) = with(listState) {
    // Cache whether we were at the bottom - only update when not actively scrolling
    // This prevents stuttering while still tracking position for auto-scroll
    var cachedAtBottom by remember { mutableStateOf(true) }

    val isCurrentlyAtBottom by
        remember(hasUnreadMessages, hasDialogOpen) {
            derivedStateOf {
                if (hasDialogOpen) {
                    false
                } else {
                    val isAtBottom =
                        firstVisibleItemIndex == 0 &&
                            firstVisibleItemScrollOffset <= UnreadUiDefaults.AUTO_SCROLL_BOTTOM_OFFSET_TOLERANCE
                    val isNearBottom = firstVisibleItemIndex <= itemThreshold
                    isAtBottom || (!hasUnreadMessages && isNearBottom)
                }
            }
        }

    // Update cached position only when scroll is idle to prevent stuttering
    LaunchedEffect(isScrollInProgress) {
        if (!isScrollInProgress) {
            cachedAtBottom = isCurrentlyAtBottom
        }
    }

    // Consolidated scroll logic to prevent race conditions
    // Fixes issue where multiple scroll operations could trigger simultaneously
    // by unifying all scroll triggers into a single LaunchedEffect
    LaunchedEffect(messages.itemCount) {
        // Use cached position (captured when scroll was idle) to decide if we should auto-scroll
        // This prevents race conditions where new message renders before we check position
        if (cachedAtBottom && messages.itemCount > 0) {
            scrollToItem(0)
            // Update cache immediately after scrolling
            cachedAtBottom = true
        }
    }
}

/**
 * Brings the message at [index] to the top of this reversed list, so reading starts there and continues down. Stops at
 * the newest message when everything from [index] on fits. Showing a message marks every older one read, so [index]
 * must not end up above the screen.
 */
internal suspend fun LazyListState.scrollToFirstUnread(index: Int) {
    scrollToItem(index)
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    animateScrollToItem(index, scrollOffset = item.size - layoutInfo.viewportEndOffset)
}

private fun findFirstVisibleUnreadMessage(messages: LazyPagingItems<Message>, visibleIndex: Int): Message? {
    val snapshot = messages.itemSnapshotList
    if (visibleIndex >= snapshot.size) return null
    val firstVisibleUnreadIndex =
        (visibleIndex until snapshot.size).firstOrNull { i ->
            val msg = snapshot[i]
            msg != null && !msg.read && !msg.fromLocal
        }
    return firstVisibleUnreadIndex?.let { snapshot[it] }
}

private fun findLastUnreadMessageIndex(messages: LazyPagingItems<Message>): Int? {
    val snapshot = messages.itemSnapshotList
    return (0 until snapshot.size).lastOrNull { i ->
        val msg = snapshot[i]
        msg != null && !msg.read && !msg.fromLocal
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun UpdateUnreadCountPaged(
    listState: LazyListState,
    messages: LazyPagingItems<Message>,
    messageSource: DatabaseSource?,
    onUnreadChange: (Message, Long) -> Unit,
) {
    val currentOnUnreadChange by rememberUpdatedState(onUnreadChange)
    var isResumed by remember { mutableStateOf(false) }

    // Track lifecycle state changes
    LifecycleResumeEffect(Unit) {
        isResumed = true
        onPauseOrDispose { isResumed = false }
    }

    // Track remote message count to restart effect when remote messages change
    // This fixes race condition when sending/receiving messages during debounce period
    // Optimized: Use itemSnapshotList instead of iterating through indices
    val remoteMessageCount by
        remember(messages, messages.itemCount) {
            derivedStateOf { messages.itemSnapshotList.items.count { !it.fromLocal } }
        }

    // A paging generation is single-source: read the loaded generation's own token from its first row so a
    // same-sized, same-position handoff between databases still restarts the debounce. The published token is also a
    // key because the loaded rows and the publication can converge in either order.
    val loadedSource by
        remember(messages, messages.itemCount) {
            derivedStateOf { messages.itemSnapshotList.items.firstOrNull()?.source }
        }

    // Mark messages as read after debounce period
    // Handles both scrolling cases and when all unread messages are visible without scrolling
    // Effect restarts when isResumed changes, so returning from background will restart the debounce
    LaunchedEffect(remoteMessageCount, loadedSource, messageSource, listState, isResumed) {
        snapshotFlow {
            // Emit when scroll stops OR when at initial position (covers no-scroll case)
            // Include isResumed in the snapshot so lifecycle changes trigger new emissions
            if (listState.isScrollInProgress || !isResumed) {
                null // Scrolling in progress or not resumed, don't emit
            } else {
                listState.firstVisibleItemIndex // Emit current position when not scrolling and resumed
            }
        }
            .debounce(timeoutMillis = UnreadUiDefaults.SCROLL_DEBOUNCE_MILLIS)
            .collectLatest { index ->
                // Only mark messages as read if we have a valid index (screen is visible and not scrolling)
                if (index != null) {
                    val lastUnreadIndex = findLastUnreadMessageIndex(messages)
                    // If we're at/past the oldest unread, mark the first visible unread message
                    // Since newer messages have HIGHER timestamps, marking a newer message's timestamp
                    // will batch-mark all older messages via SQL: WHERE received_time <= timestamp
                    if (lastUnreadIndex != null && index <= lastUnreadIndex) {
                        val firstVisibleUnread = findFirstVisibleUnreadMessage(messages, index)
                        // The row carries its own database token with it, so the acknowledgment this triggers is
                        // admitted against the database that supplied the row. A row from a generation other than the
                        // published one waits for the converged rows instead of acknowledging a mismatched source.
                        firstVisibleUnread
                            ?.takeIf { it.source == messageSource }
                            ?.let { row ->
                                currentOnUnreadChange(row, row.receivedTime)
                            }
                    }
                }
            }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AppendLoadingIndicator() {
    Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
}
