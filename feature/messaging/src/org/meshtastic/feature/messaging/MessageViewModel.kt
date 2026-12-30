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
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import org.meshtastic.sdk.ConnectionState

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

    /** Persisted draft for the conversation on screen. Null until [loadDraft] has read it back or an edit arrives. */
    val draftMessage: StateFlow<String?> = _draftMessage.asStateFlow()

    /**
     * Composer field state published for [contactKey] under [source]. [generation] advances whenever field ownership
     * changes — another database publication or conversation — so the screen can distinguish a handoff even when the
     * text is equal or the reset frame was conflated. [reset] is true only for the immediate ownership reset published
     * before a new generation is read: the field must clear old/prefilled text without that programmatic reset being
     * persisted as an edit. Non-reset states carry the owned content; the screen applies them only while the field has
     * no newer unsynced user text.
     */
    data class DraftRestore(
        val contactKey: String,
        val source: DatabaseSource?,
        val text: String,
        val generation: Long = 0L,
        val reset: Boolean = false,
        /** The navigation prefill still awaiting adoption for this load, or null once consumed or absent. */
        val prefill: String? = null,
    )

    /**
     * The composer ownership a screen observed at edit/action time: conversation, database token and reset generation.
     */
    data class DraftOwner(val contactKey: String, val source: DatabaseSource, val generation: Long)

    private val _draftRestore = MutableStateFlow<DraftRestore?>(null)
    val draftRestore: StateFlow<DraftRestore?> = _draftRestore.asStateFlow()

    private val sendErrorEvents = errorEventFlow()

    private var pendingDraftPersistence: Job? = null

    private val draftPersistenceMutex = Mutex()

    private var draftContactKey: String? = null

    /** The database token the composer's content is loaded or edited under — never re-resolved later. */
    private var draftSource: DatabaseSource? = null

    /** Advances whenever field ownership moves to another conversation or database generation. */
    private var draftGeneration = 0L

    /** Invalidates in-flight draft loads and saves when a newer edit, clear, or ownership handoff lands. */
    private var draftEditEpoch = 0L

    /** Advances on database source changes so a detached handoff write cannot cross into a replacement source. */
    private var draftSourceEpoch = 0L

    /**
     * The navigation-supplied prefill the screen handed to [loadDraft] and no accepted edit, clear, adoption or settled
     * send has consumed yet, scoped to the load that received it. It survives screen recreation — the screen's own
     * one-shot flags do not — so a recreation that races the stored draft cannot hand the still unconsumed prefill to
     * that draft. A handoff to another source or contact replaces it.
     */
    private data class PendingNavPrefill(val source: DatabaseSource, val contactKey: String, val text: String)

    private var pendingNavPrefill: PendingNavPrefill? = null

    /**
     * Unsaved composer text per database token and conversation, held only in memory. Entries belong to the exact
     * source object that accepted the edit, so switching to another database never reads them, returning to the same
     * source restores them, and a source-less SavedState entry can never resurrect across a swap. The two most recent
     * sources are retained; an older source's pending entries are dropped to keep retention bounded.
     */
    private val pendingDraftOverlays = mutableMapOf<DatabaseSource, MutableMap<String, String>>()
    private val pendingOverlaySourceOrder = mutableListOf<DatabaseSource>()

    /**
     * Per-source, per-contact revision of user draft edits. Initial ownership adoption and source handoffs do not
     * advance it; user edits and clears do, so an accepted send settles only the exact draft it reserved and leaves a
     * newer edit — including an edit back to the same text — untouched.
     */
    private val pendingDraftRevisions = mutableMapOf<DatabaseSource, MutableMap<String, Long>>()
    private var nextDraftRevision = 0L

    /**
     * Stable logical identity of one composer draft: the database source, conversation and user-edit revision. It is
     * independent of the screen's ownership generation and field revision, so it survives screen recreation and a
     * same-source database round trip while every newer edit advances the revision.
     */
    private data class DraftIdentity(val source: DatabaseSource, val contactKey: String, val revision: Long)

    /**
     * Composer send reservations currently in flight by logical draft identity. Distinct identities send concurrently;
     * a repeated action for an identity already in this map is rejected until its own reservation releases.
     */
    private val pendingSendReservations = mutableMapOf<DraftIdentity, Long>()
    private var nextPendingSendId = 0L

    /**
     * Reads the stored draft for [contactKey] once per conversation and database generation. A load that already ran
     * for the same conversation under the same published token returns without reading again, so returning to a
     * conversation inside one database never disturbs the composer or its unsent draft. [prefill] carries the
     * navigation-supplied initial text as unconsumed intent on the first load that runs for it; the same-owner early
     * return ignores repeats, so a recreated screen cannot resurrect a consumed prefill.
     *
     * A pending overlay recorded by this view model under the same source wins over the database because it can carry
     * keystrokes newer than the debounced write. Source-less [SavedStateHandle] overlays are only kept in sync for
     * compatibility; a fresh view model never trusts them, because it cannot prove which database instance they were
     * typed under, and a database handoff removes them so they cannot carry into the replacement.
     */
    fun loadDraft(contactKey: String, prefill: String? = null) {
        // The coroutine itself stays on the view-model dispatcher and only the database read hops to IO, so the
        // publish below is ordered against everything else the view model does rather than racing it.
        safeLaunch(tag = "loadDraft") {
            val source = packetRepository.currentMessageSource.first()
            startDraftLoad(contactKey, source, prefill)
        }
    }

    /** The prefill intent dies with its accepted composer state; any other owner keeps its own. */
    private fun consumeNavPrefill(source: DatabaseSource, contactKey: String) {
        val pending = pendingNavPrefill
        if (pending != null && pending.source == source && pending.contactKey == contactKey) {
            pendingNavPrefill = null
        }
    }

    private fun navPrefillFor(source: DatabaseSource, contactKey: String): String? =
        pendingNavPrefill?.takeIf { it.source == source && it.contactKey == contactKey }?.text

    /** The composer ownership currently installed, or null before any conversation has been loaded. */
    fun currentDraftOwner(): DraftOwner? {
        val contactKey = draftContactKey
        val source = draftSource
        if (contactKey == null || source == null) return null
        return DraftOwner(contactKey, source, draftGeneration)
    }

    private fun ownerAdmitted(owner: DraftOwner?, current: DraftOwner): Boolean =
        if (owner == null) current.generation == 0L else owner == current

    private fun draftRevisionFor(source: DatabaseSource, contactKey: String): Long =
        pendingDraftRevisions[source]?.get(contactKey) ?: 0L

    private fun advanceDraftRevision(source: DatabaseSource, contactKey: String) {
        pendingDraftRevisions.getOrPut(source) { mutableMapOf() }[contactKey] = ++nextDraftRevision
    }

    private fun pendingSendIdentity(
        expectedOwner: DraftOwner?,
        contactKey: String,
        replyId: Int?,
        replySource: DatabaseSource?,
    ): DraftIdentity? {
        val owner =
            expectedOwner?.takeIf {
                it.contactKey == contactKey && (replyId == null || replySource == it.source)
            } ?: return null
        val identity = DraftIdentity(owner.source, contactKey, draftRevisionFor(owner.source, contactKey))
        return identity.takeUnless { it in pendingSendReservations }
    }

    /**
     * Installs [contactKey] as the field's owner under [source], resetting ownership immediately when the owner changed
     * and then reading its draft unless a newer edit or ownership change disarms the read. Same-owner calls preserve
     * the unsent draft: the field state is already current for the screen to seed from.
     */
    private fun startDraftLoad(contactKey: String, source: DatabaseSource, prefill: String? = null) {
        if (draftContactKey == contactKey && draftSource == source) return
        val previousContact = draftContactKey
        val previousSource = draftSource
        val handoff = previousContact != null
        val sourceChanged = previousSource != null && previousSource != source

        if (!sourceChanged && previousContact != null && previousSource != null && previousContact != contactKey) {
            if (pendingDraftPersistence?.isActive == true) {
                pendingDraftOverlays[previousSource]?.get(previousContact)?.let { pendingText ->
                    persistDetachedDraft(previousContact, pendingText, previousSource)
                }
            }
        }
        pendingDraftPersistence?.cancel()
        pendingDraftPersistence = null
        draftEditEpoch += 1
        val loadEpoch = draftEditEpoch

        if (handoff) {
            if (sourceChanged) {
                draftSourceEpoch += 1
                clearSavedDraftOverlays()
            }
            draftGeneration += 1
        }
        draftContactKey = contactKey
        draftSource = source
        pendingNavPrefill = prefill?.takeIf { it.isNotEmpty() }?.let { PendingNavPrefill(source, contactKey, it) }
        _draftMessage.value = null
        if (handoff) {
            _draftRestore.value =
                DraftRestore(contactKey, source, text = "", generation = draftGeneration, reset = true)
        }

        safeLaunch(tag = "loadDraft") {
            val pendingOverlay = pendingDraftOverlays[source]?.get(contactKey)
            if (pendingOverlay == null) {
                // A source-less SavedState entry from another view model/process/source is never authoritative.
                savedStateHandle.remove<String>(draftKey(contactKey))
            }
            val loaded =
                pendingOverlay
                    ?: withContext(ioDispatcher) { packetRepository.getDraft(contactKey, source) }
                    // A null read names a load that lost its database mid-flight: nothing may publish for it.
                    ?: return@safeLaunch
            // A newer edit, clear, handoff, or load invalidates this completion; only the load that still owns the
            // field may publish, or one conversation's unsent text surfaces in another.
            if (draftEditEpoch == loadEpoch && draftContactKey == contactKey && draftSource == source) {
                _draftMessage.value = loaded
                _draftRestore.value =
                    DraftRestore(
                        contactKey,
                        source,
                        loaded,
                        generation = draftGeneration,
                        prefill = navPrefillFor(source, contactKey),
                    )
                if (pendingOverlay != null) {
                    recordPendingOverlay(source, contactKey, loaded)
                    writeSavedOverlay(contactKey, loaded)
                    schedulePersistDraft(contactKey, loaded, source, loadEpoch)
                }
            }
        }
    }

    /** Draft overlays carry no source token, so they cannot survive a database handoff into any conversation. */
    private fun clearSavedDraftOverlays() {
        savedStateHandle
            .keys()
            .filter { it.startsWith(KEY_DRAFT_MESSAGE_PREFIX) }
            .forEach { key -> savedStateHandle.remove<String>(key) }
    }

    private fun recordPendingOverlay(source: DatabaseSource, contactKey: String, text: String) {
        pendingDraftOverlays.getOrPut(source) { mutableMapOf() }[contactKey] = text
        pendingOverlaySourceOrder.remove(source)
        pendingOverlaySourceOrder.add(source)
        while (pendingOverlaySourceOrder.size > PENDING_DRAFT_SOURCE_LIMIT) {
            val evicted = pendingOverlaySourceOrder.removeAt(0)
            pendingDraftOverlays.remove(evicted)
            pendingDraftRevisions.remove(evicted)
        }
    }

    private fun writeSavedOverlay(contactKey: String, text: String) {
        savedStateHandle[draftKey(contactKey)] = text
    }

    private fun schedulePersistDraft(contactKey: String, text: String, source: DatabaseSource, editEpoch: Long) {
        pendingDraftPersistence?.cancel()
        pendingDraftPersistence =
            safeLaunch(tag = "persistDraft") {
                delay(DRAFT_PERSISTENCE_DELAY_MS)
                persistDraft(contactKey, text, source, editEpoch)
            }
    }

    /**
     * Persists a captured draft for a source/contact that no longer owns the composer, such as an outgoing contact
     * during a same-source handoff or an accepted send settled after navigating away. The overlay is re-checked under
     * the persistence mutex so a newer edit or accepted clear wins, and the source epoch drops writes whose database
     * was replaced while they waited.
     */
    private fun persistDetachedDraft(contactKey: String, text: String, source: DatabaseSource) {
        val sourceEpoch = draftSourceEpoch
        safeLaunch(tag = "persistDetachedDraft") {
            draftPersistenceMutex.withLock {
                if (draftSourceEpoch != sourceEpoch) return@withLock
                if (pendingDraftOverlays[source]?.get(contactKey) != text) return@withLock
                withContext(NonCancellable + ioDispatcher) {
                    packetRepository.setDraft(contactKey, text, source)
                }
            }
        }
    }

    private suspend fun persistDraft(contactKey: String, text: String, source: DatabaseSource, editEpoch: Long) {
        draftPersistenceMutex.withLock {
            if (draftEditEpoch != editEpoch || draftContactKey != contactKey || draftSource != source) {
                return@withLock
            }
            if (pendingDraftOverlays[source]?.get(contactKey) != text) return@withLock
            if (savedStateHandle.get<String>(draftKey(contactKey)) != text) return@withLock
            // The repository admits this only while the captured database is still the one the write reaches, so a
            // flush that straddles a handoff persists nothing into the replacement.
            withContext(ioDispatcher) { packetRepository.setDraft(contactKey, text, source) }
        }
    }

    /**
     * Updates the in-memory draft immediately; the durable database write is debounced by [DRAFT_PERSISTENCE_DELAY_MS],
     * so rapid edits cancel the prior pending flush and only the trailing value persists. The per-conversation
     * SavedState overlay is recorded on acceptance so a conversation switch during the debounce keeps the outgoing
     * text, and a source handoff removes those source-less overlays (the source-scoped in-memory overlay retains the
     * pending text for a return to that exact database). On process death within that window the last
     * ≤[DRAFT_PERSISTENCE_DELAY_MS] of typing is not durably saved — a conscious trade-off to avoid per-keystroke jank.
     *
     * Edits are accepted once a conversation owns the composer, including while its stored draft is still being read,
     * and disarm that read: a keystroke typed while the database read is in flight always survives. Only an edit with
     * no owner yet (the composer's initial value before [loadDraft]) is ignored, so it cannot erase a stored draft.
     */
    fun setDraftMessage(text: String) {
        val contactKey = draftContactKey ?: return
        val source = draftSource ?: return
        acceptDraftEdit(contactKey, source, text)
    }

    /**
     * Accepts an edit only while [owner] is still the composer ownership, so a delayed snapshot from a superseded
     * source or conversation cannot be attributed to the replacement. A null [owner] names the pre-first-restore
     * generation-0 composer only; a handoff advances the generation and rejects it.
     */
    fun setDraftMessage(text: String, owner: DraftOwner?): Boolean {
        val current = currentDraftOwner() ?: return false
        return if (ownerAdmitted(owner, current)) acceptDraftEdit(current.contactKey, current.source, text) else false
    }

    /**
     * Records composer text adopted while an initial same-source restore completes without counting it as a user edit,
     * so a pending accepted send can still clear the unchanged submitted text.
     */
    internal fun adoptDraftMessage(text: String, owner: DraftOwner?): Boolean {
        val current = currentDraftOwner() ?: return false
        return if (ownerAdmitted(owner, current)) {
            acceptDraftEdit(current.contactKey, current.source, text, userEdit = false)
            true
        } else {
            false
        }
    }

    private fun acceptDraftEdit(
        contactKey: String,
        source: DatabaseSource,
        text: String,
        userEdit: Boolean = true,
    ): Boolean {
        draftEditEpoch += 1
        val editEpoch = draftEditEpoch
        if (userEdit) advanceDraftRevision(source, contactKey)
        consumeNavPrefill(source, contactKey)
        _draftMessage.value = text
        // Contact and token are captured here, while the keystroke is attributed — not after the debounce, when the
        // active database may already have moved on.
        _draftRestore.value = DraftRestore(contactKey, source, text, generation = draftGeneration)
        recordPendingOverlay(source, contactKey, text)
        writeSavedOverlay(contactKey, text)
        schedulePersistDraft(contactKey, text, source, editEpoch)
        return true
    }

    fun clearDraftMessage() {
        val contactKey = draftContactKey
        val source = draftSource
        if (contactKey == null || source == null) {
            _draftMessage.value = ""
            pendingDraftPersistence?.cancel()
            pendingDraftPersistence = null
            return
        }
        clearDraftForOwner(contactKey, source)
    }

    /** Clears the draft only while [owner] is still the composer ownership; null is the generation-0 composer only. */
    fun clearDraftMessage(owner: DraftOwner?): Boolean {
        val current = currentDraftOwner() ?: return false
        return if (ownerAdmitted(owner, current)) {
            clearDraftForOwner(current.contactKey, current.source)
            true
        } else {
            false
        }
    }

    private fun clearDraftForOwner(contactKey: String, source: DatabaseSource) {
        advanceDraftRevision(source, contactKey)
        consumeNavPrefill(source, contactKey)
        _draftMessage.value = ""
        pendingDraftPersistence?.cancel()
        pendingDraftPersistence = null
        draftEditEpoch += 1
        val editEpoch = draftEditEpoch
        _draftRestore.value = DraftRestore(contactKey, source, "", generation = draftGeneration)
        recordPendingOverlay(source, contactKey, "")
        writeSavedOverlay(contactKey, "")
        pendingDraftPersistence =
            safeLaunch(tag = "clearDraft") {
                draftPersistenceMutex.withLock {
                    if (draftEditEpoch != editEpoch || draftContactKey != contactKey || draftSource != source) {
                        return@withLock
                    }
                    if (pendingDraftOverlays[source]?.get(contactKey) != "") return@withLock
                    if (savedStateHandle.get<String>(draftKey(contactKey)) != "") return@withLock
                    withContext(ioDispatcher) { packetRepository.setDraft(contactKey, "", source) }
                }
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
                // The pending draft flush, SavedState overlay, and composer content belong to the superseded database:
                // reset field ownership immediately under the published token and reload the same conversation. The
                // screen clears the old content on the reset and applies the new draft only if no user edit interferes.
                val contactKey = draftContactKey
                if (contactKey != null && draftSource != published) {
                    startDraftLoad(contactKey, published)
                }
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

    /**
     * Sends a direct quick chat action as a plain message with no reply parent. The composer draft, its pending
     * submission and the screen's reply target are untouched, so a user's draft equal to the quick text survives even
     * an accepted send. The action is admitted only while the composer owns [contactKey], the radio is connected and
     * [owner] still matches the view model's ownership; the captured source is checked before launch and carried into
     * the send so a database switch before or during admission refuses instead of writing into the replacement. A
     * failure or refusal changes no draft state, leaving the composer unchanged for retry.
     */
    fun sendQuickChatMessage(str: String, contactKey: String, owner: DraftOwner?): Boolean {
        val expectedOwner =
            currentDraftOwner()?.takeIf { current ->
                ownerAdmitted(owner, current) &&
                    current.contactKey == contactKey &&
                    connectionState.value is ConnectionState.Connected
            } ?: return false
        val expectedSource = expectedOwner.source
        safeLaunch(errorEvents = sendErrorEvents, tag = "sendQuickChat") {
            if (packetRepository.activeSource() != expectedSource) return@safeLaunch
            val outcome = sendMessageUseCase.invoke(str, contactKey, replyId = null, expectedSource = expectedSource)
            reportTransparentMode(outcome)
        }
        return true
    }

    /**
     * Sends a composer message using the ownership observed when the user acted. Returns false before any side effect
     * when [owner] no longer matches the view model's composer ownership or a reply target belongs to another source. A
     * null [owner] names the pre-first-restore generation-0 composer; a handoff rejects it. Once the synchronous
     * ownership check passes, the send is bound to the captured database source through its suspensions and
     * persistence, and [onAccepted] runs on the main dispatcher only after the queued row was admitted. The submission
     * is reserved synchronously under the stable logical draft identity — source, conversation and the view model's
     * draft edit revision — so a repeated Send or Enter action for the same draft is rejected while one is pending,
     * including after screen recreation or a same-source round trip, while another identity can send concurrently. The
     * reservation releases on acceptance, refusal, failure or cancellation, and only removes its own entry.
     */
    fun sendMessage(
        str: String,
        contactKey: String,
        replyId: Int?,
        owner: DraftOwner?,
        replySource: DatabaseSource? = null,
        onAccepted: (() -> Unit)? = null,
    ): Boolean {
        val expectedOwner = currentDraftOwner()?.takeIf { current -> ownerAdmitted(owner, current) }
        val identity = pendingSendIdentity(expectedOwner, contactKey, replyId, replySource) ?: return false
        val reservationId = ++nextPendingSendId
        pendingSendReservations[identity] = reservationId
        val expectedSource = identity.source
        safeLaunch(errorEvents = sendErrorEvents, tag = "sendMessage") {
            try {
                if (packetRepository.activeSource() != expectedSource) return@safeLaunch
                val outcome = sendMessageUseCase.invoke(str, contactKey, replyId, expectedSource)
                if (outcome is SendMessageOutcome.Queued) {
                    settleAcceptedDraft(identity, str)
                    onAccepted?.invoke()
                }
                reportTransparentMode(outcome)
            } finally {
                if (pendingSendReservations[identity] == reservationId) {
                    pendingSendReservations.remove(identity)
                }
            }
        }
        return true
    }

    private fun settleAcceptedDraft(reservation: DraftIdentity, acceptedText: String) {
        val source = reservation.source
        val contact = reservation.contactKey
        if (draftRevisionFor(source, contact) != reservation.revision) return
        if (draftContactKey == contact && draftSource == source) {
            settleVisibleAcceptedDraft(source, contact, acceptedText)
        } else {
            clearAcceptedOverlay(source, contact, acceptedText)
        }
    }

    private fun settleVisibleAcceptedDraft(source: DatabaseSource, contactKey: String, acceptedText: String) {
        val overlay = pendingDraftOverlays[source]?.get(contactKey)
        val materialized =
            _draftMessage.value
                ?: _draftRestore.value?.takeIf { !it.reset && it.contactKey == contactKey && it.source == source }?.text
        val normalizedAccepted = acceptedText.trim()
        if (materialized != null && materialized.trim() != normalizedAccepted) return
        if (overlay != null && overlay.trim() != normalizedAccepted) return
        clearDraftForOwner(contactKey, source)
    }

    private fun clearAcceptedOverlay(source: DatabaseSource, contactKey: String, acceptedText: String) {
        val retained = pendingDraftOverlays[source]?.get(contactKey)
        if (retained != null && retained.trim() != acceptedText.trim()) return
        consumeNavPrefill(source, contactKey)
        recordPendingOverlay(source, contactKey, "")
        advanceDraftRevision(source, contactKey)
        if (draftSource == source) {
            persistDetachedDraft(contactKey, "", source)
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
        private const val PENDING_DRAFT_SOURCE_LIMIT = 2
        private const val KEY_DRAFT_MESSAGE_PREFIX = "draftMessage:"

        /** Saved-state drafts are keyed per conversation; one shared entry would leak text between them. */
        private fun draftKey(contactKey: String) = KEY_DRAFT_MESSAGE_PREFIX + contactKey
    }
}
