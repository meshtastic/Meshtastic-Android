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

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.meshtastic.core.model.MqttConnectionState
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** How long a connect or reconnect keeps the CPU up, so it is not left to a suspended timer. */
internal val MQTT_PROXY_RECONNECT_GRACE = 2.minutes

/** How long a connection lasts before losing it earns a new [MQTT_PROXY_RECONNECT_GRACE]. */
internal val MQTT_PROXY_SETTLED_AFTER = 1.minutes

private enum class ProxyPhase {
    Stopped,
    Connecting,
    Connected,
}

/**
 * Drives the MQTT proxy's wake lock from its connection state: held while the broker connection is up, held for
 * [MQTT_PROXY_RECONNECT_GRACE] while connecting or reconnecting, and not held once the proxy stops.
 *
 * A connection shorter than [MQTT_PROXY_SETTLED_AFTER] does not renew the grace, so neither a phone with no network nor
 * a broker that accepts and then drops every connection keeps the CPU up between attempts.
 */
internal suspend fun Flow<MqttConnectionState>.driveProxyWakeLock(
    timeSource: TimeSource = TimeSource.Monotonic,
    start: () -> Unit,
    stop: () -> Unit,
) {
    var graceEnds: TimeMark? = null
    map { it.proxyPhase() }
        .distinctUntilChanged()
        .collectLatest { phase ->
            when (phase) {
                ProxyPhase.Stopped -> {
                    graceEnds = null
                    stop()
                }

                ProxyPhase.Connected -> {
                    start()
                    delay(MQTT_PROXY_SETTLED_AFTER)
                    graceEnds = null
                }

                ProxyPhase.Connecting -> {
                    val ends = graceEnds ?: (timeSource.markNow() + MQTT_PROXY_RECONNECT_GRACE).also { graceEnds = it }
                    val left = -ends.elapsedNow()
                    if (left.isPositive()) {
                        start()
                        delay(left)
                    }
                    stop()
                }
            }
        }
}

private fun MqttConnectionState.proxyPhase(): ProxyPhase = when (this) {
    is MqttConnectionState.Inactive -> ProxyPhase.Stopped

    is MqttConnectionState.Connected,
    is MqttConnectionState.SubscriptionRefused,
    -> ProxyPhase.Connected

    is MqttConnectionState.Connecting,
    is MqttConnectionState.Reconnecting,
    is MqttConnectionState.Disconnected,
    -> ProxyPhase.Connecting
}
