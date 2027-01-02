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
package org.meshtastic.core.repository.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.HomoglyphPrefs
import org.meshtastic.core.repository.KeyVerificationController
import org.meshtastic.core.repository.MeshBeaconPrefs
import org.meshtastic.core.repository.MeshBeaconRepository
import org.meshtastic.core.repository.MessageQueue
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.NodeRestartTracker
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.TransparentModeController
import org.meshtastic.core.repository.keyVerifiers
import org.meshtastic.core.repository.usecase.SendMessageUseCase
import org.meshtastic.core.repository.usecase.SendMessageUseCaseImpl

@ContributesTo(AppScope::class)
@BindingContainer
object CoreRepositoryBindings {
    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshBeaconRepository(
        meshBeaconPrefs: MeshBeaconPrefs,
        applicationScope: ApplicationCoroutineScope,
    ): MeshBeaconRepository = MeshBeaconRepository(meshBeaconPrefs, applicationScope)

    @Provides
    @SingleIn(AppScope::class)
    fun provideFirmwareUpdateStatusRepository(): FirmwareUpdateStatusRepository = FirmwareUpdateStatusRepository()

    @Provides
    @SingleIn(AppScope::class)
    fun provideNodeRestartTracker(applicationScope: ApplicationCoroutineScope): NodeRestartTracker =
        NodeRestartTracker(applicationScope)

    @Provides
    @SingleIn(AppScope::class)
    fun provideSendMessageUseCase(
        nodeRepository: NodeRepository,
        packetRepository: PacketRepository,
        radioController: RadioController,
        homoglyphEncodingPrefs: HomoglyphPrefs,
        messageQueue: MessageQueue,
        analytics: PlatformAnalytics,
        transparentModeController: TransparentModeController,
    ): SendMessageUseCase = SendMessageUseCaseImpl(
        nodeRepository,
        packetRepository,
        radioController,
        homoglyphEncodingPrefs,
        messageQueue,
        analytics,
        transparentModeController,
    )

    @Provides
    @SingleIn(AppScope::class)
    fun provideTransparentModeController(
        radioConfigRepository: RadioConfigRepository,
        serviceRepository: ServiceRepository,
        radioController: RadioController,
        nodeManager: NodeManager,
        applicationScope: ApplicationCoroutineScope,
    ): TransparentModeController = TransparentModeController(
        radioConfigRepository,
        serviceRepository,
        radioController,
        nodeManager,
        applicationScope,
    )

    @Provides
    @SingleIn(AppScope::class)
    fun provideKeyVerificationController(
        radioInterfaceService: RadioInterfaceService,
        applicationScope: ApplicationCoroutineScope,
    ): KeyVerificationController = KeyVerificationController(radioInterfaceService.keyVerifiers(), applicationScope)
}
