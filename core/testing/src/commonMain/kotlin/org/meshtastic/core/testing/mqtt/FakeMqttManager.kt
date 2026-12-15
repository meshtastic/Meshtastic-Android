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
package org.meshtastic.core.testing.mqtt

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.model.MqttConnectionState
import org.meshtastic.core.model.MqttProbeStatus
import org.meshtastic.core.repository.MqttManager
import org.meshtastic.proto.MqttClientProxyMessage

/** Recording [MqttManager]: proxy start and stop flip [proxyActive], and every call is kept in order. */
class FakeMqttManager : MqttManager {
    /** One [probe] call. */
    data class Probe(val address: String, val tlsEnabled: Boolean, val username: String?, val password: String?)

    /** One [startProxy] call. */
    data class ProxyStart(val enabled: Boolean, val proxyToClientEnabled: Boolean)

    override val mqttConnectionState: MutableStateFlow<MqttConnectionState> =
        MutableStateFlow(MqttConnectionState.Inactive)
    override val proxyActive: StateFlow<Boolean>
        get() = active

    private val active = MutableStateFlow(false)

    val proxyStarts = mutableListOf<ProxyStart>()
    var stopCount = 0
        private set

    val proxyMessages = mutableListOf<MqttClientProxyMessage>()

    /** What [probe] answers. */
    var probeStatus: MqttProbeStatus = MqttProbeStatus.Success(null)

    /** When set, answers [probe] in place of [probeStatus], and may suspend or throw. */
    var onProbe: (suspend (Probe) -> MqttProbeStatus)? = null

    val probes = mutableListOf<Probe>()

    override fun startProxy(enabled: Boolean, proxyToClientEnabled: Boolean) {
        proxyStarts += ProxyStart(enabled, proxyToClientEnabled)
        if (enabled && proxyToClientEnabled) active.value = true
    }

    override fun stop() {
        stopCount++
        active.value = false
    }

    override fun handleMqttProxyMessage(message: MqttClientProxyMessage) {
        proxyMessages += message
    }

    override suspend fun probe(
        address: String,
        tlsEnabled: Boolean,
        username: String?,
        password: String?,
    ): MqttProbeStatus {
        val call = Probe(address, tlsEnabled, username, password)
        probes += call
        return onProbe?.invoke(call) ?: probeStatus
    }
}
