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

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Kable distinguishes a scan-start registration refusal only by message text, so the anchors this matcher checks are
// the contract its two consumers share.
class ApplicationRegistrationFailureTest {

    @Test
    fun `the platform refusal sentence matches`() {
        assertTrue(
            IllegalStateException("Failed to start scan as app cannot be registered")
                .isApplicationRegistrationFailure(),
        )
    }

    @Test
    fun `the raw android error code matches`() {
        assertTrue(
            IllegalStateException("7: SCAN_FAILED_APPLICATION_REGISTRATION_FAILED").isApplicationRegistrationFailure(),
        )
    }

    @Test
    fun `matching ignores case and padding`() {
        assertTrue(
            IllegalStateException("  failed to start scan as APP CANNOT BE REGISTERED  ")
                .isApplicationRegistrationFailure(),
        )
    }

    @Test
    fun `a look-alike without an anchor stays unmatched`() {
        assertFalse(
            IllegalStateException("Failed to start scan as BT is not enabled").isApplicationRegistrationFailure(),
        )
    }

    @Test
    fun `the refusal sentence on another throwable type stays unmatched`() {
        assertFalse(RuntimeException("app cannot be registered").isApplicationRegistrationFailure())
    }

    @Test
    fun `a null message stays unmatched`() {
        assertFalse(IllegalStateException().isApplicationRegistrationFailure())
    }
}
