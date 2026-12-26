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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.Contact
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.ContactSettings
import org.meshtastic.core.model.util.TimeConstants
import org.meshtastic.core.model.util.formatMuteRemainingTime
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.are_you_sure
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.channel_invalid
import org.meshtastic.core.resources.channels
import org.meshtastic.core.resources.close_selection
import org.meshtastic.core.resources.collapsed
import org.meshtastic.core.resources.contact_muted_snackbar
import org.meshtastic.core.resources.conversations
import org.meshtastic.core.resources.currently
import org.meshtastic.core.resources.delete
import org.meshtastic.core.resources.delete_messages
import org.meshtastic.core.resources.delete_selection
import org.meshtastic.core.resources.direct_messages
import org.meshtastic.core.resources.expanded
import org.meshtastic.core.resources.filter_settings
import org.meshtastic.core.resources.mark_as_read
import org.meshtastic.core.resources.mark_unread_selected
import org.meshtastic.core.resources.mute_1_week
import org.meshtastic.core.resources.mute_8_hours
import org.meshtastic.core.resources.mute_always
import org.meshtastic.core.resources.mute_notifications
import org.meshtastic.core.resources.mute_selected
import org.meshtastic.core.resources.mute_status_always
import org.meshtastic.core.resources.mute_status_muted_for_days
import org.meshtastic.core.resources.mute_status_muted_for_hours
import org.meshtastic.core.resources.mute_status_unmuted
import org.meshtastic.core.resources.muted_on_radio
import org.meshtastic.core.resources.okay
import org.meshtastic.core.resources.pin_selected
import org.meshtastic.core.resources.select_all
import org.meshtastic.core.resources.swipe_action_delete
import org.meshtastic.core.resources.swipe_action_mute
import org.meshtastic.core.resources.swipe_action_unmute
import org.meshtastic.core.resources.undo
import org.meshtastic.core.resources.unmute
import org.meshtastic.core.resources.unmute_selected
import org.meshtastic.core.ui.component.MainAppBar
import org.meshtastic.core.ui.component.MeshtasticDialog
import org.meshtastic.core.ui.component.MeshtasticImportFAB
import org.meshtastic.core.ui.component.MeshtasticTextDialog
import org.meshtastic.core.ui.component.ScrollToTopEvent
import org.meshtastic.core.ui.component.smartScrollToTop
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.Delete
import org.meshtastic.core.ui.icon.ExpandLess
import org.meshtastic.core.ui.icon.ExpandMore
import org.meshtastic.core.ui.icon.FilterList
import org.meshtastic.core.ui.icon.Keep
import org.meshtastic.core.ui.icon.MarkChatRead
import org.meshtastic.core.ui.icon.MarkChatUnread
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.SelectAll
import org.meshtastic.core.ui.icon.VolumeMute
import org.meshtastic.core.ui.icon.VolumeUp
import org.meshtastic.core.ui.theme.primaryText
import org.meshtastic.core.ui.util.parseDeepLinkOrInvalid
import org.meshtastic.core.ui.util.rememberShowToastResource
import org.meshtastic.core.ui.util.rememberTvListEntryFocus
import org.meshtastic.proto.ChannelSet
import org.meshtastic.sdk.ConnectionState
import kotlin.time.Duration.Companion.days

@Suppress("LongMethod", "CyclomaticComplexMethod", "LongParameterList")
@Composable
fun ContactsScreen(
    onNavigateToShare: () -> Unit,
    onHandleDeepLink: (CommonUri, onInvalid: () -> Unit) -> Unit,
    viewModel: ContactsViewModel,
    onClickNodeChip: (Int) -> Unit,
    onNavigateToMessages: (String) -> Unit,
    onNavigateToNodeDetails: (Int) -> Unit,
    onNavigateToFilterSettings: () -> Unit,
    scrollToTopEvents: Flow<ScrollToTopEvent>?,
    activeContactKey: String?,
) {
    val showToast = rememberShowToastResource()
    val scope = rememberCoroutineScope()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val ourNode by viewModel.ourNodeInfo.collectAsStateWithLifecycle()
    var showMuteDialog by rememberSaveable { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }

    // State for managing selected contacts
    val selectedContactKeys = remember { mutableStateListOf<String>() }
    val isSelectionModeActive by remember { derivedStateOf { selectedContactKeys.isNotEmpty() } }

    // State for contacts list. Channel placeholders (empty broadcast channels) are already merged in by the VM.
    val contacts by viewModel.contactList.collectAsStateWithLifecycle()
    val channels by viewModel.channels.collectAsStateWithLifecycle()

    val contactsListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(scrollToTopEvents) {
        scrollToTopEvents?.collectLatest { event ->
            if (event == ScrollToTopEvent.ConversationsTabPressed) {
                contactsListState.smartScrollToTop(coroutineScope)
            }
        }
    }

    // selectedContactKeys is mutated in place, so as a remember key it never changes; read it as state instead.
    val selectedContacts by
        remember(contacts) { derivedStateOf { contacts.filter { it.contactKey in selectedContactKeys } } }
    // Get message count directly from repository for selected contacts
    var selectedCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(selectedContactKeys.size, selectedContactKeys.joinToString(",")) {
        selectedCount = viewModel.getTotalMessageCount(selectedContactKeys.toList())
    }
    var pendingSwipeDelete by remember { mutableStateOf<Contact?>(null) }
    LaunchedEffect(pendingSwipeDelete) {
        val contact = pendingSwipeDelete ?: return@LaunchedEffect
        selectedContactKeys.clear()
        selectedContactKeys.add(contact.contactKey)
        selectedCount = viewModel.getTotalMessageCount(listOf(contact.contactKey))
        showDeleteDialog = true
        pendingSwipeDelete = null
    }

    val isAllMuted = remember(selectedContacts) { selectedContacts.all { it.isMuted } }
    val isAllPinned =
        remember(selectedContacts) { selectedContacts.isNotEmpty() && selectedContacts.all { it.isPinned } }

    // Callback functions for item interaction
    val onContactClick: (Contact) -> Unit = { contact ->
        if (isSelectionModeActive) {
            // If in selection mode, toggle selection
            if (selectedContactKeys.contains(contact.contactKey)) {
                selectedContactKeys.remove(contact.contactKey)
            } else {
                selectedContactKeys.add(contact.contactKey)
            }
        } else {
            // If not in selection mode, navigate to messages
            onNavigateToMessages(contact.contactKey)
        }
    }

    val onNodeChipClick: (Contact) -> Unit = { contact ->
        if (contact.contactKey.contains("!")) {
            // if it's a node, look up the nodeNum including the !
            val nodeKey = ContactKey(contact.contactKey).addressString
            val node = viewModel.getNode(nodeKey)
            onNavigateToNodeDetails(node.num)
        } else {
            // Channels
        }
    }

    val onContactLongClick: (Contact) -> Unit = { contact ->
        // Enter selection mode and select the item on long press
        if (!isSelectionModeActive) {
            selectedContactKeys.add(contact.contactKey)
        } else {
            // If already in selection mode, toggle selection
            if (selectedContactKeys.contains(contact.contactKey)) {
                selectedContactKeys.remove(contact.contactKey)
            } else {
                selectedContactKeys.add(contact.contactKey)
            }
        }
    }

    Scaffold(
        topBar = {
            MainAppBar(
                title = stringResource(Res.string.conversations),
                ourNode = ourNode,
                showNodeChip = ourNode != null && connectionState is ConnectionState.Connected,
                canNavigateUp = false,
                onNavigateUp = {},
                actions = {
                    IconButton(onClick = onNavigateToFilterSettings) {
                        Icon(
                            MeshtasticIcons.FilterList,
                            contentDescription = stringResource(Res.string.filter_settings),
                        )
                    }
                    val unreadCountTotal by viewModel.unreadCountTotal.collectAsStateWithLifecycle(0)
                    if (unreadCountTotal > 0) {
                        IconButton(onClick = { viewModel.markAllAsRead() }) {
                            Icon(
                                MeshtasticIcons.MarkChatRead,
                                contentDescription = stringResource(Res.string.mark_as_read),
                            )
                        }
                    }
                },
                onClickChip = { onClickNodeChip(it.num) },
            )
        },
        floatingActionButton = {
            if (connectionState is ConnectionState.Connected) {
                MeshtasticImportFAB(
                    onImport = { uriString ->
                        val onInvalid: () -> Unit = { scope.launch { showToast(Res.string.channel_invalid) } }
                        parseDeepLinkOrInvalid(uriString, onHandleDeepLink, onInvalid)
                    },
                    onShareChannels = onNavigateToShare,
                    isContactContext = false,
                )
            }
        },
    ) { paddingValues ->
        Column(modifier = Modifier.padding(paddingValues)) {
            if (isSelectionModeActive) {
                // Display selection toolbar when in selection mode
                SelectionToolbar(
                    selectedCount = selectedContactKeys.size,
                    onCloseSelection = { selectedContactKeys.clear() },
                    onMuteSelected = { showMuteDialog = true },
                    onMarkUnread = {
                        viewModel.markUnread(selectedContactKeys.toList())
                        selectedContactKeys.clear()
                    },
                    onTogglePin = {
                        viewModel.setPinned(selectedContactKeys.toList(), !isAllPinned)
                        selectedContactKeys.clear()
                    },
                    onDeleteSelected = { showDeleteDialog = true },
                    onSelectAll = {
                        selectedContactKeys.clear()
                        selectedContactKeys.addAll(contacts.map { it.contactKey })
                    },
                    isAllMuted = isAllMuted, // Pass the derived state
                    isAllPinned = isAllPinned,
                )
            }

            val collapsedSections by viewModel.collapsedSections.collectAsStateWithLifecycle()

            val mutedLabel = stringResource(Res.string.contact_muted_snackbar)
            val undoLabel = stringResource(Res.string.undo)

            ContactListView(
                contacts = contacts,
                selectedList = selectedContactKeys,
                activeContactKey = activeContactKey,
                onClick = onContactClick,
                onLongClick = onContactLongClick,
                onNodeChipClick = onNodeChipClick,
                onSwipeMute = { contact ->
                    val wasMuted = contact.isMuted
                    viewModel.setMuteUntil(listOf(contact.contactKey), if (wasMuted) 0L else Long.MAX_VALUE)
                    if (!wasMuted) {
                        viewModel.showSnackbar(
                            message = mutedLabel.replace("%1\$s", contact.longName),
                            actionLabel = undoLabel,
                            onAction = { viewModel.setMuteUntil(listOf(contact.contactKey), 0L) },
                        )
                    }
                },
                // Deleting a conversation drops its packets outright, so a swipe only nominates a target; the
                // confirmation opens once its message count has been read, so the dialog can never quote a stale
                // count from the previous selection.
                onSwipeDelete = { contact -> pendingSwipeDelete = contact },
                listState = contactsListState,
                channels = channels,
                collapsedSections = collapsedSections,
                onToggleSectionCollapse = viewModel::toggleSectionCollapse,
            )
        }
    }

    if (showDeleteDialog) {
        DeleteConfirmationDialog(
            selectedCount = selectedCount,
            onDismiss = { showDeleteDialog = false },
            onConfirm = {
                showDeleteDialog = false
                viewModel.deleteContacts(selectedContactKeys.toList())
                selectedContactKeys.clear()
            },
        )
    }

    // Get contact settings for the dialog
    val contactSettings by viewModel.getContactSettings().collectAsStateWithLifecycle(initialValue = emptyMap())

    if (showMuteDialog) {
        MuteNotificationsDialog(
            selectedContactKeys = selectedContactKeys.toList(),
            contactSettings = contactSettings,
            radioMutedKeys = selectedContacts.filter { it.isRadioMuted }.mapTo(mutableSetOf()) { it.contactKey },
            onDismiss = { showMuteDialog = false },
            onConfirm = { muteUntil ->
                showMuteDialog = false
                viewModel.setMuteUntil(selectedContactKeys.toList(), muteUntil)
                selectedContactKeys.clear()
            },
        )
    }
}

@Suppress("LongMethod")
@Composable
private fun MuteNotificationsDialog(
    selectedContactKeys: List<String>,
    contactSettings: Map<String, ContactSettings>,
    radioMutedKeys: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit, // Lambda to handle the confirmed mute duration
) {
    // Options for mute duration
    val muteOptions = remember {
        listOf(
            Res.string.unmute to 0L,
            Res.string.mute_8_hours to TimeConstants.EIGHT_HOURS.inWholeMilliseconds,
            Res.string.mute_1_week to 7.days.inWholeMilliseconds,
            Res.string.mute_always to Long.MAX_VALUE,
        )
    }

    // State to hold the selected mute duration index
    var selectedOptionIndex by remember { mutableIntStateOf(2) } // Default to "Always"

    MeshtasticDialog(
        onDismiss = onDismiss, // Dismiss the dialog when clicked outside
        titleRes = Res.string.mute_notifications,
        confirmTextRes = Res.string.okay,
        onConfirm = {
            val selectedMuteDuration = muteOptions[selectedOptionIndex].second
            onConfirm(selectedMuteDuration)
            onDismiss() // Dismiss the dialog after confirming
        },
        dismissTextRes = Res.string.cancel,
        text = {
            Column(modifier = Modifier.selectableGroup()) {
                // Show current mute status
                selectedContactKeys.forEach { contactKey ->
                    contactSettings[contactKey]?.let { settings ->
                        val now = nowMillis
                        val statusText =
                            when {
                                settings.muteUntil > 0 && settings.muteUntil != Long.MAX_VALUE -> {
                                    val remaining = settings.muteUntil - now
                                    if (remaining > 0) {
                                        val (days, hours) = formatMuteRemainingTime(remaining)
                                        val hoursFormatted = NumberFormatter.format(hours, 1)
                                        if (days >= 1) {
                                            stringResource(Res.string.mute_status_muted_for_days, days, hoursFormatted)
                                        } else {
                                            stringResource(Res.string.mute_status_muted_for_hours, hoursFormatted)
                                        }
                                    } else {
                                        stringResource(Res.string.mute_status_unmuted)
                                    }
                                }

                                settings.muteUntil == Long.MAX_VALUE -> stringResource(Res.string.mute_status_always)

                                else -> stringResource(Res.string.mute_status_unmuted)
                            }
                        Text(
                            text = stringResource(Res.string.currently) + " " + statusText,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    // This dialog changes only the phone's mute; the radio's is set in the channel's settings.
                    if (contactKey in radioMutedKeys) {
                        Text(
                            text = stringResource(Res.string.muted_on_radio),
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }

                muteOptions.forEachIndexed { index, (stringRes, _) ->
                    val isSelected = index == selectedOptionIndex
                    val text = stringResource(stringRes)
                    Row(
                        modifier =
                        Modifier.fillMaxWidth()
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { selectedOptionIndex = index },
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = null,
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        )
                        Text(text = text, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
    )
}

@Composable
private fun DeleteConfirmationDialog(
    selectedCount: Int, // Number of items to be deleted
    onDismiss: () -> Unit,
    onConfirm: () -> Unit, // Lambda to handle the delete action
) {
    val deleteMessage =
        pluralStringResource(
            Res.plurals.delete_messages,
            selectedCount,
            selectedCount, // Pass the count as a format argument
        )

    MeshtasticTextDialog(
        titleRes = Res.string.are_you_sure,
        message = deleteMessage,
        confirmTextRes = Res.string.delete,
        onConfirm = {
            onConfirm()
            onDismiss() // Dismiss the dialog after confirming
        },
        onDismiss = onDismiss,
    )
}

@Composable
private fun SelectionToolbar(
    selectedCount: Int,
    onCloseSelection: () -> Unit,
    onMuteSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onSelectAll: () -> Unit,
    onMarkUnread: () -> Unit,
    onTogglePin: () -> Unit,
    isAllMuted: Boolean,
    isAllPinned: Boolean,
) {
    TopAppBar(
        title = { Text(text = "$selectedCount") },
        navigationIcon = {
            IconButton(onClick = onCloseSelection) {
                Icon(MeshtasticIcons.Close, contentDescription = stringResource(Res.string.close_selection))
            }
        },
        actions = {
            IconButton(onClick = onMuteSelected) {
                Icon(
                    imageVector =
                    if (isAllMuted) {
                        MeshtasticIcons.VolumeUp
                    } else {
                        MeshtasticIcons.VolumeMute
                    },
                    contentDescription =
                    stringResource(
                        if (isAllMuted) {
                            Res.string.unmute_selected
                        } else {
                            Res.string.mute_selected
                        },
                    ),
                )
            }
            IconToggleButton(checked = isAllPinned, onCheckedChange = { onTogglePin() }) {
                Icon(
                    imageVector = MeshtasticIcons.Keep,
                    contentDescription = stringResource(Res.string.pin_selected),
                )
            }
            IconButton(onClick = onMarkUnread) {
                Icon(
                    MeshtasticIcons.MarkChatUnread,
                    contentDescription = stringResource(Res.string.mark_unread_selected),
                )
            }
            IconButton(onClick = onDeleteSelected) {
                Icon(MeshtasticIcons.Delete, contentDescription = stringResource(Res.string.delete_selection))
            }
            IconButton(onClick = onSelectAll) {
                Icon(MeshtasticIcons.SelectAll, contentDescription = stringResource(Res.string.select_all))
            }
        },
    )
}

@Composable
private fun ContactListView(
    contacts: List<Contact>,
    selectedList: List<String>,
    activeContactKey: String?,
    onClick: (Contact) -> Unit,
    onLongClick: (Contact) -> Unit,
    onNodeChipClick: (Contact) -> Unit,
    onSwipeMute: (Contact) -> Unit,
    onSwipeDelete: (Contact) -> Unit,
    listState: LazyListState,
    collapsedSections: Set<String>,
    onToggleSectionCollapse: (String) -> Unit,
    modifier: Modifier = Modifier,
    channels: ChannelSet? = null,
) {
    val haptic = LocalHapticFeedback.current
    val (channelContacts, dmContacts) =
        remember(contacts) {
            val (channelPart, dmPart) = contacts.partition { it.section() == ContactSection.CHANNELS }
            // Channels keep a fixed slot order (channel index); DMs stay in the query's recency order. Pinned rows
            // rise to the top of their own section — Kotlin's sort is stable, so the order below is preserved within
            // each group. Pinning matters most for DMs, where an active conversation otherwise pushes others down;
            // channels already have a deterministic order, so pinning one just reorders that.
            // A retired channel has no slot, so it sorts after every live one rather than ahead of the primary.
            channelPart
                .sortedBy { ContactKey(it.contactKey).channelOrNull ?: Int.MAX_VALUE }
                .sortedByDescending { it.isPinned } to dmPart.sortedByDescending { it.isPinned }
        }
    val channelsTitle = stringResource(Res.string.channels)
    val dmTitle = stringResource(Res.string.direct_messages)

    // On a TV, the screen opens on the first contact rather than a top-bar action.
    val firstRowFocus = rememberTvListEntryFocus()
    val channelsCollapsed = ContactSection.CHANNELS.key in collapsedSections
    val channelsLeadFocus = channelContacts.isNotEmpty() && !channelsCollapsed
    LazyColumn(state = listState, modifier = modifier.fillMaxSize()) {
        contactSection(
            section = ContactSection.CHANNELS,
            title = channelsTitle,
            sectionContacts = channelContacts,
            collapsed = channelsCollapsed,
            firstRowFocus = if (channelsLeadFocus) firstRowFocus else Modifier,
            onToggleCollapse = onToggleSectionCollapse,
            selectedList = selectedList,
            activeContactKey = activeContactKey,
            onClick = onClick,
            onLongClick = onLongClick,
            onNodeChipClick = onNodeChipClick,
            onSwipeMute = onSwipeMute,
            onSwipeDelete = onSwipeDelete,
            channels = channels,
            haptic = haptic,
        )

        contactSection(
            section = ContactSection.DIRECT_MESSAGES,
            title = dmTitle,
            sectionContacts = dmContacts,
            collapsed = ContactSection.DIRECT_MESSAGES.key in collapsedSections,
            firstRowFocus = if (channelsLeadFocus) Modifier else firstRowFocus,
            onToggleCollapse = onToggleSectionCollapse,
            selectedList = selectedList,
            activeContactKey = activeContactKey,
            onClick = onClick,
            onLongClick = onLongClick,
            onNodeChipClick = onNodeChipClick,
            onSwipeMute = onSwipeMute,
            onSwipeDelete = onSwipeDelete,
            channels = channels,
            haptic = haptic,
        )
    }
}

private fun LazyListScope.contactSection(
    section: ContactSection,
    title: String,
    sectionContacts: List<Contact>,
    collapsed: Boolean,
    onToggleCollapse: (String) -> Unit,
    selectedList: List<String>,
    activeContactKey: String?,
    onClick: (Contact) -> Unit,
    onLongClick: (Contact) -> Unit,
    onNodeChipClick: (Contact) -> Unit,
    onSwipeMute: (Contact) -> Unit,
    onSwipeDelete: (Contact) -> Unit,
    channels: ChannelSet?,
    haptic: HapticFeedback,
    firstRowFocus: Modifier = Modifier,
) {
    if (sectionContacts.isEmpty()) return

    stickyHeader(key = "${section.key}_header") {
        ContactSectionHeader(
            title = title,
            count = sectionContacts.size,
            collapsed = collapsed,
            onClick = { onToggleCollapse(section.key) },
        )
    }

    if (!collapsed) {
        items(count = sectionContacts.size, key = { index -> sectionContacts[index].contactKey }) { index ->
            val contact = sectionContacts[index]
            Box(modifier = if (index == 0) firstRowFocus else Modifier) {
                SwipeableContactRow(
                    contact = contact,
                    // Selection mode owns the row's gestures; a swipe there would fight multi-select.
                    enabled = selectedList.isEmpty(),
                    onMute = { onSwipeMute(contact) },
                    onDelete = { onSwipeDelete(contact) },
                ) {
                    ContactItem(
                        contact = contact,
                        selected = selectedList.contains(contact.contactKey),
                        isActive = contact.contactKey == activeContactKey,
                        onClick = { onClick(contact) },
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongClick(contact)
                        },
                        onNodeChipClick = { onNodeChipClick(contact) },
                        channels = channels,
                        inSelectionMode = selectedList.isNotEmpty(),
                    )
                }
            }
        }
    }
}

/**
 * One-handed row actions: swipe toward the reading direction to mute, away from it to delete.
 *
 * The action fires from `onDismiss`, which the box raises once per settle. It must not fire from `confirmValueChange`:
 * that runs from the fling's `calculateSnapOffset`, so it is called once per frame — a single swipe fired mute nine
 * times, leaving the result decided by frame-count parity and stacking a snackbar per call. It is also deprecated in
 * `AnchoredDraggable`, which directs callers at the anchor set instead.
 *
 * `SwipeToDismissBox` disables its own gestures while the row is settled in a dismissed direction, so animating home is
 * what re-arms the next swipe rather than mere decoration.
 *
 * Mute is instant and undoable from a snackbar; delete is not, because [ContactsViewModel.deleteContacts] hard deletes
 * the conversation's packets with nothing to restore from, so it routes into the same confirmation dialog the selection
 * toolbar uses.
 */
@Composable
internal fun SwipeableContactRow(
    contact: Contact,
    enabled: Boolean,
    onMute: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    // These outlive a recomposition, so without them the callbacks would stay the ones captured the first time — and
    // they read the contact's mute state, which is exactly what a swipe changes.
    val currentOnMute by rememberUpdatedState(onMute)
    val currentOnDelete by rememberUpdatedState(onDelete)
    val dismissState = rememberSwipeToDismissBoxState()
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(dismissState) {
        // A tick the moment the swipe becomes eligible, so the row can be committed or dragged back without
        // watching it. `snapshotFlow` is distinct-until-changed, so re-crossing the threshold ticks again.
        snapshotFlow { dismissState.targetValue }
            .collect { target ->
                if (target != SwipeToDismissBoxValue.Settled) {
                    haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                }
            }
    }
    // Kept stable on purpose: the box raises `onDismiss` from a `LaunchedEffect` keyed on the lambda, so a fresh one
    // each recomposition would re-fire the action for a row that is still settled open.
    val onDismiss = remember {
        { direction: SwipeToDismissBoxValue ->
            when (direction) {
                SwipeToDismissBoxValue.StartToEnd -> currentOnMute()
                SwipeToDismissBoxValue.EndToStart -> currentOnDelete()
                SwipeToDismissBoxValue.Settled -> Unit
            }
        }
    }
    LaunchedEffect(dismissState) {
        snapshotFlow { dismissState.settledValue }
            .collect { settled ->
                if (settled == SwipeToDismissBoxValue.Settled) return@collect
                // `AnchoredDraggableState` serialises mutations, so the first attempt can lose to the gesture's own
                // settle still holding the mutex; retrying wins uncontended rather than leaving the row stranded.
                while (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
                    try {
                        dismissState.reset()
                    } catch (interrupted: CancellationException) {
                        // Ours to retry unless the effect itself is going away.
                        if (!currentCoroutineContext().isActive) throw interrupted
                    }
                }
            }
    }
    // The same two actions without the gesture: a swipe is unusable under a screen reader, and Material asks for a
    // non-swipe route to anything a swipe can reach.
    val muteLabel =
        stringResource(if (contact.isMuted) Res.string.swipe_action_unmute else Res.string.swipe_action_mute)
    val deleteLabel = stringResource(Res.string.swipe_action_delete)
    val rowActions =
        remember(muteLabel, deleteLabel) {
            listOf(
                CustomAccessibilityAction(muteLabel) {
                    currentOnMute()
                    true
                },
                CustomAccessibilityAction(deleteLabel) {
                    currentOnDelete()
                    true
                },
            )
        }
    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = { SwipeBackground(dismissState.dismissDirection, contact.isMuted) },
        modifier = Modifier.semantics { customActions = rowActions },
        gesturesEnabled = enabled,
        onDismiss = onDismiss,
        content = { content() },
    )
}

@Composable
private fun SwipeBackground(direction: SwipeToDismissBoxValue, isMuted: Boolean) {
    val muting = direction == SwipeToDismissBoxValue.StartToEnd
    val color =
        when (direction) {
            SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.secondaryContainer
            SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
            SwipeToDismissBoxValue.Settled -> Color.Transparent
        }
    val contentColor =
        when (direction) {
            SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.onSecondaryContainer
            SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.onErrorContainer
            SwipeToDismissBoxValue.Settled -> Color.Transparent
        }
    val label =
        when {
            direction == SwipeToDismissBoxValue.EndToStart -> stringResource(Res.string.swipe_action_delete)
            isMuted -> stringResource(Res.string.swipe_action_unmute)
            else -> stringResource(Res.string.swipe_action_mute)
        }
    Row(
        modifier = Modifier.fillMaxSize().background(color).padding(horizontal = 20.dp),
        horizontalArrangement = if (muting) Arrangement.Start else Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (direction == SwipeToDismissBoxValue.Settled) return@Row
        Icon(
            imageVector =
            when {
                direction == SwipeToDismissBoxValue.EndToStart -> MeshtasticIcons.Delete
                isMuted -> MeshtasticIcons.VolumeUp
                else -> MeshtasticIcons.VolumeMute
            },
            contentDescription = label,
            tint = contentColor,
        )
    }
}

@Composable
private fun ContactSectionHeader(title: String, count: Int, collapsed: Boolean, onClick: () -> Unit) {
    val expandStateDescription = stringResource(if (collapsed) Res.string.collapsed else Res.string.expanded)
    Row(
        modifier =
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { stateDescription = expandStateDescription }
            .minimumInteractiveComponentSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$title ($count)",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primaryText,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Icon(
            imageVector = if (collapsed) MeshtasticIcons.ExpandMore else MeshtasticIcons.ExpandLess,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}
