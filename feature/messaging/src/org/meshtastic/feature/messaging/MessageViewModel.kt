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

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.util.currentLocaleCode
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.model.ContactSettings
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.ActiveConversationTracker
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.CustomEmojiPrefs
import org.meshtastic.core.repository.FilterPrefs
import org.meshtastic.core.repository.HomoglyphPrefs
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.MessagingController
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.QuickChatActionRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.TransparentModeController
import org.meshtastic.core.repository.UiPrefs
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.repository.usecase.SendMessageUseCase
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.translation_failed
import org.meshtastic.core.resources.translation_model_download_failed
import org.meshtastic.core.resources.translation_not_required
import org.meshtastic.core.resources.transparent_mode_send_blocked
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.core.ui.viewmodel.errorEventFlow
import org.meshtastic.core.ui.viewmodel.safeLaunch
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.feature.messaging.component.DEFAULT_QUICK_EMOJIS
import org.meshtastic.feature.messaging.translation.DownloadResult
import org.meshtastic.feature.messaging.translation.MessageTranslationService
import org.meshtastic.feature.messaging.translation.TranslationResult
import org.meshtastic.proto.ChannelSet

/**
 * Test seam for resolving [UiText] to a plain string. Unit tests replace [resolve] so ViewModel snackbar paths don't
 * depend on the compose-resources runtime (same pattern as NodeDetailUiTextResolver).
 */
internal object MessagingUiTextResolver {
    var resolve: suspend (UiText) -> String = { it.resolve() }
}

/** State of the translation-model download dialog on the message screen. */
sealed interface TranslationDialogState {
    data object Hidden : TranslationDialogState

    /** Ask the user to confirm downloading the missing [languageTags] models (~[estimatedSizeMb] MB). */
    data class DownloadPrompt(val message: Message, val languageTags: List<String>, val estimatedSizeMb: Int) :
        TranslationDialogState

    data class Downloading(val message: Message) : TranslationDialogState
}

@Suppress("LongParameterList", "TooManyFunctions")
@AssistedInject
class MessageViewModel(
    @Assisted private val savedStateHandle: SavedStateHandle,
    private val nodeRepository: NodeRepository,
    radioConfigRepository: RadioConfigRepository,
    quickChatActionRepository: QuickChatActionRepository,
    connectionStateProvider: ConnectionStateProvider,
    private val messagingController: MessagingController,
    private val packetRepository: PacketRepository,
    private val uiPrefs: UiPrefs,
    private val customEmojiPrefs: CustomEmojiPrefs,
    homoglyphEncodingPrefs: HomoglyphPrefs,
    filterPrefs: FilterPrefs,
    private val meshNotificationManager: MeshNotificationManager,
    private val activeConversationTracker: ActiveConversationTracker,
    private val sendMessageUseCase: SendMessageUseCase,
    private val messageTranslationService: MessageTranslationService,
    private val snackbarManager: SnackbarManager,
    private val transparentModeController: TransparentModeController,
) : ViewModel() {
    @AssistedFactory
    @ViewModelAssistedFactoryKey(MessageViewModel::class)
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ViewModelAssistedFactory {
        override fun create(extras: CreationExtras): MessageViewModel = create(extras.createSavedStateHandle())

        fun create(savedStateHandle: SavedStateHandle): MessageViewModel
    }

    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _draftMessage = MutableStateFlow<String?>(null)

    /** Persisted draft for the conversation on screen. Null until [loadDraft] has read it back. */
    val draftMessage: StateFlow<String?> = _draftMessage.asStateFlow()

    private val sendErrorEvents = errorEventFlow()

    private var pendingDraftPersistence: Job? = null

    private var draftContactKey: String? = null

    /**
     * Reads the stored draft for [contactKey] once per conversation.
     *
     * [SavedStateHandle] wins over the database when it holds something, because it can carry keystrokes newer than the
     * last debounced write — the database copy is what makes the draft visible to the conversation list and survive the
     * screen being popped.
     */
    fun loadDraft(contactKey: String) {
        if (draftContactKey == contactKey) return
        draftContactKey = contactKey
        _draftMessage.value = null
        // The coroutine itself stays on the view-model dispatcher and only the database read hops to IO, so the
        // publish below is ordered against everything else the view model does rather than racing it.
        safeLaunch(tag = "loadDraft") {
            val restored = savedStateHandle.get<String>(draftKey(contactKey))
            val loaded =
                restored?.takeIf { it.isNotEmpty() }
                    ?: withContext(ioDispatcher) { packetRepository.getDraft(contactKey) }
            // Two loads can be in flight after a fast switch between conversations; only the one still current may
            // publish, or one conversation's unsent text surfaces in another.
            if (draftContactKey == contactKey) _draftMessage.value = loaded
        }
    }

    /**
     * Updates the in-memory draft immediately; the durable writes are debounced by [DRAFT_PERSISTENCE_DELAY_MS], so
     * rapid edits cancel the prior pending flush and only the trailing value persists. On process death within that
     * window the last ≤[DRAFT_PERSISTENCE_DELAY_MS] of typing is not durably saved — a conscious trade-off to avoid
     * per-keystroke jank.
     *
     * No-ops while [draftMessage] is still null, so the composer's initial empty value cannot erase a stored draft
     * before it has been read back.
     */
    fun setDraftMessage(text: String) {
        if (_draftMessage.value == null) return
        _draftMessage.value = text
        val contactKey = draftContactKey ?: return
        pendingDraftPersistence?.cancel()
        pendingDraftPersistence = viewModelScope.launch {
            delay(DRAFT_PERSISTENCE_DELAY_MS)
            savedStateHandle[draftKey(contactKey)] = text
            withContext(ioDispatcher) { packetRepository.setDraft(contactKey, text) }
        }
    }

    fun clearDraftMessage() {
        _draftMessage.value = ""
        pendingDraftPersistence?.cancel()
        pendingDraftPersistence = null
        draftContactKey?.let { contactKey ->
            savedStateHandle[draftKey(contactKey)] = ""
            safeLaunch(context = ioDispatcher, tag = "clearDraft") { packetRepository.setDraft(contactKey, "") }
        }
    }

    val ourNodeInfo = nodeRepository.ourNodeInfo

    val connectionState = connectionStateProvider.connectionState

    /** The connected node is a raw LoRa modem (transparent mode) and drops whatever this app sends through it. */
    val sendBlockedByTransparentMode: StateFlow<Boolean> =
        transparentModeController.active.stateInWhileSubscribed(initialValue = false)

    private fun reportTransparentMode(outcome: SendMessageOutcome) {
        if (outcome == SendMessageOutcome.TransparentMode) {
            sendErrorEvents.tryEmit(UiText.Resource(Res.string.transparent_mode_send_blocked))
        }
    }

    val nodeList: StateFlow<List<Node>> = nodeRepository.getNodes().stateInWhileSubscribed(initialValue = emptyList())

    val channels = radioConfigRepository.channelSetFlow.stateInWhileSubscribed(ChannelSet.Builder().build())

    val showQuickChat = uiPrefs.showQuickChat

    val showFullMessageTimestamps = uiPrefs.showFullMessageTimestamps

    val messageFilterEnabled = filterPrefs.filterEnabled

    private val _showFiltered = MutableStateFlow(false)
    val showFiltered: StateFlow<Boolean> = _showFiltered.asStateFlow()

    val quickChatActions = quickChatActionRepository.getAllActions().stateInWhileSubscribed(initialValue = emptyList())

    val contactSettings: StateFlow<Map<String, ContactSettings>> =
        packetRepository.getContactSettings().stateInWhileSubscribed(initialValue = emptyMap())

    /**
     * Token the repository currently publishes for paged rows. Invalidation only: the screen drops a selection scoped
     * to a superseded database with it; rows are never labeled from it — they carry their own token.
     */
    val messageSource: StateFlow<DatabaseSource?> = packetRepository.currentMessageSource.stateInWhileSubscribed(null)

    private val contactKeyForPagedMessages: MutableStateFlow<String?> = MutableStateFlow(null)
    private val pagedMessagesForContactKey: Flow<PagingData<Message>> =
        combine(contactKeyForPagedMessages.filterNotNull(), _showFiltered) { contactKey, showFiltered ->
            contactKey to showFiltered
        }
            // The repository composes the effective filter from each database generation's own contact
            // settings, so contact-settings updates never reach this chain: draft, read-marker and mute
            // writes cannot replace the pager, and a database switch is handled by the repository's own
            // active-database flow.
            .distinctUntilChanged()
            .flatMapLatest { (contactKey, showFiltered) ->
                packetRepository.getMessagesFromPaged(contactKey, showFiltered, ::getNode)
            }
            .cachedIn(viewModelScope)

    val frequentEmojis: List<String>
        get() =
            customEmojiPrefs.customEmojiFrequency.value
                ?.split(",")
                ?.mapNotNull { entry ->
                    val parts = entry.split("=", limit = 2)
                    val count = parts.getOrNull(1)?.toIntOrNull()
                    if (parts.size == 2 && parts[0].isNotEmpty() && count != null) parts[0] to count else null
                }
                ?.sortedByDescending { it.second }
                ?.map { it.first }
                ?.take(6) ?: DEFAULT_QUICK_EMOJIS

    val homoglyphEncodingEnabled = homoglyphEncodingPrefs.homoglyphEncodingEnabled

    /**
     * The uuid of the first unread row, held only while the anchor naming it belongs to the database the repository
     * publishes: the anchor emission carries the token of the database whose query produced it, so a database switch
     * withholds it until the replacement database's own anchor lands, and a colliding uuid in the replacement can never
     * take the divider while an emission from the superseded database is still current.
     */
    val firstUnreadMessageUuid: StateFlow<Long?> =
        contactKeyForPagedMessages
            .filterNotNull()
            .flatMapLatest { contact ->
                packetRepository.getFirstUnreadMessageAnchor(contact).combine(packetRepository.currentMessageSource) {
                        anchor,
                        published,
                    ->
                    anchor.takeIf { it.source == published }?.uuid
                }
            }
            .stateInWhileSubscribed(null)

    val hasUnreadMessages: StateFlow<Boolean?> =
        contactKeyForPagedMessages
            .filterNotNull()
            .flatMapLatest { packetRepository.hasUnreadMessages(it) }
            .stateInWhileSubscribed(null)

    val unreadCount: StateFlow<Int> =
        contactKeyForPagedMessages
            .filterNotNull()
            .flatMapLatest { packetRepository.getUnreadCountFlow(it) }
            .stateInWhileSubscribed(0)

    val filteredCount: StateFlow<Int> =
        contactKeyForPagedMessages
            .filterNotNull()
            .flatMapLatest { packetRepository.getFilteredCountFlow(it) }
            .stateInWhileSubscribed(0)

    // region ── Search ──

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isSearchActive = MutableStateFlow(false)
    val isSearchActive: StateFlow<Boolean> = _isSearchActive.asStateFlow()

    private val _searchResultIndex = MutableStateFlow(0)
    val searchResultIndex: StateFlow<Int> = _searchResultIndex.asStateFlow()

    @OptIn(FlowPreview::class)
    val searchResults: StateFlow<List<Message>> =
        combine(_searchQuery, contactKeyForPagedMessages) { query, contactKey -> query to contactKey }
            .debounce(SEARCH_DEBOUNCE_MS)
            .flatMapLatest { (query, contactKey) ->
                if (query.length < MIN_SEARCH_LENGTH) {
                    flowOf(emptyList())
                } else {
                    packetRepository.searchMessages(query, contactKey, ::getNode)
                }
            }
            .stateInWhileSubscribed(emptyList())

    /** The currently focused search result message (for scroll-to-match). */
    val currentSearchResult: StateFlow<Message?> =
        combine(searchResults, _searchResultIndex) { results, index -> results.getOrNull(index) }
            .stateInWhileSubscribed(null)

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        _searchResultIndex.value = 0
    }

    fun navigateToNextResult() {
        val max = searchResults.value.size
        if (max == 0) return
        _searchResultIndex.update { (it + 1) % max }
    }

    fun navigateToPreviousResult() {
        val max = searchResults.value.size
        if (max == 0) return
        _searchResultIndex.update { if (it == 0) max - 1 else it - 1 }
    }

    fun toggleSearch() {
        _isSearchActive.value = !_isSearchActive.value
        if (!_isSearchActive.value) {
            _searchQuery.value = ""
            _searchResultIndex.value = 0
        }
    }

    fun closeSearch() {
        _isSearchActive.value = false
        _searchQuery.value = ""
        _searchResultIndex.value = 0
    }

    // endregion

    private val _translationDialogState = MutableStateFlow<TranslationDialogState>(TranslationDialogState.Hidden)
    val translationDialogState: StateFlow<TranslationDialogState> = _translationDialogState.asStateFlow()

    /**
     * The one translation or model-download operation whose dialog effects may still act. Declared before [init]
     * because the publication collector's first emission runs during construction under `Dispatchers.Main.immediate`.
     */
    private var pendingTranslationJob: Job? = null

    init {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            sendErrorEvents.collect { snackbarManager.showSnackbar(MessagingUiTextResolver.resolve(it)) }
        }
        // A database switch invalidates captured state a bare uuid would re-resolve against the replacement
        // database: the search anchor (its index points into a replaced list) and the translation dialog's
        // captured row (its writes would land on a colliding row's uuid).
        viewModelScope.launch {
            packetRepository.currentMessageSource.collect { published ->
                _searchResultIndex.value = 0
                // The pending translation or download work was taken under the superseded database: cancel it,
                // and its guarded completion acts on nothing, exactly like the captured dialog dropped below.
                invalidateTranslationWork()
                when (val dialog = _translationDialogState.value) {
                    is TranslationDialogState.DownloadPrompt ->
                        if (dialog.message.source != published) {
                            _translationDialogState.value = TranslationDialogState.Hidden
                        }

                    is TranslationDialogState.Downloading ->
                        if (dialog.message.source != published) {
                            _translationDialogState.value = TranslationDialogState.Hidden
                        }

                    TranslationDialogState.Hidden -> {}
                }
            }
        }
        val contactKey = savedStateHandle.get<String>("contactKey")
        if (contactKey != null) {
            contactKeyForPagedMessages.value = contactKey
        }
    }

    fun setContactKey(contactKey: String) {
        if (contactKeyForPagedMessages.value != contactKey) {
            contactKeyForPagedMessages.value = contactKey
        }
    }

    fun setTitle(title: String) {
        _title.value = title
    }

    fun getMessagesFromPaged(contactKey: String): Flow<PagingData<Message>> {
        if (contactKeyForPagedMessages.value != contactKey) {
            contactKeyForPagedMessages.value = contactKey
        }
        return pagedMessagesForContactKey
    }

    /**
     * Returns a non-paged reactive [Flow] of messages for a conversation. Used by desktop targets that don't use
     * paging-compose.
     *
     * @param contactKey The unique contact key identifying the conversation.
     * @param limit Optional maximum number of messages to return (null = all).
     */
    fun getMessagesFlow(contactKey: String, limit: Int? = null): Flow<List<Message>> {
        if (contactKeyForPagedMessages.value != contactKey) {
            contactKeyForPagedMessages.value = contactKey
        }
        return packetRepository.getMessagesFrom(contactKey, limit = limit, getNode = ::getNode)
    }

    fun toggleShowQuickChat() {
        uiPrefs.toggleShowQuickChat()
    }

    fun toggleShowFiltered() {
        _showFiltered.update { !it }
    }

    fun setContactFilteringDisabled(contactKey: String, disabled: Boolean) {
        safeLaunch(context = ioDispatcher, tag = "setContactFilteringDisabled") {
            packetRepository.setContactFilteringDisabled(contactKey, disabled)
        }
    }

    fun getNode(userId: String?) = nodeRepository.getNode(userId ?: NodeAddress.ID_BROADCAST)

    fun getUser(userId: String?) = nodeRepository.getUser(userId ?: NodeAddress.ID_BROADCAST)

    /** Name to show for a node: its local display name when set, else the broadcast long name. */
    fun getLongName(userId: String?): String {
        val id = userId ?: NodeAddress.ID_BROADCAST
        return nodeRepository.getNode(id).displayName.ifBlank { nodeRepository.getUser(id).long_name }
    }

    /**
     * Sends a message to a contact or channel.
     *
     * If the message is a direct message (no channel specified), this function will:
     * - If the device firmware version is older than 2.7.12, it will mark the destination node as a favorite to prevent
     *   it from being removed from the on-device node database.
     * - If the device firmware version is 2.7.12 or newer, it will send a shared contact to the destination node.
     *
     * @param str The message content.
     * @param contactKey The unique contact key, which is a combination of channel (optional) and node ID. Defaults to
     *   broadcasting on channel 0.
     * @param replyId The ID of the message this is a reply to, if any.
     */
    fun sendMessage(str: String, contactKey: String = "0${NodeAddress.ID_BROADCAST}", replyId: Int? = null) {
        safeLaunch(errorEvents = sendErrorEvents, tag = "sendMessage") {
            reportTransparentMode(sendMessageUseCase.invoke(str, contactKey, replyId))
        }
    }

    fun sendReaction(emoji: String, replyId: Int, contactKey: String, source: DatabaseSource?) =
        safeLaunch(tag = "sendReaction") {
            if (transparentModeController.active.first()) {
                reportTransparentMode(SendMessageOutcome.TransparentMode)
                return@safeLaunch
            }
            // Forwarded verbatim: admission runs against the active database in the controller, never the published
            // token.
            messagingController.sendReaction(emoji, replyId, contactKey, source)
        }

    fun deleteMessages(uuidList: List<Long>, source: DatabaseSource?) =
        safeLaunch(context = ioDispatcher, tag = "deleteMessages") { packetRepository.deleteMessages(uuidList, source) }

    /**
     * Sends message [uuid] again in place: it keeps its position and reply link, and a refused or failed send leaves
     * the row as it was.
     */
    fun resendMessage(uuid: Long, contactKey: String, source: DatabaseSource?) {
        safeLaunch(errorEvents = sendErrorEvents, tag = "resendMessage") {
            reportTransparentMode(sendMessageUseCase.resend(uuid, contactKey, source))
        }
    }

    // region ── Translation ──

    /** Installs [job] as the one translation work in flight, superseding any pending work. */
    private fun beginTranslationWork(job: Job) {
        pendingTranslationJob?.cancel()
        pendingTranslationJob = job
        // The dialog described the superseded work: a replacement that needs no download or raises its own prompt
        // later must never leave a Downloading state from work this call just cancelled on the screen.
        _translationDialogState.value = TranslationDialogState.Hidden
    }

    /** Drops the pending translation work: its dialog effects must not outlive a dismissal or a database switch. */
    private fun invalidateTranslationWork() {
        pendingTranslationJob?.cancel()
        pendingTranslationJob = null
    }

    /** Whether [job]'s completions may still act: a superseded or invalidated operation never does. */
    private fun translationWorkCurrent(job: Job): Boolean = pendingTranslationJob === job

    /** Whether on-device translation into the current locale is possible (always false on FOSS/desktop). */
    val translationAvailable: StateFlow<Boolean> = flow {
        emit(messageTranslationService.isLanguageAvailable(currentLocaleCode()))
    }
        .stateInWhileSubscribed(initialValue = false)

    /** Translates [message] into the device language, or just re-shows a previously persisted translation. */
    // Translation methods use plain safeLaunch (like sendMessage): every call inside is a main-safe suspend
    // function (the repository hops to IO internally), and tests stay on the deterministic test scheduler.
    fun translateMessage(message: Message) = safeLaunch(tag = "translateMessage") {
        // The write carries the row's own database token: a row captured before a database switch must not
        // write its translation onto a replacement row that reused its uuid in the newly active database.
        // Starting the work also supersedes any pending translation or download, and every effect below re-checks
        // that this operation still stands before it renders, notifies, or reports an error, so a delayed or
        // non-cooperative completion can neither recreate a superseded row's prompt nor dismiss a newer one.
        val job = coroutineContext.job
        beginTranslationWork(job)
        if (message.translatedText != null) {
            packetRepository.setShowTranslated(message.uuid, true, message.source)
            return@safeLaunch
        }
        when (val result = messageTranslationService.translate(message.text, currentLocaleCode())) {
            is TranslationResult.Success ->
                packetRepository.setMessageTranslation(message.uuid, result.translatedText, message.source)

            is TranslationResult.NotRequired ->
                if (translationWorkCurrent(job)) {
                    snackbarManager.showSnackbar(
                        MessagingUiTextResolver.resolve(UiText.Resource(Res.string.translation_not_required)),
                    )
                }

            is TranslationResult.ModelDownloadRequired ->
                if (translationWorkCurrent(job)) {
                    _translationDialogState.value =
                        TranslationDialogState.DownloadPrompt(message, result.languageTags, result.estimatedSizeMb)
                }

            is TranslationResult.Unavailable ->
                if (translationWorkCurrent(job)) {
                    snackbarManager.showSnackbar(
                        MessagingUiTextResolver.resolve(UiText.Resource(Res.string.translation_failed)),
                    )
                }
        }
    }

    fun toggleShowTranslated(message: Message) = safeLaunch(tag = "toggleShowTranslated") {
        packetRepository.setShowTranslated(message.uuid, !message.showTranslated, message.source)
    }

    fun confirmTranslationModelDownload() {
        val prompt = _translationDialogState.value as? TranslationDialogState.DownloadPrompt ?: return
        safeLaunch(tag = "downloadTranslationModel") {
            val job = coroutineContext.job
            beginTranslationWork(job)
            _translationDialogState.value = TranslationDialogState.Downloading(prompt.message)
            val result = messageTranslationService.downloadLanguageModels(prompt.languageTags)
            // Cancellation from a source switch, a dismissal, or a newer operation is cooperative; this check is
            // the guard for a completion that lands anyway: a finished download cannot dismiss a newer dialog,
            // and its error or auto-continue acts on nothing once the work was invalidated.
            if (translationWorkCurrent(job)) {
                _translationDialogState.value = TranslationDialogState.Hidden
                when (result) {
                    is DownloadResult.Success -> translateMessage(prompt.message)

                    is DownloadResult.Failed ->
                        snackbarManager.showSnackbar(
                            MessagingUiTextResolver.resolve(
                                UiText.Resource(Res.string.translation_model_download_failed),
                            ),
                        )
                }
            }
        }
    }

    fun dismissTranslationDialog() {
        invalidateTranslationWork()
        _translationDialogState.value = TranslationDialogState.Hidden
    }

    // endregion

    /**
     * Marks [contactKey] as the conversation on screen so an arriving message for it is not also announced as a
     * notification. Paired with [onConversationHidden] on pause — backgrounding the app hides the screen, which is what
     * makes a single signal enough.
     */
    fun onConversationVisible(contactKey: String) = activeConversationTracker.setActive(contactKey)

    fun onConversationHidden(contactKey: String) = activeConversationTracker.clearActive(contactKey)

    fun clearUnreadCount(contact: String, messageUuid: Long, lastReadTimestamp: Long, source: DatabaseSource?) =
        safeLaunch(context = ioDispatcher, tag = "clearUnreadCount") {
            // One admitted write guards the watermark against the admitted database's own settings and lands both
            // the unread clear and the last-read marker together: the contact-settings snapshot this used to read
            // belongs to neither database across a switch, so the two separately admitted writes could mark unseen
            // rows read or split the acknowledgment across databases.
            val admitted = packetRepository.markConversationRead(contact, messageUuid, lastReadTimestamp, source)
            if (!admitted) {
                return@safeLaunch
            }
            // The count decision belongs to the acknowledged database: a count read from whatever is current could
            // let a superseded acknowledgment cancel the replacement database's notification for the same contact.
            val unreadCount = packetRepository.getUnreadCount(contact, source) ?: return@safeLaunch
            // The count is read before this suspends, so it can be stale by the time the cancel lands. Re-checking
            // that the conversation is still on screen closes the window: while it is, an arriving message posts no
            // notification at all (ActiveConversationTracker suppresses it), so there is nothing this can erase. Once
            // the user has left, the notification is theirs to see and must survive.
            // Cancelling must go through the domain manager: the conversation is posted under a notification *tag*,
            // so an untagged cancel by id never matches it. This also rebuilds the group summary.
            val stillOnScreen = activeConversationTracker.activeContactKey.value == contact
            if (unreadCount == 0 && stillOnScreen) meshNotificationManager.cancelMessageNotification(contact)
        }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 300L
        private const val MIN_SEARCH_LENGTH = 2
        private const val DRAFT_PERSISTENCE_DELAY_MS = 300L
        private const val KEY_DRAFT_MESSAGE_PREFIX = "draftMessage:"

        /** Saved-state drafts are keyed per conversation; one shared entry would leak text between them. */
        private fun draftKey(contactKey: String) = KEY_DRAFT_MESSAGE_PREFIX + contactKey
    }
}
