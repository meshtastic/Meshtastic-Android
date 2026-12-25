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
package org.meshtastic.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScreenColorsTest {

    @Test
    fun `an oled model's on and off colors come out opaque and in the order written`() {
        val glb = glbWithScreen("panel=oled light=#4da6ff on=#4da6ff off=#000000")

        assertEquals(ScreenColors(on = 0xFF4DA6FF.toInt(), off = 0xFF000000.toInt()), ScreenColors.fromGlb(glb))
    }

    @Test
    fun `an eink model's black ink is a set pixel and its paper a clear one`() {
        val glb = glbWithScreen("panel=eink on=#000000 off=#cbcccb")

        assertEquals(ScreenColors(on = 0xFF000000.toInt(), off = 0xFFCBCCCB.toInt()), ScreenColors.fromGlb(glb))
    }

    @Test
    fun `a model without the screen key has no colors`() {
        assertNull(ScreenColors.fromGlb(glb("""{"asset":{"version":"2.0"}}""")))
        assertNull(
            ScreenColors.fromGlb(glb("""{"asset":{"version":"2.0","extras":{"other":"on=#ffffff off=#000000"}}}""")),
        )
        assertNull(ScreenColors.fromGlb("not a model".encodeToByteArray()))
    }

    @Test
    fun `a tft model that leaves the colors to the radio has none`() {
        assertNull(ScreenColors.fromGlb(glbWithScreen("panel=tft light=#ffffff")))
    }

    @Test
    fun `a string missing off or on has no colors`() {
        assertNull(ScreenColors.fromGlb(glbWithScreen("panel=oled on=#4da6ff")))
        assertNull(ScreenColors.fromGlb(glbWithScreen("panel=oled off=#000000")))
    }

    @Test
    fun `a malformed color yields none rather than a guessed one`() {
        for (bad in listOf("4da6ff", "#4da6f", "#4da6ffaa", "#4da6fg", "#", "")) {
            assertNull(ScreenColors.fromGlb(glbWithScreen("on=$bad off=#000000")), "on=$bad")
            assertNull(ScreenColors.fromGlb(glbWithScreen("on=#ffffff off=$bad")), "off=$bad")
        }
    }

    @Test
    fun `unknown keys and extra whitespace are ignored`() {
        val glb = glbWithScreen("  future=1   on=#ffffff  bogus  off=#102030 ")

        assertEquals(ScreenColors(on = 0xFFFFFFFF.toInt(), off = 0xFF102030.toInt()), ScreenColors.fromGlb(glb))
    }

    private fun glbWithScreen(screen: String): ByteArray =
        glb("""{"asset":{"version":"2.0","extras":{"screen":"$screen"}}}""")

    private fun glb(json: String): ByteArray {
        val text = json.encodeToByteArray()
        val body = text + ByteArray((4 - text.size % 4) % 4) { ' '.code.toByte() }
        val header = ByteArray(20)
        header.putIntLe(0, 0x46546C67)
        header.putIntLe(4, 2)
        header.putIntLe(8, header.size + body.size)
        header.putIntLe(12, body.size)
        header.putIntLe(16, 0x4E4F534A)
        return header + body
    }

    private fun ByteArray.putIntLe(offset: Int, value: Int) {
        for (i in 0 until 4) this[offset + i] = (value ushr (8 * i)).toByte()
    }
}
