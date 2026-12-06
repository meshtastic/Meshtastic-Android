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
package org.meshtastic.core.takserver.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketHandler
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.TakCertificateStore
import org.meshtastic.core.repository.TakPrefs
import org.meshtastic.core.repository.TakServerIntegration
import org.meshtastic.core.takserver.MeshToCotBroadcaster
import org.meshtastic.core.takserver.TAKMeshIntegration
import org.meshtastic.core.takserver.TAKServer
import org.meshtastic.core.takserver.TAKServerManager
import org.meshtastic.core.takserver.TAKServerManagerImpl
import org.meshtastic.core.takserver.TakCertificateProvider
import org.meshtastic.core.takserver.createTAKServer

@ContributesTo(AppScope::class)
@BindingContainer
object CoreTakServerBindings {
    @Provides
    @SingleIn(AppScope::class)
    fun provideTAKServer(dispatchers: CoroutineDispatchers, certificateStore: TakCertificateStore): TAKServer =
        createTAKServer(dispatchers = dispatchers, certificateStore = certificateStore)

    @Provides
    @SingleIn(AppScope::class)
    fun provideTakCertificateProvider(takServer: TAKServer): TakCertificateProvider = takServer.certificates

    @Provides
    @SingleIn(AppScope::class)
    fun provideTAKServerManager(takServer: TAKServer): TAKServerManager = TAKServerManagerImpl(takServer)

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshToCotBroadcaster(
        takServerManager: TAKServerManager,
        nodeRepository: NodeRepository,
        takPrefs: TakPrefs,
        dispatchers: CoroutineDispatchers,
    ): MeshToCotBroadcaster = MeshToCotBroadcaster(takServerManager, nodeRepository, takPrefs, dispatchers)

    // Exposed as the concrete TAKMeshIntegration (feature/settings' debug TakMeshTestCard needs members beyond
    // TakServerIntegration's minimal seam) and as TakServerIntegration (core:repository) so core:service never
    // depends on core:takserver.
    @Provides
    @SingleIn(AppScope::class)
    fun provideTAKMeshIntegration(
        takServerManager: TAKServerManager,
        packetHandler: PacketHandler,
        serviceRepository: ServiceRepository,
        nodeRepository: NodeRepository,
        meshToCotBroadcaster: MeshToCotBroadcaster,
        takPrefs: TakPrefs,
    ): TAKMeshIntegration = TAKMeshIntegration(
        takServerManager,
        packetHandler,
        serviceRepository,
        nodeRepository,
        meshToCotBroadcaster,
        takPrefs,
    )
}

@ContributesTo(AppScope::class)
@BindingContainer
interface CoreTakServerBinds {
    @Binds val TAKMeshIntegration.bindTakServerIntegration: TakServerIntegration
}
