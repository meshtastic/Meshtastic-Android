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
package org.meshtastic.desktop.tray

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.desktop_tray_status_battery
import org.meshtastic.core.resources.desktop_tray_status_unread
import org.meshtastic.desktop.di.DesktopAppAccessors
import org.meshtastic.sdk.ConnectionState

/** The tray's status: the connected radio's name, null while none is connected, its unread count and battery. */
internal data class TrayStatus(val radioName: String?, val unread: Int, val batteryLevel: Int?)

/**
 * The status row's parts in order, or empty while no radio is connected. The battery shows only as a percentage the
 * firmware measured: it reports 101 with no battery or while charging (DeviceTelemetry.cpp), and 0 reads as no reading,
 * as in `Node.batteryStr`.
 */
internal fun trayStatusParts(
    status: TrayStatus,
    unreadText: (Int) -> String,
    batteryText: (Int) -> String,
): List<String> {
    val name = status.radioName ?: return emptyList()
    return listOfNotNull(
        name,
        status.unread.takeIf { it > 0 }?.let(unreadText),
        status.batteryLevel?.takeIf { it in 1..MAX_MEASURED_BATTERY }?.let(batteryText),
    )
}

private const val MAX_MEASURED_BATTERY = 100

/** The tray's one-line status, such as "Base station · 3 unread · 87%", or null while no radio is connected. */
@Composable
internal fun rememberTrayStatusLine(accessors: DesktopAppAccessors): String? {
    val status by remember(accessors) { accessors.trayStatusSource.status() }.collectAsState(initial = null)
    val current = status ?: return null
    val unread = stringResource(Res.string.desktop_tray_status_unread, current.unread)
    val battery = stringResource(Res.string.desktop_tray_status_battery, current.batteryLevel ?: 0)
    val parts = trayStatusParts(current, unreadText = { unread }, batteryText = { battery })
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** Combines the connection, our node and the unread total into the tray's [TrayStatus]. */
@SingleIn(AppScope::class)
@Inject
class TrayStatusSource(
    private val nodeRepository: NodeRepository,
    private val packetRepository: PacketRepository,
    private val connectionStateProvider: ConnectionStateProvider,
) {
    internal fun status(): Flow<TrayStatus> = combine(
        connectionStateProvider.connectionState,
        nodeRepository.ourNodeInfo,
        packetRepository.getUnreadCountTotal(),
    ) { connection, ourNode, unread ->
        val connected = connection is ConnectionState.Connected && ourNode != null
        TrayStatus(
            radioName = ourNode?.user?.long_name?.takeIf { connected && it.isNotBlank() },
            unread = unread.coerceAtLeast(0),
            batteryLevel = ourNode?.batteryLevel?.takeIf { connected },
        )
    }
        .distinctUntilChanged()
}
