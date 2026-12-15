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
package org.meshtastic.feature.docs.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.di.toViewModelScope
import org.meshtastic.feature.docs.ai.AIDocAssistant
import org.meshtastic.feature.docs.ai.ChirpySessionHolder
import org.meshtastic.feature.docs.model.AIDocAssistantSessionState
import org.meshtastic.feature.docs.model.ModelReadiness

/**
 * Chirpy state for one docs pane. The conversation and its requests live in the app-scoped [ChirpySessionHolder], so
 * they outlive this ViewModel.
 */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
@Inject
class ChirpyViewModel(
    private val aiAssistant: AIDocAssistant,
    private val holder: ChirpySessionHolder,
    dispatchers: CoroutineDispatchers,
) : ViewModel(dispatchers.toViewModelScope()) {

    val modelReadiness: StateFlow<ModelReadiness> = aiAssistant.modelStatus

    private val _isSupported = MutableStateFlow(false)
    val isSupported: StateFlow<Boolean> = _isSupported

    val showSheet: Boolean
        get() = holder.showSheet

    val sessionState: AIDocAssistantSessionState
        get() = holder.sessionState

    init {
        viewModelScope.launch {
            val supported = aiAssistant.isSupported()
            _isSupported.update { it || supported }
        }
        // Any non-Unavailable state shows the FAB so the expressive FAB can communicate progress.
        viewModelScope.launch {
            modelReadiness.collect { readiness ->
                if (readiness !is ModelReadiness.Unavailable) _isSupported.value = true
            }
        }
    }

    fun toggleSheet() {
        holder.showSheet = !holder.showSheet
    }

    fun dismissSheet() {
        holder.showSheet = false
    }

    fun onDraftChange(draft: String) {
        holder.sessionState = holder.sessionState.copy(draftQuestion = draft)
    }

    fun introduce() = holder.introduce()

    fun submit(currentPageId: String?) = holder.submit(currentPageId)
}
