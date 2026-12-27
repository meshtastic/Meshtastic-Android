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
package org.meshtastic.core.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.ClientNotification.NotificationType
import org.meshtastic.sdk.KeyVerificationState
import org.meshtastic.sdk.KeyVerifier
import org.meshtastic.sdk.NodeId

/**
 * The key verification running on the connected radio, whichever side started it. [verifiers] carries each new radio's.
 *
 * [answersRequests] decides whether the app takes part in one another node starts. When it is off, those prompts are
 * left to the generic client notification.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KeyVerificationController(
    verifiers: Flow<KeyVerifier>,
    scope: CoroutineScope,
    private val answersRequests: Boolean = true,
) {
    private val verifier: StateFlow<KeyVerifier?> = verifiers.stateIn(scope, SharingStarted.Eagerly, null)

    // Eager: a collector that joined late would not know whose verification a result belongs to.
    val state: StateFlow<KeyVerificationState> =
        verifier
            .flatMapLatest { it?.state?.answeredHere() ?: flowOf(KeyVerificationState.Idle) }
            .stateIn(scope, SharingStarted.Eagerly, KeyVerificationState.Idle)

    /** Asks [nodeNum] to verify keys. False when no radio is ready. */
    fun start(nodeNum: Int): Boolean {
        val verifier = verifier.value ?: return false
        // One the peer started and the app does not show would make the verifier ignore this one.
        if (!answersRequests && state.value is KeyVerificationState.Idle && !verifier.state.value.isOver) {
            verifier.dismiss()
        }
        return verifier.start(NodeId(nodeNum))
    }

    fun submitNumber(step: KeyVerificationState.EnterNumber, number: Int) {
        verifier.value?.submitNumber(step, number)
    }

    fun confirm(step: KeyVerificationState.Compare, matches: Boolean) {
        verifier.value?.confirm(step, matches)
    }

    /** Cancels a verification that is still running, or clears its result. */
    fun close() {
        verifier.value?.dismiss()
    }

    /**
     * Whether [notification] belongs to a verification [state] follows, so nothing else should present it. Firmware the
     * verifier leaves alone puts the code only in the notification's text, so there it has to be shown.
     */
    fun presents(notification: ClientNotification): Boolean = verifier.value?.isSupported == true &&
        when {
            // Also sent for a verification tried on the radio's own screen, which the sheet does not follow.
            notification.type == NotificationType.KEY_VERIFICATION_LICENSED_UNAVAILABLE ->
                verifier.value?.state?.value != KeyVerificationState.Idle

            notification.key_verification_number_request != null -> true

            notification.key_verification_number_inform != null -> answersRequests

            else -> notification.key_verification_final?.let { answersRequests || it.isSender } == true
        }

    private fun Flow<KeyVerificationState>.answeredHere(): Flow<KeyVerificationState> = if (answersRequests) {
        this
    } else {
        // A later step does not say who started, so the peer's stays hidden until this side starts one.
        scan(false to (KeyVerificationState.Idle as KeyVerificationState)) { (hidden, _), step ->
            val theirs =
                when (step) {
                    is KeyVerificationState.ShowNumber -> true

                    is KeyVerificationState.Compare -> !step.isInitiator

                    is KeyVerificationState.Saving,
                    is KeyVerificationState.Finished,
                    -> hidden

                    else -> false
                }
            theirs to if (theirs) KeyVerificationState.Idle else step
        }
            .map { it.second }
    }
}

/** Each new session's verifier. The last one stays when a session ends, so its result can still be read and closed. */
fun RadioInterfaceService.keyVerifiers(): Flow<KeyVerifier> = activeSession.mapNotNull { session ->
    session?.let(::clientForSession)?.keyVerifier
}

/** True while neither side has anything left to do. */
val KeyVerificationState.isOver: Boolean
    get() = this is KeyVerificationState.Idle || this is KeyVerificationState.Finished
