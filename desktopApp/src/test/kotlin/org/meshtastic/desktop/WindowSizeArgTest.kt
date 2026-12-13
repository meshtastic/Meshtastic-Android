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
package org.meshtastic.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WindowSizeArgTest {

    @Test
    fun `width comes before height`() {
        assertEquals(DpSize(400.dp, 800.dp), parseWindowSize("400x800"))
    }

    @Test
    fun `malformed and zero sizes are rejected`() {
        listOf("400", "0x800", "400x0", "axb", "400x800x2", "-400x800", "400 x 800", "").forEach {
            assertNull(parseWindowSize(it), "accepted '$it'")
        }
    }

    @Test
    fun `the size is the argument after the flag`() {
        assertEquals(
            DpSize(1280.dp, 800.dp),
            windowSizeArg(arrayOf("meshtastic://x", "--size", "1280x800", "--skip-connect-confirm")),
        )
        assertNull(windowSizeArg(arrayOf("--size")))
        assertNull(windowSizeArg(arrayOf("1280x800")))
    }
}
