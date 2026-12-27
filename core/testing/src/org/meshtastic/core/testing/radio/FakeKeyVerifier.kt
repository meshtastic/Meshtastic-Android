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
package org.meshtastic.core.testing.radio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.meshtastic.core.repository.KeyVerificationController
import org.meshtastic.sdk.KeyVerificationState
import org.meshtastic.sdk.KeyVerifier
import org.meshtastic.sdk.NodeId

/** Holds whatever [state] a test sets and records the calls. [ready] is what every call answers. */
class FakeKeyVerifier(var ready: Boolean = true, override val isSupported: Boolean = true) : KeyVerifier {
    override val state = MutableStateFlow<KeyVerificationState>(KeyVerificationState.Idle)
    val started = mutableListOf<NodeId>()

    override fun start(peer: NodeId): Boolean {
        started += peer
        return ready
    }

    override fun submitNumber(step: KeyVerificationState.EnterNumber, number: Int): Boolean = ready

    override fun confirm(step: KeyVerificationState.Compare, matches: Boolean): Boolean = ready

    override fun dismiss(): Boolean {
        state.value = KeyVerificationState.Idle
        return ready
    }
}

fun keyVerificationControllerFor(verifier: KeyVerifier = FakeKeyVerifier(), answersRequests: Boolean = true) =
    KeyVerificationController(flowOf(verifier), CoroutineScope(Dispatchers.Unconfined), answersRequests)
