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

import org.meshtastic.core.model.MqttConnectionState

/** How long a connect or reconnect keeps the CPU up, so it is not left to a suspended timer. */
internal const val MQTT_PROXY_RECONNECT_GRACE_MS = 2L * 60L * 1_000L

/**
 * How long the MQTT proxy's wake lock is held in this state: `null` for as long as the state lasts, `0` for not at all,
 * otherwise that many milliseconds and then released.
 *
 * A stopped proxy holds nothing. One that is connecting, or has lost its broker, gets [MQTT_PROXY_RECONNECT_GRACE_MS]
 * to connect and is then let go, so a phone with no network is free to sleep.
 */
internal fun MqttConnectionState.proxyWakeLockReleaseDelayMs(): Long? = when (this) {
    is MqttConnectionState.Connected,
    is MqttConnectionState.SubscriptionRefused,
    -> null

    is MqttConnectionState.Inactive -> 0L

    is MqttConnectionState.Connecting,
    is MqttConnectionState.Reconnecting,
    is MqttConnectionState.Disconnected,
    -> MQTT_PROXY_RECONNECT_GRACE_MS
}
