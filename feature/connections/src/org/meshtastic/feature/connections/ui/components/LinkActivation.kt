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
package org.meshtastic.feature.connections.ui.components

import org.meshtastic.core.model.isBluetoothAddress
import org.meshtastic.core.repository.LinkAdmissionState

/** Whether link admission for the displayed selection presents Connect as actionable. */
enum class LinkActivation {
    Pending,
    Ready,
    BluetoothOff,
    Failed,
}

/**
 * Resolves the displayed selection's admission outcome; admission for another address reads as pending. A Ready
 * selection whose [readyAddress] does not name it also reads as pending: the database's readiness was revoked without
 * revoking admission, and a Connect tap would be declined without effect.
 */
fun LinkAdmissionState.activationFor(
    selectionKey: String,
    readyAddress: String?,
    bluetoothDisabled: Boolean,
): LinkActivation = when {
    this is LinkAdmissionState.Failed && address == selectionKey -> LinkActivation.Failed

    this != LinkAdmissionState.Stopped && !(this is LinkAdmissionState.Ready && address == selectionKey) ->
        LinkActivation.Pending

    this is LinkAdmissionState.Ready && readyAddress != selectionKey -> LinkActivation.Pending

    bluetoothDisabled && selectionKey.isBluetoothAddress -> LinkActivation.BluetoothOff

    else -> LinkActivation.Ready
}
