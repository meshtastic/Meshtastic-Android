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
private const val CTP500_HEAD_DOTS = 384

/**
 * The printers the app lays labels out for: Niimbot's, and the CTP-500, which has a protocol of its own. Values from
 * meshtastic/labeltastic's printer profiles.
 */
enum class LabelPrinterModel(
    /** Dots across the print head. */
    val headDots: Int,
    /** The print sequence to use at least, whatever the printer reports. */
    val minimumProtocolVersion: Int,
) {
    /** 12 mm head, die-cut labels read along the feed. */
    D110(headDots = D110_HEAD_DOTS, minimumProtocolVersion = 0),

    /** 48 mm head, 50 x 30 mm die-cut labels read across the head. It takes the older sequence and prints blank. */
    B1(headDots = B1_HEAD_DOTS, minimumProtocolVersion = B1_MINIMUM_PROTOCOL),

    /** Core Innovations CTP-500: 48 mm head, continuous rolls. It has no Niimbot protocol version. */
    CTP500(headDots = CTP500_HEAD_DOTS, minimumProtocolVersion = 0),
    ;

    companion object {
        /**
         * What the CTP-500 calls itself, by its case, from Dejniel/TiMini-Print. "Mini Printer" is left out: units with
         * that name speak another protocol and print nothing from this one.
         */
        private val CTP500_NAMES =
            listOf(
                "CTP500",
                "CTP-500",
                "CorePrint",
                "Black Printer",
                "Teal Printer",
                "Purple Printer",
                "B Pink Printer",
                "P Pink Printer",
                "Cherry Printer",
                "Floral Printer",
                "Check Printer",
                "Smiley Printer",
                "Stone Printer",
            )

        /** The model that advertises as [name], such as "B1-H12345678", or null for a printer with no layout here. */
        fun ofName(name: String?): LabelPrinterModel? = when {
            name == null -> null

            name.startsWith("D110") -> D110

            // Not a bare prefix: the B18 is another printer.
            name == "B1" || name.startsWith("B1-") || name.startsWith("B1_") -> B1

            CTP500_NAMES.any(name::startsWith) -> CTP500

            else -> null
        }
    }
}
