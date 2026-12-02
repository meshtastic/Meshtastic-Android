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
package org.meshtastic.core.ui.qr

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.core.ui.util.importChannelSet
import org.meshtastic.core.ui.viewmodel.safeLaunch
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.proto.ChannelSet

internal const val DEFAULT_MAX_CHANNELS = 8

@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class ScannedQrCodeViewModel(
    private val radioConfigRepository: RadioConfigRepository,
    private val radioController: RadioController,
    private val snackbarManager: SnackbarManager,
) : ViewModel() {

    val channels =
        radioConfigRepository.channelSetFlow.stateInWhileSubscribed(initialValue = ChannelSet.Builder().build())

    /**
     * Set the radio config (also updates our saved copy in preferences). The dialog has closed by now, so a failure is
     * reported with a snackbar that offers to retry the same import.
     */
    fun setChannels(channelSet: ChannelSet) {
        safeLaunch(tag = "setChannels") {
            snackbarManager.reportingChannelUpdateFailure(retry = { setChannels(channelSet) }) {
                importChannelSet(channelSet, radioController, radioConfigRepository)
            }
        }
    }
}
