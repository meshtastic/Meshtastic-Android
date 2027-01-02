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
@file:Suppress("TooManyFunctions")

package org.meshtastic.feature.messaging

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.HomoglyphCharacterStringTransformer
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MENTION_TOKEN_REGEX
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.QuickChatAction
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.util.getChannel
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.archived_channel_read_only
import org.meshtastic.core.resources.send
import org.meshtastic.core.resources.transparent_mode_send_blocked
import org.meshtastic.core.resources.type_a_message
import org.meshtastic.core.resources.unknown_channel
import org.meshtastic.core.ui.component.InlineStyle
import org.meshtastic.core.ui.component.ShareContactDialog
import org.meshtastic.core.ui.icon.History
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Send
import org.meshtastic.core.ui.icon.Warning
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.util.LocalTvMode
import org.meshtastic.core.ui.util.isFromSoftKeyboard
import org.meshtastic.feature.messaging.component.FormattingToolbar
import org.meshtastic.feature.messaging.component.MESSAGE_CHARACTER_LIMIT_BYTES
import org.meshtastic.feature.messaging.component.MessageSearchBar
import org.meshtastic.feature.messaging.component.MessageTopBar
import org.meshtastic.feature.messaging.component.QuickChatRow
import org.meshtastic.feature.messaging.component.ReplySnippet
import org.meshtastic.feature.messaging.component.ScrollToBottomFab
import org.meshtastic.feature.messaging.component.TranslationModelDownloadDialog
import org.meshtastic.sdk.ConnectionState

internal const val RETIRED_CHANNEL_NOTICE_TAG = "retired_channel_notice"
internal const val TRANSPARENT_MODE_SEND_NOTICE_TAG = "transparent_mode_send_notice"

private const val MAX_LINES = 3

// Minimum draft length before the markdown formatting toolbar appears (matches the iOS client).
private const val FORMATTING_TOOLBAR_MIN_CHARS = 3

// Byte counter appears only once the draft is within this much of the limit.
private const val COUNTER_VISIBLE_WITHIN_BYTES = 20

/** One composer field observation: the text, its ownership and revision, and the database token then published. */
private data class ComposerFieldSnapshot(
    val text: String,
    val ownership: MessageViewModel.DraftOwner?,
    val revision: Long,
    val publishedSource: DatabaseSource?,
)

// The field's 4dp outer padding plus half of (56dp field - 48dp button) centres the button on a one-line field.
private val SEND_BUTTON_TOP_PADDING = 8.dp

/**
 * The main screen for displaying and sending messages to a contact or channel.
 *
 * @param contactKey A unique key identifying the contact or channel.
 * @param message An optional message to pre-fill in the input field.
 * @param viewModel The [MessageViewModel] instance for handling business logic and state.
 * @param navigateToNodeDetails Callback to navigate to a node's detail screen.
 * @param navigateToQuickChatOptions Callback to navigate to the quick chat options screen.
 * @param navigateToFilterSettings Callback to navigate to the message filter settings screen.
 * @param onNavigateBack Callback to navigate back from this screen.
 * @param onOpenInPanel Opens this conversation beside the main window; null hides the action.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun MessageScreen(
    contactKey: String,
    message: String,
    viewModel: MessageViewModel,
    navigateToNodeDetails: (Int) -> Unit,
    navigateToQuickChatOptions: () -> Unit,
    navigateToFilterSettings: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenInPanel: (() -> Unit)? = null,
) {
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    val nodes by viewModel.nodeList.collectAsStateWithLifecycle()
    val mentionCandidates by remember {
        derivedStateOf {
            nodes
                .associate { it.user.id to MentionCandidate(it.user.id, it.effectiveLongName, it.user.short_name) }
                .toPersistentMap()
        }
    }
    val ourNode by viewModel.ourNodeInfo.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val sendBlockedByTransparentMode by viewModel.sendBlockedByTransparentMode.collectAsStateWithLifecycle()
    val channels by viewModel.channels.collectAsStateWithLifecycle()
    val quickChatActions by viewModel.quickChatActions.collectAsStateWithLifecycle(initialValue = emptyList())
    val pagedMessages = viewModel.getMessagesFromPaged(contactKey).collectAsLazyPagingItems()
    val contactSettings by viewModel.contactSettings.collectAsStateWithLifecycle(initialValue = emptyMap())
    val homoglyphEncodingEnabled by viewModel.homoglyphEncodingEnabled.collectAsStateWithLifecycle(initialValue = false)

    // UI State managed within this Composable
    var sharedContact by rememberSaveable { mutableStateOf<Node?>(null) }

    val messageSource by viewModel.messageSource.collectAsStateWithLifecycle()

    // The reply target is screen-lifetime state holding (packetId, row token) — never a bare packet id that a
    // database switch could silently re-resolve against a replacement row (see MessageReplyTarget).
    val replyTarget = remember { MessageReplyTarget() }

    // Screen-lifetime selection flow (see MessageSelectionUi): the selection and the dialog acting on it are
    // screen-lifetime state — a process restart starts clean instead of re-adopting rows a fresh process never
    // displayed, and an Activity recreation clears them too, unlike a same-database list reload, which re-carries
    // the row token and keeps both. Bare local row ids are never restored, so they can never be re-adopted under an
    // unrelated database.
    val selectionUi =
        rememberMessageSelectionUi(
            messageSource = messageSource,
            deleteMessages = viewModel::deleteMessages,
        )

    // One publication invalidates every captured reply target, the same way it drops the selection: a different
    // database's rows reuse local ids, so nothing captured before the switch may survive it.
    LaunchedEffect(messageSource) { replyTarget.onSourcePublished(messageSource) }
    val messageInputState = rememberTextFieldState(message)
    val showQuickChat by viewModel.showQuickChat.collectAsStateWithLifecycle()
    val showFullMessageTimestamps by viewModel.showFullMessageTimestamps.collectAsStateWithLifecycle()
    val filteredCount by viewModel.filteredCount.collectAsStateWithLifecycle()
    val showFiltered by viewModel.showFiltered.collectAsStateWithLifecycle()
    val filteringDisabled = contactSettings[contactKey]?.filteringDisabled ?: false
    val messageFilterEnabled by viewModel.messageFilterEnabled.collectAsStateWithLifecycle()
    val isSearchActive by viewModel.isSearchActive.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val searchResultIndex by viewModel.searchResultIndex.collectAsStateWithLifecycle()
    val currentSearchResult by viewModel.currentSearchResult.collectAsStateWithLifecycle()
    val translationAvailable by viewModel.translationAvailable.collectAsStateWithLifecycle()
    val translationDialogState by viewModel.translationDialogState.collectAsStateWithLifecycle()

    // Read the stored draft before wiring the composer up, so its initial empty value cannot erase one. The
    // navigation prefill rides along as unconsumed intent held by the view model, which survives a screen
    // recreation and keeps a still-unconsumed prefill away from a late stored draft.
    LaunchedEffect(contactKey) { viewModel.loadDraft(contactKey, prefill = message.takeIf { it.isNotEmpty() }) }

    val draftRestore by viewModel.draftRestore.collectAsStateWithLifecycle()

    // The last composer text installed from the view model or reported as a user edit. A snapshot equal to this value
    // is the echo of a programmatic install (or the initial prefill) and never a new edit; anything else is typing,
    // clearing, or an IME edit the composer must report.
    var syncedFieldText by remember { mutableStateOf(messageInputState.text.toString()) }
    var appliedGeneration by remember { mutableStateOf<Long?>(null) }
    var fieldOwnership by remember { mutableStateOf<MessageViewModel.DraftOwner?>(null) }
    var fieldRevision by remember { mutableLongStateOf(0L) }
    // Provenance of typing the view model refused before any composer owner was installed: the database token the
    // field showed when the keystroke landed (null when the field had not yet published one). The first restore may
    // adopt that typing only for the database it was typed under, so a database that publishes late cannot claim
    // keystrokes it never saw. Screen-lifetime on purpose: text that arrives through saved state has no attributable
    // provenance.
    var refusedEdit by remember { mutableStateOf<RefusedComposerEdit?>(null) }
    fun adoptOwnership(owner: MessageViewModel.DraftOwner) {
        if (fieldOwnership == owner) return
        // An initial generation-0 restore adopts the prefill's owner without changing the text, so it is not a user
        // edit that would invalidate a pending submission of that same prefill.
        val initialAdoption = fieldOwnership == null && owner.contactKey == contactKey && owner.generation == 0L
        fieldOwnership = owner
        if (!initialAdoption) fieldRevision += 1
    }
    fun installDraftText(text: String, owner: MessageViewModel.DraftOwner) {
        val current = messageInputState.text.toString()
        val sameText = current == text
        val initialAdoption =
            sameText && fieldOwnership == null && owner.contactKey == contactKey && owner.generation == 0L
        syncedFieldText = text
        fieldOwnership = owner
        if (!initialAdoption) fieldRevision += 1
        if (sameText) return
        if (text.isEmpty()) {
            messageInputState.clearText()
        } else {
            messageInputState.setTextAndPlaceCursorAtEnd(text)
        }
    }
    LaunchedEffect(draftRestore) {
        val restore = draftRestore ?: return@LaunchedEffect
        if (restore.contactKey != contactKey) return@LaunchedEffect
        val source = restore.source ?: return@LaunchedEffect
        // A newer publication (for example an accepted send's cleared draft) may have displaced this restore before
        // the effect ran; applying a stale publication would reinstall stored or prefilled text over newer state.
        if (viewModel.draftRestore.value != restore) return@LaunchedEffect
        val restoreOwner = MessageViewModel.DraftOwner(restore.contactKey, source, restore.generation)
        val current = messageInputState.text.toString()
        val appliedBefore = appliedGeneration
        // Consumption is read live: acceptance may have consumed the prefill after this publication was emitted.
        val livePrefill = restore.prefill?.takeIf { viewModel.isPendingNavPrefill(source, restore.contactKey, it) }
        val fieldOwnerForContact = fieldOwnership?.takeIf { it.contactKey == contactKey }
        val decision =
            decideDraftRestore(
                ComposerDraftState(
                    text = current,
                    syncedText = syncedFieldText,
                    appliedGeneration = appliedGeneration,
                    hasOwnership = fieldOwnership != null,
                    refusedEdit = refusedEdit,
                    viewModelText = viewModel.draftMessage.value,
                    fieldSource = fieldOwnerForContact?.source,
                ),
                DraftPublication(
                    source = source,
                    storedText = restore.text,
                    generation = restore.generation,
                    reset = restore.reset,
                    prefill = livePrefill,
                ),
            )
        when (decision) {
            is DraftRestoreDecision.Install -> {
                installDraftText(decision.text, restoreOwner)
                appliedGeneration = restore.generation
            }

            is DraftRestoreDecision.KeepPrefill -> {
                // The view model still holds the navigation prefill as unconsumed intent: keep the field text (or
                // re-install the prefill when the field arrived empty from the recreation) and adopt it as the owned
                // draft instead of the stored text.
                syncedFieldText = decision.text
                adoptOwnership(restoreOwner)
                appliedGeneration = restore.generation
                if (current != decision.text) messageInputState.setTextAndPlaceCursorAtEnd(decision.text)
                viewModel.adoptDraftMessage(decision.text, restoreOwner)
            }

            is DraftRestoreDecision.ForwardEdit -> {
                // An edit the snapshot collector has not drained yet stays ahead of the late publication and is
                // reported exactly as a drained edit would be, consuming any pending prefill intent and advancing the
                // field revision so a pending acceptance cannot clear the edit.
                syncedFieldText = decision.text
                adoptOwnership(restoreOwner)
                appliedGeneration = restore.generation
                if (viewModel.setDraftMessage(decision.text, restoreOwner)) {
                    fieldRevision += 1
                }
            }

            is DraftRestoreDecision.AdoptRefusedEdit -> {
                syncedFieldText = decision.text
                adoptOwnership(restoreOwner)
                appliedGeneration = restore.generation
                viewModel.adoptDraftMessage(decision.text, restoreOwner)
            }

            DraftRestoreDecision.SyncField -> {
                // The view model already owns this manual edit/clear (or the field already matches the owned state);
                // a publication must not overwrite it or echo it back as a user edit.
                syncedFieldText = current
                adoptOwnership(restoreOwner)
                appliedGeneration = restore.generation
            }

            DraftRestoreDecision.Ignore -> Unit
        }
        // Once any restore was applied, refused pre-owner typing is resolved (adopted or dropped) and has no
        // provenance a later restore could act on.
        if (appliedGeneration != appliedBefore) refusedEdit = null
    }

    // Sync user edits back to the ViewModel draft. Both the text and the ownership/revision are read inside the
    // snapshot, so an edit keeps the source and generation it was made under even when the collector drains after a
    // handoff. Programmatic restores and resets update [syncedFieldText] first, so their snapshots are echoes and never
    // persisted as user edits (in particular, a reset never clears the replacement database's stored draft).
    LaunchedEffect(messageInputState) {
        snapshotFlow {
            ComposerFieldSnapshot(messageInputState.text.toString(), fieldOwnership, fieldRevision, messageSource)
        }
            .collect { snapshot ->
                if (snapshot.revision != fieldRevision || snapshot.ownership != fieldOwnership) return@collect
                val text = snapshot.text
                if (text == syncedFieldText) return@collect
                if (text != messageInputState.text.toString()) return@collect
                // Sync state advances only when the view model accepts the edit: a refused edit — no composer
                // owner yet — stays unsynced, so the first restore sees true typing instead of an echo, and the
                // token the field showed then records where the typing belongs.
                if (!viewModel.setDraftMessage(text, snapshot.ownership)) {
                    refusedEdit = RefusedComposerEdit(snapshot.publishedSource)
                    return@collect
                }
                refusedEdit = null
                syncedFieldText = text
                fieldRevision += 1
            }
    }
    // A field stays usable only under the ownership the view model and the published source agree on. The null-owner
    // branch admits an initial prefill before its first generation-0 restore; a handoff reset advances the generation
    // and disables the stale field even if the screen's publication collector lags the view model's reset.
    val restoreSnapshot = draftRestore
    val draftOwnedByField =
        when {
            restoreSnapshot == null || restoreSnapshot.contactKey != contactKey -> true

            fieldOwnership != null ->
                fieldOwnership?.contactKey == contactKey &&
                    fieldOwnership?.source == restoreSnapshot.source &&
                    fieldOwnership?.generation == restoreSnapshot.generation

            else ->
                restoreSnapshot.generation == 0L && (messageSource == null || restoreSnapshot.source == messageSource)
        }
    val fieldOwned =
        (fieldOwnership == null || fieldOwnership?.contactKey == contactKey) &&
            (messageSource == null || fieldOwnership?.source == null || fieldOwnership?.source == messageSource) &&
            draftOwnedByField

    // Prevent the message TextField from stealing focus when the screen opens
    SideEffect(contactKey) { focusManager.clearFocus() }

    // Tell the notification path this conversation is on screen, so an arriving message for it is not announced twice.
    LifecycleResumeEffect(contactKey) {
        viewModel.onConversationVisible(contactKey)
        onPauseOrDispose { viewModel.onConversationHidden(contactKey) }
    }

    // Derived state, memoized for performance
    val isRetiredChannel = remember(contactKey) { ContactKey(contactKey).isRetired }
    val channelInfo =
        remember(contactKey, channels) {
            val parsedKey = ContactKey(contactKey)
            val index = parsedKey.channelOrNull
            val id = parsedKey.addressString
            val name = index?.let { channels.getChannel(it)?.name } // channels can be null initially
            Triple(index, id, name)
        }
    val (channelIndex, nodeId, rawChannelName) = channelInfo
    val unknownChannelText = stringResource(Res.string.unknown_channel)
    // A retired channel has no slot to look a name up in — its own stored label is all that is left of it.
    val retiredName = contactSettings[contactKey]?.displayName.orEmpty()
    val channelName = rawChannelName ?: retiredName.ifEmpty { unknownChannelText }

    val title =
        remember(nodeId, channelName, viewModel, nodes) {
            when (nodeId) {
                NodeAddress.ID_BROADCAST -> channelName
                else -> viewModel.getLongName(nodeId)
            }
        }

    val isMismatchKey =
        remember(channelIndex, nodeId, viewModel) {
            channelIndex == NodeAddress.PKC_CHANNEL_INDEX && viewModel.getNode(nodeId).mismatchKey
        }

    // No cache window here: this pane renders inside ThreePaneScaffold's LookaheadScope, where a
    // prefetched item can reach the main placement pass before the lookahead pass has measured it.
    val listState = rememberLazyListState()

    // Track unread messages using lightweight metadata queries
    val hasUnreadMessages by viewModel.hasUnreadMessages.collectAsStateWithLifecycle()
    val unreadCount by viewModel.unreadCount.collectAsStateWithLifecycle()
    val firstUnreadMessageUuid by viewModel.firstUnreadMessageUuid.collectAsStateWithLifecycle()

    var hasPerformedInitialScroll by rememberSaveable(contactKey) { mutableStateOf(false) }

    // Find the index of the first unread message in the paged list, over rows the published token supplied: the
    // anchor uuid is only unique within one database, so a stale generation's row must not take the scroll.
    val firstUnreadIndex by
        remember(pagedMessages.itemCount, firstUnreadMessageUuid, messageSource) {
            derivedStateOf {
                firstUnreadMessageUuid?.let { uuid ->
                    pagedMessages.itemSnapshotList
                        .indexOfFirst { it?.uuid == uuid && it?.source == messageSource }
                        .takeIf { it != -1 }
                }
            }
        }

    // Scroll to first unread message on initial load
    LaunchedEffect(
        hasPerformedInitialScroll,
        firstUnreadIndex,
        pagedMessages.itemCount,
        hasUnreadMessages,
        firstUnreadMessageUuid,
        messageSource,
    ) {
        if (hasPerformedInitialScroll || pagedMessages.itemCount == 0) return@LaunchedEffect
        if (hasUnreadMessages == null) return@LaunchedEffect // Wait for DB state to initialize

        if (hasUnreadMessages == true) {
            if (firstUnreadMessageUuid == null) return@LaunchedEffect // Wait for UUID query

            val index = firstUnreadIndex
            if (index != null) {
                coroutineScope.launch { listState.scrollToFirstUnread(index) }
                hasPerformedInitialScroll = true
            } else {
                // The first unread message is deeper than the currently loaded pages.
                // Scroll to the end of the loaded items to trigger the next page load.
                // This will re-trigger this LaunchedEffect until we find the message.
                listState.scrollToItem(pagedMessages.itemCount - 1)
            }
        } else {
            // If no unread messages, just scroll to bottom (most recent)
            listState.scrollToItem(0)
            hasPerformedInitialScroll = true
        }
    }

    // Scroll once per search target and publication: wait for the row the target names to appear among the loaded
    // rows, then animate to it. The effect keys on the target identity and the published token only — the loaded rows
    // are read through the wait, not through a key, so an index shift while the same target stays published (a newer
    // row prepending, or the user scrolling away) neither restarts the wait nor repeats the scroll. A target captured
    // under another token never scrolls, a replacement row that merely reused the uuid never matches, and a target or
    // publication change cancels the pending wait.
    LaunchedEffect(currentSearchResult, messageSource) {
        val target = currentSearchResult ?: return@LaunchedEffect
        if (target.source != messageSource) return@LaunchedEffect
        val index = snapshotFlow {
            pagedMessages.itemSnapshotList.indexOfFirst { it?.uuid == target.uuid && it?.source == target.source }
        }
            .first { it >= 0 }
        listState.animateScrollToItem(index)
    }

    // Who sent the newest unread message, for the jump-to-latest pill. Own messages are never unread, so this is
    // simply the newest loaded message that did not come from this device.
    val newestUnreadSender by
        remember(pagedMessages.itemCount, unreadCount) {
            derivedStateOf {
                if (unreadCount == 0) {
                    null
                } else {
                    pagedMessages.itemSnapshotList
                        .firstOrNull { it != null && !it.fromLocal && !it.read }
                        ?.node
                        // Blank, not just empty: a name of only spaces would render an empty pill.
                        ?.let { node ->
                            node.effectiveLongName.takeIf { it.isNotBlank() }
                                ?: node.user.short_name.takeIf { it.isNotBlank() }
                        }
                }
            }
        }

    val onEvent: (MessageScreenEvent) -> Unit =
        remember(viewModel, contactKey, messageInputState, ourNode) {
            fun handle(event: MessageScreenEvent) {
                when (event) {
                    is MessageScreenEvent.SendMessage -> {
                        // Read ownership, revision and the reply target at action time, not from this remembered
                        // composition: a source publication between composition and click must reject both the old
                        // field text and the old target instead of attaching them to the replacement database.
                        val owner = fieldOwnership
                        val fieldText = messageInputState.text.toString()
                        if (fieldText != syncedFieldText && viewModel.setDraftMessage(fieldText, owner)) {
                            // The snapshot collector has not reported this edit yet: advance the view model's draft
                            // revision before admission so the send is reserved against the text the user sees.
                            syncedFieldText = fieldText
                            fieldRevision += 1
                            refusedEdit = null
                        }
                        val sentRevision = fieldRevision
                        val actionOwner =
                            owner
                                ?: viewModel.currentDraftOwner()?.takeIf {
                                    it.contactKey == contactKey && it.generation == 0L
                                }
                        val sentText = event.text
                        // The exact captured selection rides on the send: acceptance clears the target only while
                        // it is still that same selection, so clearing and re-selecting an equal row while an
                        // earlier send is suspended keeps the newer selection.
                        val sentReply = replyTarget.capture()
                        viewModel.sendMessage(
                            str = sentText,
                            contactKey = contactKey,
                            replyId = sentReply?.packetId,
                            owner = owner,
                            replySource = sentReply?.source,
                            onAccepted = {
                                replyTarget.clearIfCurrent(sentReply)
                                if (
                                    sendOwnershipMatches(
                                        capturedOwner = owner,
                                        actionOwner = actionOwner,
                                        fieldOwner = fieldOwnership,
                                        viewModelOwner = viewModel.currentDraftOwner(),
                                        contactKey = contactKey,
                                    ) &&
                                    fieldRevision == sentRevision &&
                                    // The raw field text, not the trimmed submission, must still equal what was
                                    // captured at submit: whitespace typed before a restore or the snapshot
                                    // collector
                                    // drains must survive the accepted send.
                                    messageInputState.text.toString() == fieldText
                                ) {
                                    syncedFieldText = ""
                                    fieldRevision += 1
                                    messageInputState.clearText()
                                }
                            },
                        )
                    }

                    is MessageScreenEvent.SendQuickChat -> {
                        // Direct quick chat stays a plain send: it never resolves or clears the reply target and never
                        // touches the composer draft or its pending submission. Ownership is read at action time so a
                        // source publication between composition and click is refused by the view model.
                        viewModel.sendQuickChatMessage(
                            str = event.text,
                            contactKey = contactKey,
                            owner = fieldOwnership,
                        )
                    }

                    is MessageScreenEvent.SendReaction ->
                        viewModel.sendReaction(event.emoji, event.messageId, contactKey, event.source)

                    is MessageScreenEvent.ClearUnreadCount ->
                        viewModel.clearUnreadCount(contactKey, event.messageUuid, event.lastReadTimestamp, event.source)

                    is MessageScreenEvent.NodeDetails -> navigateToNodeDetails(event.node.num)

                    is MessageScreenEvent.SetTitle -> viewModel.setTitle(event.title)

                    is MessageScreenEvent.NavigateToNodeDetails -> navigateToNodeDetails(event.nodeNum)

                    MessageScreenEvent.NavigateBack -> onNavigateBack()

                    is MessageScreenEvent.TranslateMessage -> viewModel.translateMessage(event.message)

                    is MessageScreenEvent.ToggleShowTranslated -> viewModel.toggleShowTranslated(event.message)
                }
            }

            ::handle
        }

    selectionUi.DeleteDialogIfPending()

    TranslationModelDownloadDialog(
        state = translationDialogState,
        onConfirm = viewModel::confirmTranslationModelDownload,
        onDismiss = viewModel::dismissTranslationDialog,
    )

    sharedContact?.let { contact -> ShareContactDialog(contact = contact, onDismiss = { sharedContact = null }) }

    val originalMessage by
        remember(pagedMessages.itemCount) {
            derivedStateOf {
                // Match the snippet on packet id AND the captured row token, so a colliding row from another
                // database never shows up as the reply's snippet.
                val targetPacketId = replyTarget.packetId
                targetPacketId?.let { id ->
                    pagedMessages.itemSnapshotList.firstOrNull {
                        it?.packetId == id && it?.source == replyTarget.source
                    }
                }
            }
        }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            if (selectionUi.inSelectionMode) {
                selectionUi.SelectionTopBar(
                    // Copy what the bubble displays (matches the sheet's Copy action); read at action time.
                    searching = { isSearchActive && searchQuery.isNotEmpty() },
                    // The snapshot is read as the copy or select-all acts, never per recomposition.
                    visibleSnapshot = { pagedMessages.itemSnapshotList.filterNotNull() },
                )
            } else if (isSearchActive) {
                MessageSearchBar(
                    query = searchQuery,
                    onQueryChange = viewModel::setSearchQuery,
                    onClose = viewModel::closeSearch,
                    resultCount = searchResults.size,
                    currentIndex = searchResultIndex,
                    onPrevious = viewModel::navigateToPreviousResult,
                    onNext = viewModel::navigateToNextResult,
                )
            } else {
                MessageTopBar(
                    title = title,
                    channelIndex = channelIndex,
                    mismatchKey = isMismatchKey,
                    onNavigateBack = { onEvent(MessageScreenEvent.NavigateBack) },
                    onOpenInPanel = onOpenInPanel,
                    channels = channels,
                    channelIndexParam = channelIndex,
                    showQuickChat = showQuickChat,
                    onToggleQuickChat = viewModel::toggleShowQuickChat,
                    onNavigateToQuickChatOptions = navigateToQuickChatOptions,
                    showFilterToggle = messageFilterEnabled,
                    filteringDisabled = filteringDisabled,
                    onToggleFilteringDisabled = {
                        viewModel.setContactFilteringDisabled(contactKey, !filteringDisabled)
                    },
                    filteredCount = filteredCount,
                    showFiltered = showFiltered,
                    onToggleShowFiltered = viewModel::toggleShowFiltered,
                    onNavigateToFilterSettings = navigateToFilterSettings,
                    onSearchClick = viewModel::toggleSearch,
                )
            }
        },
        bottomBar = {
            ComposerOrNotice(
                isRetiredChannel = isRetiredChannel,
                sendBlockedByTransparentMode = sendBlockedByTransparentMode,
            ) {
                Column {
                    AnimatedVisibility(visible = showQuickChat) {
                        QuickChatRow(
                            enabled = connectionState is ConnectionState.Connected,
                            actions = quickChatActions,
                            onClick = { action ->
                                handleQuickChatAction(
                                    action = action,
                                    messageInputState = messageInputState,
                                    onSendMessage = { text -> onEvent(MessageScreenEvent.SendQuickChat(text)) },
                                )
                            },
                        )
                    }
                    ReplySnippet(
                        originalMessage = originalMessage,
                        onClearReply = { replyTarget.clear() },
                        ourNode = ourNode,
                    )
                    MessageInput(
                        isEnabled = connectionState is ConnectionState.Connected && fieldOwned,
                        isHomoglyphEncodingEnabled = homoglyphEncodingEnabled,
                        textFieldState = messageInputState,
                        mentionCandidates = mentionCandidates,
                        onSendMessage = {
                            val messageText = messageInputState.text.toString().trim { it.isWhitespace() }
                            if (messageText.isNotEmpty()) {
                                onEvent(MessageScreenEvent.SendMessage(messageText))
                            }
                        },
                    )
                }
            }
        },
    ) { paddingValues ->
        // On a TV this catch-all focus target would swallow the D-pad before it reaches a message.
        val listFocus = if (LocalTvMode.current) Modifier else Modifier.focusable()
        Box(Modifier.fillMaxSize().padding(paddingValues).then(listFocus)) {
            MessageListPaged(
                modifier = Modifier.fillMaxSize(),
                listState = listState,
                state =
                MessageListPagedState(
                    nodes = nodes,
                    ourNode = ourNode,
                    messages = pagedMessages,
                    selection = selectionUi.selection,
                    contactKey = contactKey,
                    messageSource = messageSource,
                    firstUnreadMessageUuid = firstUnreadMessageUuid,
                    hasUnreadMessages = hasUnreadMessages == true,
                    filteredCount = filteredCount,
                    showFiltered = showFiltered,
                    filteringDisabled = filteringDisabled,
                    searchQuery = if (isSearchActive) searchQuery else "",
                    translationAvailable = translationAvailable,
                    showFullMessageTimestamps = showFullMessageTimestamps,
                    canReact = !isRetiredChannel && !sendBlockedByTransparentMode,
                    canSend = !isRetiredChannel && !sendBlockedByTransparentMode,
                ),
                handlers =
                MessageListHandlers(
                    onUnreadChanged = { message, timestamp ->
                        onEvent(MessageScreenEvent.ClearUnreadCount(message.uuid, timestamp, message.source))
                    },
                    // A retired conversation is read-only; the send path refuses these anyway, so do not offer
                    // them.
                    onSendReaction =
                    if (isRetiredChannel) {
                        { _, _, _ -> }
                    } else {
                        // The row's own database token rides along; the controller refuses a superseded one.
                        { emoji, id, source -> onEvent(MessageScreenEvent.SendReaction(emoji, id, source)) }
                    },
                    onClickChip = { onEvent(MessageScreenEvent.NodeDetails(it)) },
                    onDeleteMessages = { message ->
                        viewModel.deleteMessages(listOf(message.uuid), message.source)
                    },
                    onResendMessage = { message ->
                        viewModel.resendMessage(message.uuid, contactKey, message.source)
                    },
                    onReply = { message -> if (!isRetiredChannel) replyTarget.set(message) },
                    onTranslate = { onEvent(MessageScreenEvent.TranslateMessage(it)) },
                    onToggleTranslation = { onEvent(MessageScreenEvent.ToggleShowTranslated(it)) },
                ),
                quickEmojis = viewModel.frequentEmojis,
            )
            // Show FAB if we can scroll towards the newest messages (index 0).
            if (listState.canScrollBackward) {
                ScrollToBottomFab(
                    coroutineScope = coroutineScope,
                    listState = listState,
                    unreadCount = unreadCount,
                    newestUnreadSender = newestUnreadSender,
                )
            }
        }
    }
}

private fun isInitialSameSourceOwner(
    fieldOwner: MessageViewModel.DraftOwner?,
    actionOwner: MessageViewModel.DraftOwner?,
    contactKey: String,
): Boolean = when {
    fieldOwner == null -> true

    actionOwner == null -> false

    else ->
        fieldOwner.contactKey == contactKey &&
            fieldOwner.source == actionOwner.source &&
            fieldOwner.generation == 0L
}

private fun sendOwnershipMatches(
    capturedOwner: MessageViewModel.DraftOwner?,
    actionOwner: MessageViewModel.DraftOwner?,
    fieldOwner: MessageViewModel.DraftOwner?,
    viewModelOwner: MessageViewModel.DraftOwner?,
    contactKey: String,
): Boolean = if (capturedOwner != null) {
    fieldOwner == capturedOwner && viewModelOwner == capturedOwner
} else {
    actionOwner != null &&
        viewModelOwner == actionOwner &&
        isInitialSameSourceOwner(fieldOwner, actionOwner, contactKey)
}

/**
 * Handles a quick chat action, either appending its message to the input field or sending it directly.
 *
 * @param action The [QuickChatAction] to handle.
 * @param messageInputState The [TextFieldState] of the message input field.
 * @param onSendMessage Lambda to call when a message needs to be sent.
 */
private fun handleQuickChatAction(
    action: QuickChatAction,
    messageInputState: TextFieldState,
    onSendMessage: (String) -> Unit,
) {
    org.meshtastic.feature.messaging.component.handleQuickChatAction(
        action = action,
        currentText = messageInputState.text.toString(),
        onUpdateText = { newText -> messageInputState.setTextAndPlaceCursorAtEnd(newText) },
        onSendMessage = onSendMessage,
    )
}

private const val MENTION_SUGGESTION_LIMIT = 5

/** An in-progress `@name` the user is typing (before selection completes it into a `@!<hex>` token). */
internal data class MentionQuery(val start: Int, val end: Int, val query: String)

/**
 * Detects an active @mention query: an `@` at the caret that starts a word and is followed only by non-whitespace.
 * Returns null when there is nothing to autocomplete (already-completed tokens include a trailing space, so they fail
 * the no-whitespace check).
 */
@Suppress("ReturnCount") // Guard clauses read more clearly than a single nested expression here.
internal fun currentMentionQuery(text: String, selection: TextRange): MentionQuery? {
    if (!selection.collapsed) return null
    val cursor = selection.start
    if (cursor == 0) return null
    val at = text.lastIndexOf('@', cursor - 1)
    if (at < 0) return null
    if (at > 0 && !text[at - 1].isWhitespace()) return null
    val query = text.substring(at + 1, cursor)
    if (query.any { it.isWhitespace() }) return null
    return MentionQuery(at, cursor, query)
}

/**
 * Lightweight mention target — contains only fields that affect composer presentation. A telemetry-only [Node] change
 * leaves a [MentionCandidate] unchanged so the composable's recomposition scope stays narrow. Normalized fields are
 * cached once so matching does not allocate three lowercase strings per candidate on every keystroke.
 */
internal data class MentionCandidate(val id: String, val longName: String, val shortName: String) {
    private val normalizedId = id.lowercase()
    private val normalizedLongName = longName.lowercase()
    private val normalizedShortName = shortName.lowercase()

    fun matchesNormalizedQuery(query: String): Boolean =
        normalizedLongName.contains(query) || normalizedShortName.contains(query) || normalizedId.contains(query)
}

internal fun matchingMentionCandidates(
    candidates: Collection<MentionCandidate>,
    query: String,
    limit: Int = MENTION_SUGGESTION_LIMIT,
): List<MentionCandidate> = when {
    limit <= 0 -> emptyList()

    query.isEmpty() -> candidates.take(limit)

    else -> {
        val normalizedQuery = query.lowercase()
        candidates.asSequence().filter { it.matchesNormalizedQuery(normalizedQuery) }.take(limit).toList()
    }
}

/** Regex-backed inline-markdown style ranges for the live TextField path — avoids the IntelliJ GFM parser. */
private val LIVE_BOLD = Regex("\\*\\*([^*]+)\\*\\*")
private val LIVE_ITALIC = Regex("(?<!\\*)\\*([^*]+)\\*(?!\\*)") // single *, not part of **
private val LIVE_STRIKE = Regex("~~([^~]+)~~")
private val LIVE_CODE = Regex("`([^`]+)`")

internal data class LiveStyleSpan(val range: IntRange, val style: InlineStyle)

// Common Kotlin has no MatchGroup.range; every LIVE_* match is its group wrapped in fixed-width delimiters.
private fun MatchResult.innerRange(delimiterWidth: Int) = (range.first + delimiterWidth)..(range.last - delimiterWidth)

/**
 * Detects live-markdown spans in [source] using simple regex patterns instead of a full GFM AST parser.
 *
 * The live composer intentionally previews only asterisk emphasis, strikethrough, and inline code. Underscore emphasis
 * remains raw while editing, but the sent message still uses the full Markdown renderer.
 */
internal fun liveInlineMarkdownStyleRanges(source: String): List<LiveStyleSpan> {
    if (!source.any { it in LIVE_STYLE_DELIMITER_SET }) return emptyList()
    val codeMatches = LIVE_CODE.findAll(source).toList()
    // Returns true when either delimiter boundary of this match falls inside a code span. Markdown entirely inside
    // code, or malformed markdown crossing a code boundary, must not add styling. A code span nested inside outer
    // emphasis is still allowed, so outer bold text can retain both its bold span and an inner code span.
    val isBlockedByCodeSpan: (MatchResult) -> Boolean = { match ->
        codeMatches.any { codeMatch -> match.range.first in codeMatch.range || match.range.last in codeMatch.range }
    }
    return buildList {
        LIVE_BOLD.findAll(source).filterNot(isBlockedByCodeSpan).forEach {
            add(LiveStyleSpan(it.innerRange(2), InlineStyle.Bold))
        }
        LIVE_ITALIC.findAll(source).filterNot(isBlockedByCodeSpan).forEach {
            add(LiveStyleSpan(it.innerRange(1), InlineStyle.Italic))
        }
        LIVE_STRIKE.findAll(source).filterNot(isBlockedByCodeSpan).forEach {
            add(LiveStyleSpan(it.innerRange(2), InlineStyle.Strikethrough))
        }
        codeMatches.forEach { add(LiveStyleSpan(it.innerRange(1), InlineStyle.Code)) }
    }
        .sortedWith(compareBy<LiveStyleSpan>({ it.range.first }, { it.range.last }, { it.style.ordinal }))
}

private val LIVE_STYLE_DELIMITER_SET = setOf('*', '~', '`')

internal data class MentionReplacement(val range: IntRange, val text: String)

internal data class MentionOutputPlan(val replacements: List<MentionReplacement>, val styleSpans: List<LiveStyleSpan>)

/**
 * Builds presentation edits from the immutable source buffer. Markdown is parsed before friendly-name replacement so
 * display names containing `*`, `~`, or backticks cannot introduce formatting that was not present in the stored text.
 */
internal fun mentionOutputPlan(source: String, candidatesById: Map<String, MentionCandidate>): MentionOutputPlan {
    val replacements =
        MENTION_TOKEN_REGEX.findAll(source)
            .mapNotNull { match ->
                val candidate = candidatesById[match.groupValues[1]] ?: return@mapNotNull null
                MentionReplacement(match.range, "@" + candidate.longName.ifEmpty { candidate.shortName })
            }
            .toList()
    val styleSpans = remapStyleSpans(liveInlineMarkdownStyleRanges(source), replacements)
    return MentionOutputPlan(replacements, styleSpans)
}

/** Remaps source-buffer style ranges through non-overlapping mention replacements. */
internal fun remapStyleSpans(spans: List<LiveStyleSpan>, replacements: List<MentionReplacement>): List<LiveStyleSpan> {
    if (spans.isEmpty() || replacements.isEmpty()) return spans
    val sortedReplacements = replacements.sortedBy { it.range.first }
    return spans.mapNotNull { span ->
        val start = remapBoundary(span.range.first, sortedReplacements, preferReplacementEnd = false)
        val endExclusive = remapBoundary(span.range.last + 1, sortedReplacements, preferReplacementEnd = true)
        if (start >= endExclusive) null else span.copy(range = start until endExclusive)
    }
}

private fun remapBoundary(
    sourceOffset: Int,
    replacements: List<MentionReplacement>,
    preferReplacementEnd: Boolean,
): Int {
    var delta = 0
    var mappedOffset: Int? = null
    val iterator = replacements.iterator()
    while (iterator.hasNext() && mappedOffset == null) {
        val replacement = iterator.next()
        val sourceStart = replacement.range.first
        val sourceEndExclusive = replacement.range.last + 1
        mappedOffset =
            when {
                sourceOffset <= sourceStart -> sourceOffset + delta

                sourceOffset < sourceEndExclusive ->
                    sourceStart + delta + if (preferReplacementEnd) replacement.text.length else 0

                else -> {
                    delta += replacement.text.length - (sourceEndExclusive - sourceStart)
                    null
                }
            }
    }
    return mappedOffset ?: sourceOffset + delta
}

/**
 * Displays `@!<hex>` tokens as `@FriendlyName` and applies live inline-markdown styling (bold/italic/strikethrough/
 * code) while typing. Both are presentation-only via [OutputTransformation]: the stored buffer keeps the hex wire form
 * and the raw markdown delimiters, so the bytes sent are unchanged.
 *
 * [candidatesById] is read on every transform, so the caller can hand the field one long-lived instance and still feed
 * it the latest node names. A fresh instance while the field is focused restarts the IME session, which on Android
 * hides and re-shows the keyboard.
 */
private fun mentionOutputTransformation(candidatesById: () -> Map<String, MentionCandidate>) = OutputTransformation {
    val source = toString()
    // Fast path: plain text with no mention tokens or markdown delimiters — skip all scanning.
    val hasMention = source.indexOf('@') >= 0
    val needsStyle = hasMention || source.any { it in LIVE_STYLE_DELIMITER_SET }
    if (!needsStyle) return@OutputTransformation

    val plan = mentionOutputPlan(source, candidatesById())
    for (replacement in plan.replacements.asReversed()) {
        replace(replacement.range.first, replacement.range.last + 1, replacement.text)
    }
    for (span in plan.styleSpans) {
        val spanStyle =
            when (span.style) {
                InlineStyle.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
                InlineStyle.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
                InlineStyle.Strikethrough -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                InlineStyle.Code -> SpanStyle(fontFamily = FontFamily.Monospace)
                InlineStyle.Link -> continue
            }
        addStyle(spanStyle, span.range.first, span.range.last + 1)
    }
}

/**
 * Replaces the composer for a conversation whose channel has left the radio's channel set.
 *
 * The history is kept and still searchable, but there is no slot left to send on, so the affordance is removed rather
 * than disabled — a greyed-out composer reads as "not connected yet", which this is not.
 */
@Composable
internal fun RetiredChannelNotice(modifier: Modifier = Modifier) {
    ComposerNotice(
        icon = MeshtasticIcons.History,
        text = stringResource(Res.string.archived_channel_read_only),
        modifier = modifier.testTag(RETIRED_CHANNEL_NOTICE_TAG),
    )
}

/**
 * The composer, or the notice that replaces it outright where nothing can be sent. A retired channel wins over
 * transparent mode: it stays read-only once the mode is off.
 */
@Composable
internal fun ComposerOrNotice(
    isRetiredChannel: Boolean,
    sendBlockedByTransparentMode: Boolean,
    composer: @Composable () -> Unit,
) {
    when {
        isRetiredChannel -> RetiredChannelNotice()
        sendBlockedByTransparentMode -> TransparentModeSendNotice()
        else -> composer()
    }
}

/**
 * Replaces the composer while the connected node is in transparent mode: the node drops whatever the app sends, so the
 * affordance is removed and the reason takes its place.
 */
@Composable
internal fun TransparentModeSendNotice(modifier: Modifier = Modifier) {
    ComposerNotice(
        icon = MeshtasticIcons.Warning,
        text = stringResource(Res.string.transparent_mode_send_blocked),
        modifier = modifier.testTag(TRANSPARENT_MODE_SEND_NOTICE_TAG),
    )
}

@Composable
private fun ComposerNotice(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The text input field for composing messages.
 *
 * @param isEnabled Whether the input field should be enabled.
 * @param textFieldState The [TextFieldState] managing the input's text.
 * @param mentionCandidates Identity-stable node-id → mention entry. Only changes when a node's id or display name
 *   changes — telemetry-only updates leave this map structurally identical, preventing recomposition churn. A change is
 *   fed to the field's [OutputTransformation] through a state holder, never by replacing the transformation.
 * @param modifier The modifier for this composable.
 * @param maxByteSize The maximum allowed size of the message in bytes.
 * @param onSendMessage Callback invoked when the send button is pressed or send IME action is triggered.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod") // Due to multiple parts of the OutlinedTextField
@Composable
internal fun MessageInput(
    isEnabled: Boolean,
    isHomoglyphEncodingEnabled: Boolean,
    textFieldState: TextFieldState,
    mentionCandidates: ImmutableMap<String, MentionCandidate>,
    modifier: Modifier = Modifier,
    maxByteSize: Int = MESSAGE_CHARACTER_LIMIT_BYTES,
    onSendMessage: () -> Unit,
) {
    val currentTextRaw = textFieldState.text.toString()

    val currentText =
        if (isHomoglyphEncodingEnabled) {
            HomoglyphCharacterStringTransformer.optimizeUtf8StringWithHomoglyphs(currentTextRaw)
        } else {
            currentTextRaw
        }

    val currentByteLength =
        remember(currentText) {
            // Recalculate only when text changes
            currentText.encodeToByteArray().size
        }

    val isOverLimit = currentByteLength > maxByteSize
    val canSend = !isOverLimit && currentText.isNotEmpty() && isEnabled

    // One transformation for the field's whole life: a new instance replaces the transformed state and restarts the
    // IME session, so the latest candidates are read through this holder instead.
    val candidates = rememberUpdatedState(mentionCandidates)
    val mentionOutput = remember { mentionOutputTransformation { candidates.value } }
    val mentionQuery by
        remember(textFieldState) {
            derivedStateOf { currentMentionQuery(textFieldState.text.toString(), textFieldState.selection) }
        }
    val suggestions =
        remember(mentionQuery, mentionCandidates) {
            val query = mentionQuery?.query ?: return@remember emptyList<MentionCandidate>()
            matchingMentionCandidates(mentionCandidates.values, query)
        }

    // While the mention popup is open, Enter / send completes the top suggestion instead of sending a raw @query.
    val mentionActive = mentionQuery != null && suggestions.isNotEmpty()
    fun insertMention(candidate: MentionCandidate) {
        val q = mentionQuery ?: return
        textFieldState.edit {
            val insert = "@${candidate.id} "
            replace(q.start, q.end, insert)
            selection = TextRange(q.start + insert.length)
        }
    }
    val onSendAction: () -> Unit = {
        if (mentionActive) {
            insertMention(suggestions.first())
        } else if (canSend) {
            onSendMessage()
        }
    }

    var isFocused by remember { mutableStateOf(false) }

    val sendButton: @Composable () -> Unit = {
        // Colour, not just enablement, carries "this will send" — a greyed-out icon reads as broken rather
        // than as waiting for input.
        val sendEnabled = isEnabled && (canSend || mentionActive)
        IconButton(onClick = onSendAction, enabled = sendEnabled) {
            Icon(
                imageVector = MeshtasticIcons.Send,
                contentDescription = stringResource(Res.string.send),
                tint =
                if (sendEnabled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
    // D-pad focus search looks beyond the focused field's edge, so a trailing icon inside the field is unreachable.
    val tvMode = LocalTvMode.current

    Column(modifier = modifier.fillMaxWidth()) {
        if (mentionActive) {
            MentionSuggestions(suggestions = suggestions, onPick = ::insertMention)
        }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            OutlinedTextField(
                modifier =
                Modifier.weight(1f)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .onFocusChanged { isFocused = it.isFocused }
                    // Tunnel phase, not bubble: a multi-line field consumes Enter to insert its newline, so an
                    // Enter-to-send shortcut has to claim the event before the field ever sees it.
                    .onPreviewKeyEvent { keyEvent ->
                        // Enter-to-send is a physical-keyboard shortcut, reached past with Shift. An on-screen
                        // keyboard
                        // has no Shift, so its Enter is left alone to insert the newline it is labelled with.
                        val isEnterNoShift =
                            keyEvent.key == Key.Enter && !keyEvent.isShiftPressed && !keyEvent.isFromSoftKeyboard()
                        if (isEnterNoShift) {
                            if (keyEvent.type == KeyEventType.KeyUp) onSendAction()
                            true // consume both KeyDown and KeyUp to prevent newline insertion
                        } else {
                            false
                        }
                    },
                state = textFieldState,
                outputTransformation = mentionOutput,
                lineLimits = TextFieldLineLimits.MultiLine(1, MAX_LINES),
                enabled = isEnabled,
                isError = isOverLimit,
                placeholder = { Text(stringResource(Res.string.type_a_message)) },
                // A multi-line field must keep its Enter key: Compose only sets IME_FLAG_NO_ENTER_ACTION for
                // ImeAction.Default, and without it an IME may swap Enter for the action, leaving no way to type a
                // newline.
                keyboardOptions =
                KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
                supportingText = {
                    // The counter is only useful as the limit approaches. Showing 0/200 before a character is typed is
                    // chrome that every chat client has learned to hide.
                    if (isEnabled && currentByteLength >= maxByteSize - COUNTER_VISIBLE_WITHIN_BYTES) {
                        Text(
                            text = "$currentByteLength/$maxByteSize",
                            style = MaterialTheme.typography.bodySmall,
                            color =
                            if (isOverLimit) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.End,
                        )
                    }
                },
                // Direct byte limiting via inputTransformation in TextFieldState is complex.
                // The current approach (show error, disable send) is generally preferred for UX.
                // If strict real-time byte trimming is required, it needs careful handling of
                // cursor position and multi-byte characters, likely outside simple inputTransformation.
                trailingIcon = sendButton.takeUnless { tvMode },
            )
            if (tvMode) {
                // Level with the field's single line, not the field plus its byte counter.
                Box(modifier = Modifier.padding(top = SEND_BUTTON_TOP_PADDING, end = 8.dp)) { sendButton() }
            }
        }
        // Markdown formatting toolbar — shown once the field is focused and holds enough text to format (iOS parity).
        if (isEnabled && isFocused && currentText.length >= FORMATTING_TOOLBAR_MIN_CHARS) {
            FormattingToolbar(state = textFieldState, modifier = Modifier.padding(horizontal = 8.dp))
        }
    }
}

@Composable
private fun MentionSuggestions(suggestions: List<MentionCandidate>, onPick: (MentionCandidate) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        tonalElevation = 3.dp,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column {
            suggestions.forEach { candidate ->
                Row(
                    modifier =
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button) { onPick(candidate) }
                        .minimumInteractiveComponentSize()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = candidate.shortName,
                        style = MaterialTheme.typography.labelLargeEmphasized,
                    )
                    Text(
                        text = candidate.longName,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * The composer a live channel gets, above the notice that replaces it once that channel leaves the radio. Shown
 * together because the point is the swap: the affordance is removed, not greyed out.
 */
@PreviewLightDark
@Composable
fun RetiredChannelNoticePreview() {
    AppTheme {
        Surface {
            Column(modifier = Modifier.padding(8.dp)) {
                MessageInput(
                    isEnabled = true,
                    isHomoglyphEncodingEnabled = false,
                    mentionCandidates = persistentMapOf(),
                    textFieldState = rememberTextFieldState("Still on the air"),
                    onSendMessage = {},
                )
                Spacer(Modifier.size(16.dp))
                RetiredChannelNotice()
            }
        }
    }
}

@PreviewLightDark
@Composable
fun MessageInputPreview() {
    val mentionCandidates = persistentMapOf<String, MentionCandidate>()
    AppTheme {
        Surface {
            Column(modifier = Modifier.padding(8.dp)) {
                MessageInput(
                    isEnabled = true,
                    isHomoglyphEncodingEnabled = false,
                    mentionCandidates = mentionCandidates,
                    textFieldState = rememberTextFieldState("Hello"),
                    onSendMessage = {},
                )
                Spacer(Modifier.size(16.dp))
                MessageInput(
                    isEnabled = false,
                    isHomoglyphEncodingEnabled = false,
                    mentionCandidates = mentionCandidates,
                    textFieldState = rememberTextFieldState("Disabled"),
                    onSendMessage = {},
                )
                Spacer(Modifier.size(16.dp))
                MessageInput(
                    isEnabled = true,
                    isHomoglyphEncodingEnabled = false,
                    mentionCandidates = mentionCandidates,
                    textFieldState =
                    rememberTextFieldState(
                        "A very long message that might exceed the byte limit " +
                            "and cause an error state display for the user to see clearly.",
                    ),
                    onSendMessage = {},
                    maxByteSize = 50, // Test with a smaller limit
                )
                Spacer(Modifier.size(16.dp))
                // Test Japanese characters (multi-byte)
                MessageInput(
                    isEnabled = true,
                    isHomoglyphEncodingEnabled = false,
                    mentionCandidates = mentionCandidates,
                    textFieldState = rememberTextFieldState("こんにちは世界"), // Hello World in Japanese
                    onSendMessage = {},
                    maxByteSize = 10,
                    // Each char is 3 bytes, so "こん" (6 bytes) is ok, "こんに" (9 bytes) is ok, "こんにち"
                    // (12 bytes) is over
                )
            }
        }
    }
}
