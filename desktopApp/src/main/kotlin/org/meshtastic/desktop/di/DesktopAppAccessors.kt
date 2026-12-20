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
package org.meshtastic.desktop.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import io.ktor.client.HttpClient
import org.meshtastic.core.common.BuildConfigProvider
import org.meshtastic.core.common.state.LaunchOptions
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.usecase.SendMessageUseCase
import org.meshtastic.core.service.UnreadBadgeSync
import org.meshtastic.desktop.DesktopNotificationManager
import org.meshtastic.desktop.data.DesktopPreferencesDataSource
import org.meshtastic.desktop.notification.NativeNotificationSender
import org.meshtastic.desktop.tray.TrayStatusSource
import org.meshtastic.desktop.windows.DesktopBoardsFeed
import org.meshtastic.desktop.windows.DesktopWindowStore
import org.meshtastic.feature.docs.translation.DocTranslationService
import org.meshtastic.feature.messaging.translation.MessageTranslationService

/** Graph entry points for the Desktop entry point, its composables and the debug MCP server. */
@ContributesTo(AppScope::class)
interface DesktopAppAccessors {
    val launchOptions: LaunchOptions
    val unreadBadgeSync: UnreadBadgeSync
    val nativeNotificationSender: NativeNotificationSender
    val desktopNotificationManager: DesktopNotificationManager
    val desktopPreferencesDataSource: DesktopPreferencesDataSource
    val buildConfigProvider: BuildConfigProvider
    val httpClient: HttpClient
    val serviceRepository: ServiceRepository
    val radioController: RadioController
    val radioInterfaceService: RadioInterfaceService
    val nodeRepository: NodeRepository
    val packetRepository: PacketRepository
    val sendMessageUseCase: SendMessageUseCase
    val meshLogRepository: MeshLogRepository
    val radioConfigRepository: RadioConfigRepository
    val messageTranslationService: MessageTranslationService
    val docTranslationService: DocTranslationService
    val desktopWindowStore: DesktopWindowStore
    val desktopBoardsFeed: DesktopBoardsFeed
    val trayStatusSource: TrayStatusSource
}
