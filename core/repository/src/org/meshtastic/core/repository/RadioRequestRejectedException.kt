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
package org.meshtastic.core.repository

import org.meshtastic.core.common.log.ExpectedCondition

/**
 * Thrown when an operation never reaches the radio: no session is active, a precondition such as the peer's key fails,
 * the SDK send queue declines it, or a local request goes unanswered. [permanent] marks invalid data that can never be
 * admitted without user correction, so a durable queue fails the row instead of retrying it forever.
 */
class RadioRequestRejectedException(operation: String, val permanent: Boolean = false) :
    IllegalStateException("$operation was not accepted by the app's radio session"),
    ExpectedCondition {
    override val expectedConditionLabel: String = "radio-request-rejected"
}
