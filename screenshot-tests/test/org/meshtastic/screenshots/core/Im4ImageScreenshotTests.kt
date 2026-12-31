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

package org.meshtastic.screenshots.core

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.im4.Im4Image
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.kim4.Im4
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

// Shapes, styles, a raster, a group and two kinds of wave, on white.
private const val FIGURES =
    "07ffd7bb0dc1be210a1e5ef1f00030fd5c2229221d14309084204e3f5e281aeaf725a5480706525c148cf97d2e0900c031380f39" +
        "29a3486ba9ca305af67040067f2f97084ada201c71311a94223dc162b81e17f1fbd31f00804d72656ee2f74a8af0cdba9944598a" +
        "f410948325008cf091e009090003fca10d4a"

// Wrapping, a word too long for its box, alignment, a text background, bold, italic and monospace.
private const val TEXT =
    "833ffdf80746a231c30409e499c9c22159c66266c017952ba43ebf23e1ffa07f0026b007427f102bfd07fe0370825d10fe4bb899" +
        "294eff7fc03f30405b360622979ba320b9e43fe41f18aa2d5d1191c72d550aeebfb00b5a4d29d2ff01ffc080adc3a008fc554bc5" +
        "9857f0a820135408"

// The two packets kim4's own tests decode: a storm warning outline and a radar raster.
private const val OUTLINE = "83fd25413fd3464ec56baca5ae698b0b"
private const val RADAR =
    "07bede090207c9270a0000d094021a000100c01ff0011a812933111416b2a06b2cc598013204c8543a82d940800a5000d0483694" +
        "0490907034fbc49b47e663707ad9c3bdccf502d2c5250eecc079d8e598cba59d4eefbc3a5ef54a3d79f1e055efb244640890a974" +
        "043309a0aae81c624968b2010488b78917000e631024601078de2be74b731782000101dacfefd77e1010a000022707040840082" +
        "0080202c1833f3f5f44bb5dd2ed5b00"

class Im4ImageScreenshotTests {
    private fun captureImages(name: String, vararg packets: ByteArray) =
        capture("Im4ImageScreenshotTests/ScreenshotIm4$name", LightDark) {
            AppTheme {
                Surface {
                    Column(Modifier.padding(8.dp)) { packets.forEach { Im4Image(Im4.decode(it)) } }
                }
            }
        }

    @Test fun screenshotIm4Figures() = captureImages("Figures", FIGURES.hexToByteArray())

    @Test fun screenshotIm4Text() = captureImages("Text", TEXT.hexToByteArray())

    @Test fun screenshotIm4Outline() = captureImages("Outline", OUTLINE.hexToByteArray())

    @Test fun screenshotIm4Radar() = captureImages("Radar", RADAR.hexToByteArray())

    /** A reserved mode, which a newer format may use, and a packet with nothing in it. */
    @Test fun screenshotIm4Fallback() = captureImages("Fallback", byteArrayOf(2), byteArrayOf())
}
