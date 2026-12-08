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
package org.meshtastic.feature.firmware

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import org.meshtastic.core.model.util.isOtaStatusNotification
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.feature.firmware.ota.MeshLink
import org.meshtastic.proto.ClientNotification

/** [MeshLink] over the app's radio connection. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class RadioMeshLink(
    private val radioController: RadioController,
    private val nodeRepository: NodeRepository,
    private val firmwareUpdateStatusRepository: FirmwareUpdateStatusRepository,
) : MeshLink {
    // The source is a StateFlow, which conflates equal values: clearing on subscription keeps a retry's identical
    // answer visible, and clearing a consumed OTA status keeps it from lingering as a notification.
    override val notifications: Flow<ClientNotification> = flow {
        radioController.clearClientNotification()
        radioController.clientNotification.filterNotNull().collect {
            emit(it)
            if (it.isOtaStatusNotification()) radioController.clearClientNotification()
        }
    }

    override suspend fun requestOtaReboot(mode: Int, hash: ByteArray?) {
        val myNodeNum = nodeRepository.myNodeInfo.value?.myNodeNum ?: return
        radioController.requestRebootOta(myNodeNum, mode, hash)
    }

    override suspend fun <T> withOtaPreflight(block: suspend () -> T): T {
        firmwareUpdateStatusRepository.beginOtaPreflight()
        try {
            return block()
        } finally {
            firmwareUpdateStatusRepository.finishOtaPreflight()
        }
    }

    // "n" is the no-op interface: the service disconnects and does not reconnect.
    override suspend fun release() = radioController.setDeviceAddress("n")
}
