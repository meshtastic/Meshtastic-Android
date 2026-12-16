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
package org.meshtastic.core.data.radio

import org.meshtastic.core.repository.TransportDisconnectReason
import org.meshtastic.sdk.MeshtasticException

// Kable translates Android's registration-failed scan code into one fixed sentence; matching that sentence byte for
// byte, with no case or whitespace slack, keeps look-alike scan failures out of the user-facing reason.
private const val SCAN_REGISTRATION_FAILED = "Failed to start scan as app cannot be registered"

/** Mirrors the cause-walk depth of the BLE scanner's own failure classifier. */
private const val MAX_CAUSE_DEPTH = 10

/**
 * What a failed BLE session means to the user, or null when nothing actionable is known — the silent default every
 * other BLE failure keeps. Android's refusal to register the app's BLE scanner leaves a reconnect loop that can never
 * start a scan, and only toggling Bluetooth or restarting the app clears it, so this failure alone names a reason on
 * the reconnect path. The sentence sits on the platform exception the SDK wrapped, so the cause chain gets walked.
 */
internal fun bleFailureReason(cause: MeshtasticException): TransportDisconnectReason? {
    var current: Throwable? = cause
    var depth = 0
    while (current != null && depth < MAX_CAUSE_DEPTH) {
        if (current.message == SCAN_REGISTRATION_FAILED) {
            return TransportDisconnectReason.BleScanRegistrationFailed
        }
        current = current.cause
        depth++
    }
    return null
}
