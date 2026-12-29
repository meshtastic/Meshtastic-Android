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
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import org.meshtastic.core.model.util.isOtaStatusNotification
import org.meshtastic.core.repository.FirmwareUpdateAuthorization
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.ClientNotification
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.firmwareupdate.MeshLink

/** Builds a per-flash [MeshLink] over the app's radio connection. No flash may release another flash's link. */
@SingleIn(AppScope::class)
@Inject
class RadioMeshLink(
    private val radioController: RadioController,
    private val nodeRepository: NodeRepository,
    private val firmwareUpdateStatusRepository: FirmwareUpdateStatusRepository,
) {
    // The source is a StateFlow, which conflates equal values: clearing on subscription keeps a retry's identical
    // answer visible, and clearing a consumed OTA status keeps it from lingering as a notification.
    val notifications: Flow<ClientNotification> = flow {
        radioController.clearClientNotification()
        radioController.clientNotification.filterNotNull().collect {
            emit(it)
            if (it.isOtaStatusNotification()) radioController.clearClientNotification()
        }
    }

    // Sent without waiting for the radio's answer, as the app always has: a rebooting radio may never acknowledge, so
    // the firmware's notification decides. The status flag tells the app to route that notification to the update.
    suspend fun requestOta(
        event: AdminMessage.OTAEvent,
        authorization: FirmwareUpdateAuthorization? = null,
    ): AdminResult<Unit> {
        firmwareUpdateStatusRepository.beginOtaPreflight(authorization)
        val myNodeNum = nodeRepository.myNodeInfo.value?.myNodeNum ?: return AdminResult.Success(Unit)
        radioController.requestRebootOta(
            myNodeNum,
            event.reboot_ota_mode.value,
            event.ota_hash.takeIf { it.size > 0 }?.toByteArray(),
        )
        return AdminResult.Success(Unit)
    }

    // The controller owns the temporary deselection: it only releases the flash's armed target, keeps the unique
    // restore authorization for that release, and never pulls down another radio a stale release finds selected. A
    // stale release also leaves a newer flash's OTA status preflight active.
    suspend fun releaseForFlash(authorization: FirmwareUpdateAuthorization) {
        firmwareUpdateStatusRepository.finishOtaPreflight(authorization)
        radioController.releaseForFirmwareUpdate(authorization)
    }

    /** A [MeshLink] bound to the one flash [authorization] whose release it may perform. */
    fun forAuthorization(authorization: FirmwareUpdateAuthorization): MeshLink = object : MeshLink {
        override val notifications: Flow<ClientNotification>
            get() = this@RadioMeshLink.notifications

        override suspend fun requestOta(event: AdminMessage.OTAEvent): AdminResult<Unit> =
            this@RadioMeshLink.requestOta(event, authorization)

        override suspend fun release() = releaseForFlash(authorization)
    }
}
