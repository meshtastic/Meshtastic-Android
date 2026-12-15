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
package org.meshtastic.core.ble.niimbot

private const val D110_HEAD_DOTS = 96
private const val B1_HEAD_DOTS = 384
private const val B1_MINIMUM_PROTOCOL = 3

/** The Niimbot printers the app lays labels out for. Values from meshtastic/labeltastic's printer profiles. */
enum class NiimbotModel(
    /** Dots across the print head. */
    val headDots: Int,
    /** The print sequence to use at least, whatever the printer reports. */
    val minimumProtocolVersion: Int,
) {
    /** 12 mm head, die-cut labels read along the feed. */
    D110(headDots = D110_HEAD_DOTS, minimumProtocolVersion = 0),

    /** 48 mm head, 50 x 30 mm die-cut labels read across the head. It takes the older sequence and prints blank. */
    B1(headDots = B1_HEAD_DOTS, minimumProtocolVersion = B1_MINIMUM_PROTOCOL),
    ;

    companion object {
        /** The model that advertises as [name], such as "B1-H12345678", or null for a printer with no layout here. */
        fun ofName(name: String?): NiimbotModel? = when {
            name == null -> null

            name.startsWith("D110") -> D110

            // Not a bare prefix: the B18 is another printer.
            name == "B1" || name.startsWith("B1-") || name.startsWith("B1_") -> B1

            else -> null
        }
    }
}
