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

package org.meshtastic.feature.messaging.image

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.meshtastic.core.model.Capabilities
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed

/**
 * What a conversation shows of the image composer: whether it is offered, which takes firmware and a build that can
 * both send an image, and whether it holds a draft.
 */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class ImageComposeGateViewModel(
    nodeRepository: NodeRepository,
    sender: PacketMediaSender,
    private val radioPrefs: RadioPrefs,
    private val drafts: ImageDraftStore = NoImageDrafts(),
) : ViewModel() {
    val canSendImages =
        nodeRepository.ourNodeInfo
            .map { sender.isAvailable && Capabilities(it?.metadata?.firmware_version).canSendImages }
            .stateInWhileSubscribed(initialValue = false)

    fun hasImageDraft(contactKey: String): Flow<Boolean> = drafts.observeDraft(radioPrefs, contactKey)
}
