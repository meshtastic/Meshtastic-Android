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
package org.meshtastic.core.ble

/**
 * Whether a scan start failed because Android refused to register this app's scanner. Kable surfaces that refusal only
 * as an [IllegalStateException] message — the platform sentence or the raw
 * `SCAN_FAILED_APPLICATION_REGISTRATION_FAILED` code — so the match is by anchor text, case-insensitively, and any
 * other throwable type or wording stays unmatched.
 */
fun Throwable.isApplicationRegistrationFailure(): Boolean = this is IllegalStateException &&
    message?.let { failureMessage ->
        failureMessage.contains("app cannot be registered", ignoreCase = true) ||
            failureMessage.contains("SCAN_FAILED_APPLICATION_REGISTRATION_FAILED", ignoreCase = true)
    } == true
