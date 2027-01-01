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
package org.meshtastic.core.testing.radio

import co.touchlab.kermit.Severity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.model.service.LockdownState
import org.meshtastic.core.model.service.LockdownTokenInfo
import org.meshtastic.core.model.service.TracerouteResponse
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.MeshPacket
import org.meshtastic.sdk.ConnectionState

@Suppress("TooManyFunctions")
class FakeServiceRepository : ServiceRepository {
    /** One [setErrorMessage] call. */
    data class ErrorMessage(val text: String, val severity: Severity)

    /** Every [setErrorMessage] call, in order. [errorMessage] holds only the latest. */
    val errorMessages = mutableListOf<ErrorMessage>()

    /** Every [setNeighborInfoResponse] value, in order. [neighborInfoResponse] holds only the latest. */
    val neighborInfoResponses = mutableListOf<String?>()

    /** Canonical app-level connection state — the single source of truth for UI/feature tests. */
    override val connectionState: StateFlow<ConnectionState>
        field: MutableStateFlow<ConnectionState> = MutableStateFlow(ConnectionState.Disconnected)

    override fun setConnectionState(connectionState: ConnectionState) {
        this.connectionState.value = connectionState
    }

    /** Whether a requested connect is held for the environment — written by the service, read by UI tests. */
    override val connectPending: StateFlow<Boolean>
        field: MutableStateFlow<Boolean> = MutableStateFlow(false)

    override fun setConnectPending(pending: Boolean) {
        connectPending.value = pending
    }

    override val clientNotification: StateFlow<ClientNotification?>
        field: MutableStateFlow<ClientNotification?> = MutableStateFlow(null)

    override fun setClientNotification(notification: ClientNotification?) {
        clientNotification.value = notification
    }

    override fun clearClientNotification() {
        clientNotification.value = null
    }

    override val errorMessage: StateFlow<String?>
        field: MutableStateFlow<String?> = MutableStateFlow(null)

    override fun setErrorMessage(text: String, severity: Severity) {
        errorMessages += ErrorMessage(text, severity)
        errorMessage.value = text
    }

    override fun clearErrorMessage() {
        errorMessage.value = null
    }

    override val meshPacketFlow: Flow<MeshPacket>
        field: MutableSharedFlow<MeshPacket> = MutableSharedFlow()

    override suspend fun emitMeshPacket(packet: MeshPacket) {
        meshPacketFlow.emit(packet)
    }

    override val tracerouteResponse: StateFlow<TracerouteResponse?>
        field: MutableStateFlow<TracerouteResponse?> = MutableStateFlow(null)

    override fun setTracerouteResponse(value: TracerouteResponse?) {
        tracerouteResponse.value = value
    }

    override fun clearTracerouteResponse() {
        tracerouteResponse.value = null
    }

    override val neighborInfoResponse: StateFlow<String?>
        field: MutableStateFlow<String?> = MutableStateFlow(null)

    override fun setNeighborInfoResponse(value: String?) {
        neighborInfoResponses += value
        neighborInfoResponse.value = value
    }

    override fun clearNeighborInfoResponse() {
        neighborInfoResponse.value = null
    }

    override val lockdownState: StateFlow<LockdownState>
        field: MutableStateFlow<LockdownState> = MutableStateFlow(LockdownState.None)

    override fun setLockdownState(state: LockdownState) {
        lockdownState.value = state
    }

    override fun clearLockdownState() {
        lockdownState.value = LockdownState.None
    }

    override val lockdownTokenInfo: StateFlow<LockdownTokenInfo?>
        field: MutableStateFlow<LockdownTokenInfo?> = MutableStateFlow(null)

    override fun setLockdownTokenInfo(info: LockdownTokenInfo?) {
        lockdownTokenInfo.value = info
    }
}
