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
package org.meshtastic.app.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Names and packed-int math follow AOSP `Color`; hex follows CSS Color 4 (`#RRGGBBAA`), as MapLibre parses it. */
class ArgbColorTest {

    @Test
    fun `a six digit hex is opaque even though the digits carry no alpha`() {
        assertEquals(0xFFFF0000.toInt(), ArgbColor.parse("#ff0000"))
        assertEquals(0xFF123456.toInt(), ArgbColor.parse("#123456"))
    }

    @Test
    fun `an eight digit hex carries its alpha last`() {
        assertEquals(0x80FF0000.toInt(), ArgbColor.parse("#ff000080"))
        assertEquals(0x00123456, ArgbColor.parse("#12345600"))
        assertEquals(0xFFABCDEF.toInt(), ArgbColor.parse("#ABCDEFFF"))
    }

    @Test
    fun `shorthand hex doubles each digit and puts alpha last`() {
        assertEquals(0xFFFF0000.toInt(), ArgbColor.parse("#f00"))
        assertEquals(0x88FF0000.toInt(), ArgbColor.parse("#f008"))
    }

    @Test
    fun `named colors resolve without regard to case`() {
        assertEquals(0xFFFF0000.toInt(), ArgbColor.parse("Red"))
        assertEquals(0xFF444444.toInt(), ArgbColor.parse("DARKGRAY"))
        assertEquals(0xFF444444.toInt(), ArgbColor.parse("darkgrey"))
        assertEquals(0xFF00FF00.toInt(), ArgbColor.parse("lime"))
        assertEquals(0xFF008080.toInt(), ArgbColor.parse("teal"))
    }

    @Test
    fun `a hex of any other length is rejected`() {
        listOf("#", "#12", "#12345", "#1234567", "#123456789").forEach {
            assertFailsWith<IllegalArgumentException>(it) { ArgbColor.parse(it) }
        }
    }

    @Test
    fun `a non hex digit or an unknown name is rejected`() {
        // AOSP has no "orange"; a table that adds CSS names would accept colors the app never did.
        listOf("", "#gg0000", "orange", "rgb(1,2,3)").forEach {
            assertFailsWith<IllegalArgumentException>(it) { ArgbColor.parse(it) }
        }
    }

    @Test
    fun `components are read back unsigned from the packed int`() {
        val color = 0x80FF7F01.toInt()

        assertEquals(0x80, ArgbColor.alpha(color))
        assertEquals(0xFF, ArgbColor.red(color))
        assertEquals(0x7F, ArgbColor.green(color))
        assertEquals(0x01, ArgbColor.blue(color))
    }

    @Test
    fun `argb packs the four components into the same int the accessors read`() {
        assertEquals(0x80FF7F01.toInt(), ArgbColor.argb(0x80, 0xFF, 0x7F, 0x01))
        assertEquals(0xFF000000.toInt(), ArgbColor.BLACK)
        assertEquals(0, ArgbColor.TRANSPARENT)
    }
}
