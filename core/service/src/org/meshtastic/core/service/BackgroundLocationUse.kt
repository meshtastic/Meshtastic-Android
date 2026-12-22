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
package org.meshtastic.core.service

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.SignalSurveyRepository
import org.meshtastic.core.repository.UiPrefs

/** Whether the user has turned on something that reads the phone's location while the app is in the background. */
@Inject
class BackgroundLocationUse(
    private val nodeRepository: NodeRepository,
    private val uiPrefs: UiPrefs,
    private val signalSurveyRepository: SignalSurveyRepository,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val active: Flow<Boolean>
        get() {
            // The node is null while a radio's database loads, which is not the user turning sharing off.
            val sharing =
                nodeRepository.myNodeInfo
                    .filterNotNull()
                    .map { it.myNodeNum }
                    .distinctUntilChanged()
                    .flatMapLatest(uiPrefs::shouldProvideNodeLocation)
                    .onStart { emit(false) }
            return combine(sharing, signalSurveyRepository.recording) { shares, records -> shares || records }
                .distinctUntilChanged()
        }
}
