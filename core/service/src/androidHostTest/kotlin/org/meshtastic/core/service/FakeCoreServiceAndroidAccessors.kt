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

import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.LiveUpdatePrefs
import org.meshtastic.core.repository.MeshConnectionManager
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.MeshPrefs
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioLinks
import org.meshtastic.core.repository.usecase.SendMessageUseCase
import org.meshtastic.core.service.di.CoreServiceAndroidAccessors

/** Serves only what a test provides; reading anything else fails loudly. */
class FakeCoreServiceAndroidAccessors(
    private val providedMeshPrefs: MeshPrefs? = null,
    private val providedDispatchers: CoroutineDispatchers? = null,
    private val providedNotifications: MeshNotificationManager? = null,
    private val providedSendMessageUseCase: SendMessageUseCase? = null,
    private val providedPacketRepository: PacketRepository? = null,
    private val providedRadioController: RadioController? = null,
    private val providedLiveUpdatePrefs: LiveUpdatePrefs? = null,
) : CoreServiceAndroidAccessors {
    override val meshPrefs: MeshPrefs
        get() = providedMeshPrefs ?: error("meshPrefs not provided")

    override val coroutineDispatchers: CoroutineDispatchers
        get() = providedDispatchers ?: error("coroutineDispatchers not provided")

    override val meshNotificationManager: MeshNotificationManager
        get() = providedNotifications ?: error("meshNotificationManager not provided")

    override val sendMessageUseCase: SendMessageUseCase
        get() = providedSendMessageUseCase ?: error("sendMessageUseCase not provided")

    override val packetRepository: PacketRepository
        get() = providedPacketRepository ?: error("packetRepository not provided")

    override val radioController: RadioController
        get() = providedRadioController ?: error("radioController not provided")

    override val liveUpdatePrefs: LiveUpdatePrefs
        get() = providedLiveUpdatePrefs ?: error("liveUpdatePrefs not provided")

    override val quickSettingsTileController: QuickSettingsTileController
        get() = error("quickSettingsTileController not provided")

    override val radioInterfaceService: RadioInterfaceService
        get() = error("radioInterfaceService not provided")

    override val radioLinks: RadioLinks
        get() = error("radioLinks not provided")

    override val meshConnectionManager: MeshConnectionManager
        get() = error("meshConnectionManager not provided")

    override val meshServiceOrchestrator: MeshServiceOrchestrator
        get() = error("meshServiceOrchestrator not provided")

    override val conversationShortcutPublisher: ConversationShortcutPublisher
        get() = error("conversationShortcutPublisher not provided")

    override val radioOperationLock: RadioOperationLock
        get() = error("radioOperationLock not provided")
}
