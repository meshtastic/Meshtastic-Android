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
package org.meshtastic.feature.settings

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.model.DeviceLink
import org.meshtastic.core.repository.DeviceLinkRepository
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed

/** Backs the Settings "Device Links" directory: all imported msh.to links, sorted by short code. */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class DeviceLinkDirectoryViewModel(deviceLinkRepository: DeviceLinkRepository) : ViewModel() {
    val links: StateFlow<List<DeviceLink>> = deviceLinkRepository.observeAllLinks().stateInWhileSubscribed(emptyList())
}
