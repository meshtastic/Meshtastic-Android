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
package org.meshtastic.core.takserver

import co.touchlab.kermit.Logger
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.TakCertificateStore
import java.net.BindException

private const val MARTI_PORT = 8443

actual fun createTAKServer(
    dispatchers: CoroutineDispatchers,
    certificateStore: TakCertificateStore,
    port: Int,
): TAKServer {
    val manager = TakCertificateManager(certificateStore)
    return TAKServerCoordinator(
        TAKServerJvm(dispatchers, manager, port),
        dispatchers,
        manager,
        JvmMartiTransport(manager),
    )
}

internal class JvmMartiTransport(private val manager: TakCertificateManager, private val port: Int = MARTI_PORT) :
    MartiTransport {
    @Volatile private var listener: MartiListener? = null
    internal val address
        get() = listener?.address

    override fun start(
        identity: TakCertificateManager.Loaded,
        enabled: () -> Boolean,
        unavailable: () -> Unit,
    ): AutoCloseable {
        val service = MartiListener(manager, identity, enabled = enabled, unavailable = unavailable)
        try {
            service.start(port)
            listener = service
            return AutoCloseable {
                service.close()
                listener = null
            }
        } catch (e: BindException) {
            Logger.e { "Cannot bind Marti HTTPS on 127.0.0.1:$port (port already in use)" }
            throw e
        } finally {
            if (listener !== service) service.close()
        }
    }
}
