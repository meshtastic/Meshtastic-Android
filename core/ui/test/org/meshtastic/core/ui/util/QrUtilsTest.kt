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

import qrcode.QRCode
import qrcode.raw.ErrorCorrectionLevel
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QrUtilsTest {
    @Test
    fun `text fits exactly when the QR library can encode it`() {
        val longest = "x".repeat(1663)
        assertTrue(fitsQrCode(longest))
        encode(longest)

        assertFalse(fitsQrCode(longest + "x"))
        assertFailsWith<Exception> { encode(longest + "x") }

        // Multi-byte characters count as their bytes.
        assertFalse(fitsQrCode("é".repeat(1000)))
    }

    private fun encode(text: String) =
        QRCode.ofSquares().withErrorCorrectionLevel(ErrorCorrectionLevel.HIGH).build(text).rawData
}
