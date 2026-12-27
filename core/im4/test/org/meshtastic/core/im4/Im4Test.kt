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
package org.meshtastic.core.im4

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** Packets recorded from the December 22 Lawton storms, with the values jp-bennett/im4's own decoder gives. */
class Im4Test {
    @Test
    fun decodesWarningOutline() {
        val document = decoded(OUTLINE)

        assertEquals(128 to 128, document.width to document.height)
        assertEquals(listOf(4095, 0, 4000), document.palette)
        val points = listOf(38 to 98, 26 to 78, 83 to 29, 101 to 61, 75 to 76).map { (x, y) -> Im4Point(x, y) }
        val style = Im4Style(fill = null, stroke = 2, strokeWidth = 1)
        assertEquals(listOf<Im4Figure>(Im4Figure.Path(style, points, closed = true)), document.figures)
    }

    @Test
    fun decodesRadar() {
        val raster = assertIs<Im4Figure.Raster>(decoded(RADAR).figures.single())

        val entries = listOf(0, 128, 208, 3328, 3968, 4064)
        val expected = RADAR_ROWS.filterNot { it == '\n' }.map { entries[maxOf(0, it - '0')] }
        assertEquals(32, raster.width)
        assertContentEquals(expected.toIntArray(), raster.pixels)
        assertEquals(0, raster.transparent)
    }

    @Test
    fun rejectsPacketsCutShort() {
        for (packet in listOf(OUTLINE, RADAR)) {
            for (size in 0 until packet.size - 1) {
                assertIs<Im4Result.Invalid>(Im4.decode(packet.copyOf(size)), "cut to $size bytes")
            }
        }
    }

    /** 20 bytes that repeat a group of 65,536 dots 65,536 times. */
    @Test
    fun rejectsPacketThatExpandsWithoutLimit() {
        assertIs<Im4Result.Invalid>(Im4.decode("0087efffff0f10d1b300efff1ff02cc0fdff0700".hexToByteArray()))
    }

    @Test
    fun rejectsGroupsNestedTooDeeply() {
        assertIs<Im4Result.Decoded>(Im4.decode("00876f7ce31bdff8c637bef18d6f7ce31bdff8c637bef10d2202".hexToByteArray()))
        assertIs<Im4Result.Invalid>(
            Im4.decode("00876f7ce31bdff8c637bef18d6f7ce31bdff8c637bef18d6f1011".hexToByteArray()),
        )
    }

    /** Each layer is 256 by 256 pixels in under 6 bytes. */
    @Test
    fun rejectsTooManyRasterPixels() {
        assertIs<Im4Result.Decoded>(Im4.decode(SIXTEEN_LAYERS.hexToByteArray()))
        assertIs<Im4Result.Invalid>(Im4.decode(SEVENTEEN_LAYERS.hexToByteArray()))
    }

    @Test
    fun bottomEdgeFollowsFromImageShape() {
        val bounds = assertNotNull(Im4MapBounds.of(357838067, -981015000, -972685000, width = 128, height = 64))

        assertEquals(35.445212641675035, bounds.south, absoluteTolerance = 1e-9)
    }

    @Test
    fun placesCellsAcrossThe180thMeridian() {
        val bounds = assertNotNull(Im4MapBounds.of(-170000000, 1790000000, -1790000000, width = 100, height = 50))

        val (latitude, longitude) = bounds.center(x = 90, y = 10, width = 100, height = 50)
        assertEquals(-17.200716025206912, latitude, absoluteTolerance = 1e-9)
        assertEquals(-179.19, longitude, absoluteTolerance = 1e-9)
    }

    private fun decoded(packet: ByteArray) = assertIs<Im4Result.Decoded>(Im4.decode(packet)).document

    private companion object {
        val OUTLINE = "83fd25413fd3464ec56baca5ae698b0b".hexToByteArray()

        const val SIXTEEN_LAYERS =
            "0187f708f2fe81c17b0479ffc0e03d82bc7f60f01e41de3f30788f20ef1f18bc4790f70f0cde23c8" +
                "fb0706ef11e4fd0383f708f2fe81c17b0479ffc0e03d82bc7f60f01e41de3f30788f20ef1f18bc47" +
                "90f70f0cde23c8fb0706ef11e4fd0303"

        const val SEVENTEEN_LAYERS =
            "0187f708f2fe81c17b0479ffc0e03d82bc7f60f01e41de3f30788f20ef1f18bc4790f70f0cde23c8" +
                "fb0706ef11e4fd0383f708f2fe81c17b0479ffc0e03d82bc7f60f01e41de3f30788f20ef1f18bc47" +
                "90f70f0cde23c8fb0706ef11e4fd0383f708f2fe8101"

        val RADAR =
            (
                "07bede090207c9270a0000d094021a000100c01ff0011a812933111416b2a06b2cc598013204c854" +
                    "3a82d940800a5000d04836940490907034fbc49b47e663707ad9c3bdccf502d2c5250eecc079d8e5" +
                    "98cba59d4eefbc3a5ef54a3d79f1e055efb244640890a974043309a0aae81c624968b2010488b789" +
                    "17000e631024601078de2be74b731782000101dacfefd77e1010a0000227070408400820080202c1" +
                    "833f3f5f44bb5dd2ed5b00"
                )
                .hexToByteArray()

        val RADAR_ROWS =
            """
            ...........2221115111114522.....
            ..........22221115511115122.....
            ..........222111155115451222....
            .........2222111555554452222....
            .........222115115553445222.....
            .........221155554154341222.....
            .........221555545553452222.....
            .........221111155153311222.....
            .........22111155154441122......
            .........22221151555551222......
            ........22222215515541222.......
            .........2212215515541112.......
            .........2222215115551122.......
            .........2222211115451222.......
            .........222211115445122........
            ..........222111114411222.......
            .........2222221154511222.......
            .........212221154411222........
            .........22.21114451222.........
            .........2..211545122...........
            .........22.215445222...........
            .........12221444122............
            ........2.21543312.2............
            ..........1133411...............
            ........221333522...............
            .......2225345221...............
            ......221113312221..............
            ......112214412222..............
            .......22143522.................
            ......222143322.................
            ......222253422.................
            .......2211512..................
            """
                .trimIndent()
    }
}
