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
package org.meshtastic.feature.firmware.ota.link.kable

import com.juul.kable.GattStatusException
import com.juul.kable.NotConnectedException
import com.juul.kable.State
import com.juul.kable.UnmetRequirementException
import org.meshtastic.feature.firmware.ota.link.LinkFailureKind
import org.meshtastic.feature.firmware.ota.link.LinkState

/**
 * Maps Kable's [State] to a [LinkState].
 *
 * [hasStartedConnecting] says whether a Connecting state was seen; it ignores the initial Disconnected a StateFlow
 * emits on subscription. Returns null when the state should be ignored.
 */
internal fun State.toLinkState(hasStartedConnecting: Boolean): LinkState? = when (this) {
    is State.Connecting -> LinkState.Connecting

    is State.Connected -> LinkState.Connected

    is State.Disconnecting -> LinkState.Disconnecting

    is State.Disconnected ->
        if (hasStartedConnecting) LinkState.Disconnected(status.toDisconnectReasonText()) else null
}

/** Groups platform-specific GATT and CBError codes into the broad categories the engine logs. */
internal fun State.Disconnected.Status?.toDisconnectReasonText(): String = when (this) {
    null -> DisconnectReasons.UNKNOWN

    State.Disconnected.Status.CentralDisconnected -> DisconnectReasons.LOCAL_DISCONNECT

    State.Disconnected.Status.PeripheralDisconnected -> DisconnectReasons.REMOTE_DISCONNECT

    State.Disconnected.Status.Failed,
    State.Disconnected.Status.L2CapFailure,
    -> DisconnectReasons.CONNECTION_FAILED

    State.Disconnected.Status.Timeout,
    State.Disconnected.Status.LinkManagerProtocolTimeout,
    -> DisconnectReasons.TIMEOUT

    State.Disconnected.Status.Cancelled -> DisconnectReasons.CANCELLED

    State.Disconnected.Status.EncryptionTimedOut -> DisconnectReasons.ENCRYPTION_FAILED

    State.Disconnected.Status.ConnectionLimitReached -> DisconnectReasons.CONNECTION_FAILED

    State.Disconnected.Status.UnknownDevice -> DisconnectReasons.CONNECTION_FAILED

    is State.Disconnected.Status.Unknown -> DisconnectReasons.platformSpecific(status)
}

/** Most specific first: the first kind in this order that any link of a cause chain maps to wins. */
private enum class FailureKind {
    PairingFailed,
    PairingRequired,
    BluetoothUnavailable,
    OutOfRange,
    ConnectFailed,
    LinkLost,
}

private const val MAX_CAUSE_DEPTH = 10

private val KABLE_BLUETOOTH_UNSUPPORTED_MESSAGES =
    setOf(
        "Bluetooth not supported",
        "BluetoothManager is not a supported system service",
        "Bluetooth LE is not supported on this device",
    )

/**
 * Walks [error]'s cause chain and keeps the most specific kind found, so a dropped link whose cause was a refused
 * subscription reads as pairing rather than a drop. Only a chain whose most specific kind is a lost link is
 * [LinkFailureKind.LinkLost].
 */
internal fun classifyLinkFailure(error: Throwable): LinkFailureKind {
    val kind =
        generateSequence(error) { it.cause }
            .take(MAX_CAUSE_DEPTH)
            .mapNotNull { it.typedFailureKind() }
            .minByOrNull { it.ordinal }
    return if (kind == FailureKind.LinkLost) LinkFailureKind.LinkLost else LinkFailureKind.Other
}

private fun Throwable.typedFailureKind(): FailureKind? = when {
    this is UnmetRequirementException -> FailureKind.BluetoothUnavailable

    this is IllegalStateException && message in KABLE_BLUETOOTH_UNSUPPORTED_MESSAGES ->
        FailureKind.BluetoothUnavailable

    this is GattStatusException -> GATT_STATUSES[status]

    this is NotConnectedException -> FailureKind.LinkLost

    else -> null
}

/** What each Bluetooth GATT status code the stack recognizes tells the user. */
@Suppress("MagicNumber")
private val GATT_STATUSES: Map<Int, FailureKind> =
    mapOf(
        // 0x05 GATT_INSUFFICIENT_AUTHENTICATION: the characteristic needs a bonded link
        5 to FailureKind.PairingRequired,
        // 0x08 GATT_CONN_TIMEOUT: link supervision timeout, the peer went out of range or asleep
        8 to FailureKind.OutOfRange,
        // 0x0F GATT_INSUFFICIENT_ENCRYPTION: the characteristic needs an encrypted link
        15 to FailureKind.PairingRequired,
        // 0x13 GATT_CONN_TERMINATE_PEER_USER: the radio ended the link (reboot, power-cycle, nRF52 link drop)
        19 to FailureKind.LinkLost,
        // 0x16 GATT_CONN_TERMINATE_LOCAL_HOST: this side's stack ended the link
        22 to FailureKind.LinkLost,
        // 0x22 GATT_CONN_LMP_TIMEOUT: link manager protocol timeout, a hung radio firmware or controller
        34 to FailureKind.LinkLost,
        // 0x3E GATT_CONN_FAIL_ESTABLISH: the connection was never established
        62 to FailureKind.ConnectFailed,
        // 0x85 GATT_ERROR, the infamous 133: generic connection failure, also raised against a stale GATT handle
        133 to FailureKind.ConnectFailed,
        // 0x89 GATT_AUTH_FAIL: pairing was attempted and failed
        137 to FailureKind.PairingFailed,
        // 0x93 GATT_CONNECTION_TIMEOUT: the connect request timed out
        147 to FailureKind.ConnectFailed,
    )
