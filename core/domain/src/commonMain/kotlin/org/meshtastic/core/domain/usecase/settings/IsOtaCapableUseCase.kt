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
package org.meshtastic.core.domain.usecase.settings

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.meshtastic.core.repository.DeviceHardwareRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.core.repository.isBle
import org.meshtastic.core.repository.isSerial
import org.meshtastic.core.repository.isTcp
import org.meshtastic.proto.HardwareModel
import org.meshtastic.sdk.ConnectionState

/** Use case to determine if the currently connected device is capable of over-the-air (OTA) updates. */
interface IsOtaCapableUseCase {
    operator fun invoke(): Flow<Boolean>
}

@OptIn(ExperimentalCoroutinesApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class IsOtaCapableUseCaseImpl(
    private val nodeRepository: NodeRepository,
    private val radioController: RadioController,
    private val radioPrefs: RadioPrefs,
    private val deviceHardwareRepository: DeviceHardwareRepository,
) : IsOtaCapableUseCase {
    override operator fun invoke(): Flow<Boolean> =
        combine(nodeRepository.ourNodeInfo, radioController.connectionState) { node, connectionState ->
            node to connectionState
        }
            .flatMapLatest { (node, connectionState) ->
                if (node == null || connectionState != ConnectionState.Connected) {
                    flowOf(false)
                } else if (radioPrefs.isBle() || radioPrefs.isSerial() || radioPrefs.isTcp()) {
                    val hwModel = node.user.hw_model
                    deviceHardwareRepository.observeDeviceHardware(hwModel.value).map { hw ->
                        hw?.let {
                            it.isEsp32Arc ||
                                it.architecture.contains("nrf", ignoreCase = true) ||
                                it.requiresDfu == true
                        } ?: (hwModel != HardwareModel.UNSET)
                    }
                } else {
                    flowOf(false)
                }
            }
}
