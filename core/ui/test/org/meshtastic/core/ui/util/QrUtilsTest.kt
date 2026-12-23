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
package org.meshtastic.core.ui.util

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Limits are ISO/IEC 18004's for the largest code, 40-Q. */
class QrUtilsTest {
    @Test
    fun `text fits up to what the largest code holds for its characters`() {
        assertTrue(fitsQrCode("x".repeat(1663)))
        assertFalse(fitsQrCode("x".repeat(1664)))
        // Capitals and digits pack tighter.
        assertTrue(fitsQrCode("A".repeat(2420)))
        // Other characters count as their bytes.
        assertFalse(fitsQrCode("é".repeat(1000)))
    }
}
