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
package org.meshtastic.core.repository.usecase

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import org.meshtastic.core.common.util.HomoglyphCharacterStringTransformer
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.Capabilities
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.HomoglyphPrefs
import org.meshtastic.core.repository.MessageQueue
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.TransparentModeController
import org.meshtastic.proto.Config
import kotlin.random.Random

/**
 * Use case for sending a message over the mesh network.
 *
 * This component orchestrates the process of:
 * 1. Resolving the destination and sender information.
 * 2. Handling implicit actions for direct messages (e.g., sharing contacts, favoriting).
 * 3. Applying message transformations (e.g., homoglyph encoding).
 * 4. Persisting the outgoing message in the local history.
 * 5. Enqueuing the message for durable delivery via the platform's message queue.
 *
 * Once a row is persisted it is durable and QUEUED, so scheduling is post-commit: a failed queue handoff leaves the row
 * queued for the queue's own recovery instead of reporting the send as failed.
 *
 * This implementation is platform-agnostic and relies on injected repositories and controllers.
 */
interface SendMessageUseCase {
    /**
     * Sends [text] to [contactKey]. A non-null [expectedSource] binds the send to the database generation the composer
     * owned when the user acted: the source is checked before side effects and again when the queued row is persisted,
     * so a switch during a suspension refuses the send instead of writing it into the replacement database. Null keeps
     * the existing unbound behavior for callers that carry no database-row identity.
     *
     * [clearDraftMatching] marks the send as a composer submission: the admitted queued save reads the stored draft of
     * [contactKey] in the same transaction and clears it when the token is still live and the stored text equals its
     * positively known [DraftClear.priorStoredDraft] or [DraftClear.text] after trimming surrounding whitespace, with
     * the SQL clear targeting the exact stored bytes it read. This retires the sent draft durably even when acceptance
     * settles after the composer moved to another database. An invalidated [DraftClear] clears nothing, so a newer edit
     * keeps its stored draft. The admitted save marks the token via [DraftClear.markSaveStarted] after its final
     * cancellation check, immediately before its noncancellable commit, and records [DraftClear.markSaveCommitted] once
     * that transaction commits, so a cancellation during the send's earlier suspensions stays distinguishable from a
     * possibly committed save and from a positively committed one. Only a caller that owns the conversation's draft
     * passes it — quick chat, resends, notification replies and unbound direct text leave it null and never clear a
     * draft.
     */
    suspend operator fun invoke(
        text: String,
        contactKey: String = "0${NodeAddress.ID_BROADCAST}",
        replyId: Int? = null,
        expectedSource: DatabaseSource? = null,
        clearDraftMatching: DraftClear? = null,
    ): SendMessageOutcome

    /**
     * Sends the stored message [uuid] again in place. The row keeps its uuid, timestamp, text and reply link and gets a
     * fresh packet id and a queued status, so it stays where it was in the conversation and delivery status updates on
     * it. A refused send leaves the row as it was; once the row is requeued it stays queued, and a failed queue handoff
     * leaves the durable row for the queue's recovery rather than reporting a failure. The requeue is admitted only
     * against [source], the token of the database that supplied the row: a null or superseded token is refused, since a
     * captured row must never resend a replacement row that reused its uuid.
     */
    suspend fun resend(uuid: Long, contactKey: String, source: DatabaseSource?): SendMessageOutcome
}

/** What [SendMessageUseCase] did with a message. */
sealed interface SendMessageOutcome {
    /** Saved to history and queued for delivery under mesh packet id [packetId]. */
    data class Queued(val packetId: Int) : SendMessageOutcome

    /**
     * Nothing was saved or sent: the conversation is retired (its channel is no longer on the radio) or the row is
     * gone.
     */
    data object Refused : SendMessageOutcome

    /**
     * Nothing was saved or sent: the connected node is in transparent mode and drops whatever a client sends to another
     * node, so the send is refused with that reason instead of failing later without one.
     */
    data object TransparentMode : SendMessageOutcome
}

@Suppress("TooGenericExceptionCaught")
class SendMessageUseCaseImpl(
    private val nodeRepository: NodeRepository,
    private val packetRepository: PacketRepository,
    private val radioController: RadioController,
    private val homoglyphEncodingPrefs: HomoglyphPrefs,
    private val messageQueue: MessageQueue,
    private val analytics: PlatformAnalytics,
    private val transparentMode: TransparentModeController,
) : SendMessageUseCase {

    /**
     * Executes the send message workflow.
     *
     * @param text The plain text message to send.
     * @param contactKey The identifier of the target contact or channel (e.g., "0!ffffffff" for broadcast).
     * @param replyId Optional ID of a message being replied to.
     * @param expectedSource Optional database token the send is admitted against; null leaves the send unbound.
     */
    @Suppress("NestedBlockDepth", "LongMethod", "CyclomaticComplexMethod")
    override suspend operator fun invoke(
        text: String,
        contactKey: String,
        replyId: Int?,
        expectedSource: DatabaseSource?,
        clearDraftMatching: DraftClear?,
    ): SendMessageOutcome {
        val parsedKey = ContactKey(contactKey)
        // Capture the radio session before validation so a switch after the source check cannot substitute the
        // replacement session's admin API for the one the validated send acted on.
        val radioSession = radioController.activeSession.value
        val channel = parsedKey.channelOrNull
        val sideEffectSource =
            expectedSource ?: if (radioSession != null) captureSideEffectSource(parsedKey, channel) else null
        val refused =
            refusalFor(parsedKey)
                ?: expectedSource?.takeIf { packetRepository.activeSource() != it }?.let { SendMessageOutcome.Refused }
        if (refused != null) {
            return refused
        }
        val dest = parsedKey.addressString

        val ourNode = nodeRepository.ourNodeInfo.value
        val fromId = ourNode?.user?.id ?: NodeAddress.ID_LOCAL

        sendDirectMessageSideEffects(channel, dest, ourNode, sideEffectSource, radioSession)

        // Apply homoglyph encoding
        val finalMessageText =
            if (homoglyphEncodingPrefs.homoglyphEncodingEnabled.value) {
                HomoglyphCharacterStringTransformer.optimizeUtf8StringWithHomoglyphs(text)
            } else {
                text
            }

        val packetId = Random.nextInt(1, Int.MAX_VALUE)

        val packet =
            DataPacket(dest, channel ?: 0, finalMessageText, replyId).apply {
                from = fromId
                id = packetId
                status = MessageStatus.QUEUED
            }

        return try {
            // A caller whose job already died — its last preflight resumed cancelled but returned anyway — refuses
            // here, before anything durable or observable happens: no marker, no row, no draft clear, no scheduling.
            // The repository's own durable entry repeats the refusal for callers that bypass this use case.
            currentCoroutineContext().ensureActive()
            // Write to the DB to immediately reflect the queued state on the UI. A composer-bound send re-admits its
            // captured source inside the write so a suspension before persistence cannot move it to a replacement.
            val saved =
                if (expectedSource == null) {
                    packetRepository.saveQueuedPacket(
                        myNodeNum = ourNode?.num ?: 0,
                        contactKey = contactKey,
                        packet = packet,
                        receivedTime = nowMillis,
                    )
                } else {
                    // Durable admission starts with this save: the save itself marks the token at its boundary —
                    // after its final cancellation check, immediately before its noncancellable commit — so a
                    // cancellation anywhere before that entry stays recognizably pre-save and the send's caller may
                    // re-arm the draft the token carries. Past that mark a cancellation is indistinguishable from a
                    // save that committed.
                    packetRepository.saveQueuedPacketAdmitted(
                        myNodeNum = ourNode?.num ?: 0,
                        contactKey = contactKey,
                        packet = packet,
                        receivedTime = nowMillis,
                        source = expectedSource,
                        clearDraftMatching = clearDraftMatching,
                    )
                }
            if (saved == null) {
                SendMessageOutcome.Refused
            } else {
                // Enqueue for durable transmission bound to the storage that accepted the row. Reported here rather
                // than at transmission: the queue worker can run long after the RUM session ended, and re-runs the
                // send on retry.
                scheduleQueued(saved) {
                    analytics.trackAction(
                        "message_send",
                        mapOf("num_bytes" to finalMessageText.length, "is_reply" to (replyId != null)),
                    )
                }
                SendMessageOutcome.Queued(packetId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (ex: Exception) {
            Logger.e(ex) { "Failed to enqueue message packet" }
            throw ex
        }
    }

    // Direct message side-effects: share the contact's public key (PKI) or favorite the node (legacy) before sending
    // the first message. PKI DMs use channel == PKC_CHANNEL_INDEX (8); legacy DMs have no channel prefix
    // (channel == null). Both formats target a specific node. The destination lookup is admitted only against the
    // captured source, and every radio or node update runs against the captured session, so a switch or replacement
    // drops the best-effort effect instead of touching the replacement radio, contact, or database.
    @Suppress("ReturnCount", "TooGenericExceptionCaught") // Best-effort side effects never fail the durable send.
    private suspend fun sendDirectMessageSideEffects(
        channel: Int?,
        dest: String,
        ourNode: Node?,
        source: DatabaseSource?,
        session: RadioSessionContext?,
    ) {
        val isDirectMessage = channel == null || channel == NodeAddress.PKC_CHANNEL_INDEX
        if (!isDirectMessage || source == null || session == null) return
        val fwVersion = ourNode?.metadata?.firmware_version
        val isClientBase = ourNode?.user?.role == Config.DeviceConfig.Role.CLIENT_BASE
        val capabilities = Capabilities(fwVersion)
        try {
            if (capabilities.canSendVerifiedContacts) {
                // Best-effort: inform firmware of the destination's public key for its NodeDB cache. The MeshPacket
                // itself carries the key directly, so the message can be encrypted regardless.
                val destNode = nodeRepository.getNodeForSource(dest, source) ?: return
                sendSharedContact(destNode, source, session)
                return
            }
            // Legacy favoriting only applies to old-style DMs without PKI
            if (channel != null || isClientBase) return
            val destNode = nodeRepository.getNodeForSource(dest, source) ?: return
            if (!destNode.isFavorite) {
                favoriteNode(destNode, source, session)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (ex: Exception) {
            Logger.w(ex) { "Direct message side effects skipped" }
        }
    }

    /** Captures the active source for a source-less direct message, or null when it cannot be read. */
    @Suppress("TooGenericExceptionCaught") // Side effects stay best-effort even when the active source cannot be read.
    private suspend fun captureSideEffectSource(key: ContactKey, channel: Int?): DatabaseSource? {
        if (key.isRetired || (channel != null && channel != NodeAddress.PKC_CHANNEL_INDEX)) return null
        return try {
            packetRepository.activeSource()
        } catch (e: CancellationException) {
            throw e
        } catch (ex: Exception) {
            Logger.w(ex) { "Unable to capture the database source for direct message side effects" }
            null
        }
    }

    /**
     * Why nothing can be sent to [key], or null when it can. A retired conversation's channel is no longer on the
     * radio: without the check its absent channel prefix would read as 0 and the message would go out on the primary.
     */
    private suspend fun refusalFor(key: ContactKey): SendMessageOutcome? = when {
        key.isRetired -> {
            Logger.w { "Refusing to send to a retired conversation" }
            SendMessageOutcome.Refused
        }

        transparentMode.active.first() -> SendMessageOutcome.TransparentMode

        else -> null
    }

    @Suppress("ReturnCount") // Refusals return before the committed enqueue path.
    override suspend fun resend(uuid: Long, contactKey: String, source: DatabaseSource?): SendMessageOutcome {
        val parsedKey = ContactKey(contactKey)
        // Capture the radio session before the commit so a switch after the row is queued cannot retarget its side
        // effects to the replacement session.
        val radioSession = radioController.activeSession.value
        refusalFor(parsedKey)?.let {
            return it
        }

        val packetId = Random.nextInt(1, Int.MAX_VALUE)
        // The repository commits the row QUEUED before this returns: null means nothing was persisted (missing row or
        // stale source token), so no side effect or queue work may run. Pre-commit failures propagate untouched.
        val origin = packetRepository.resendMessage(uuid, packetId, source) ?: return SendMessageOutcome.Refused

        // Side effects run only once the row is committed, so a missing message touches nothing. A switch during the
        // commit or these side effects drops only the best-effort effect; the committed row keeps its own owner token.
        sendDirectMessageSideEffects(
            parsedKey.channelOrNull,
            parsedKey.addressString,
            nodeRepository.ourNodeInfo.value,
            source,
            radioSession,
        )
        scheduleQueued(origin)
        return SendMessageOutcome.Queued(packetId)
    }

    /**
     * Hands the persisted row to the queue exactly once with its immutable id and owner token, then runs [onEnqueued].
     * The row is already durable and QUEUED, so a failure here never fails the send: the queue re-registers ownership
     * when it re-claims a restored row and the reconnect sweep re-dispatches every queued row, so no retry, reread, or
     * direct radio resend runs from here. Cancellation still propagates.
     */
    private suspend fun scheduleQueued(origin: PersistedQueuedPacket, onEnqueued: () -> Unit = {}) {
        try {
            messageQueue.enqueue(origin.id, origin.ownerToken)
            onEnqueued()
        } catch (e: CancellationException) {
            throw e
        } catch (ex: Exception) {
            Logger.w(ex) { "Queued packet ${origin.id.uuid} stays queued for recovery" }
        }
    }

    // Both side effects are best-effort: the message still goes out if the radio rejects or drops them. The bound
    // calls admit the radio command only on the captured session and update only the captured database source;
    // sendDirectMessageSideEffects keeps every failure non-fatal for the durable send, so no per-effect wrapping.
    private suspend fun favoriteNode(node: Node, source: DatabaseSource, session: RadioSessionContext) {
        val accepted = radioController.setFavoriteOn(session, source, node, favorite = true)
        if (!accepted) {
            Logger.w { "Favorite node ${node.num} was not applied to its radio session" }
        }
    }

    private suspend fun sendSharedContact(node: Node, source: DatabaseSource, session: RadioSessionContext) {
        val accepted = radioController.sendSharedContactOn(session, source, node)
        if (!accepted) {
            Logger.w { "Shared contact for node ${node.num} was not acknowledged by the radio" }
        }
    }
}
