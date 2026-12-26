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
package org.meshtastic.core.service.di

import androidx.lifecycle.Lifecycle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Named
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.LiveUpdatePrefs
import org.meshtastic.core.repository.MeshConnectionManager
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.MeshPrefs
import org.meshtastic.core.repository.MessageSendRateLimiter
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioLinks
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.UiPrefs
import org.meshtastic.core.repository.usecase.SendMessageUseCase
import org.meshtastic.core.service.BackgroundLocationUse
import org.meshtastic.core.service.ConversationShortcutPublisher
import org.meshtastic.core.service.MeshServiceOrchestrator
import org.meshtastic.core.service.QuickSettingsTileController

/** Dependencies read by the Android framework components (services and receivers) that the system constructs. */
@ContributesTo(AppScope::class)
interface CoreServiceAndroidAccessors {
    val meshPrefs: MeshPrefs
    val coroutineDispatchers: CoroutineDispatchers
    val meshNotificationManager: MeshNotificationManager
    val sendMessageUseCase: SendMessageUseCase
    val packetRepository: PacketRepository
    val radioController: RadioController
    val liveUpdatePrefs: LiveUpdatePrefs
    val quickSettingsTileController: QuickSettingsTileController
    val radioInterfaceService: RadioInterfaceService
    val radioLinks: RadioLinks
    val meshConnectionManager: MeshConnectionManager
    val meshServiceOrchestrator: MeshServiceOrchestrator
    val conversationShortcutPublisher: ConversationShortcutPublisher
    val radioOperationLock: RadioOperationLock
    val backgroundLocationUse: BackgroundLocationUse

    @Named(PROCESS_LIFECYCLE)
    val processLifecycle: Lifecycle
    val uiPrefs: UiPrefs
    val serviceRepository: ServiceRepository
    val nodeRepository: NodeRepository
    val messageSendRateLimiter: MessageSendRateLimiter
    val applicationCoroutineScope: ApplicationCoroutineScope
}
