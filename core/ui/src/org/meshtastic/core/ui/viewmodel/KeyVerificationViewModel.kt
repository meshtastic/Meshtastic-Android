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
package org.meshtastic.core.ui.viewmodel

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.repository.KeyVerificationController
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.sdk.KeyVerificationPeer
import org.meshtastic.sdk.KeyVerificationState

/**
 * The verification as the sheet shows it.
 *
 * @property peerName the name this app has for the peer or, before the radio says which node it is, the name the peer
 *   gives itself.
 * @property peerId the peer's node ID, or null while only [peerName]'s word is known.
 */
data class KeyVerificationUiState(
    val step: KeyVerificationState = KeyVerificationState.Idle,
    val peerName: String? = null,
    val peerId: String? = null,
)

@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class KeyVerificationViewModel(private val controller: KeyVerificationController, nodeRepository: NodeRepository) :
    ViewModel() {

    val state: StateFlow<KeyVerificationUiState> =
        combine(controller.state, nodeRepository.nodeDBbyNum, ::uiStateFor)
            .stateInWhileSubscribed(initialValue = KeyVerificationUiState())

    fun submitNumber(step: KeyVerificationState.EnterNumber, number: Int) = controller.submitNumber(step, number)

    fun confirm(step: KeyVerificationState.Compare, matches: Boolean) = controller.confirm(step, matches)

    fun retry(peer: KeyVerificationPeer) {
        peer.node?.let { controller.start(it.raw) }
    }

    fun close() = controller.close()
}

/** What firmware sends for a node whose name the radio does not have. */
private const val NO_NAME = "Unknown"

internal fun uiStateFor(step: KeyVerificationState, nodes: Map<Int, Node>): KeyVerificationUiState {
    val peer = (step as? KeyVerificationState.WithPeer)?.peer ?: return KeyVerificationUiState(step)
    return KeyVerificationUiState(
        step = step,
        peerName =
        peer.node?.let { nodes[it.raw]?.effectiveLongName }
            ?: peer.reportedName?.takeIf { it.isNotBlank() && it != NO_NAME },
        peerId = peer.node?.toString(),
    )
}
