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
package org.meshtastic.feature.settings.files

import kotlinx.serialization.json.JsonPrimitive
import okio.ByteString.Companion.decodeBase64

private const val KEY_BYTES = 32
internal const val PIN_DIGITS = 6

// Firmware string limits are UTF-8 bytes, excluding the terminating NUL.
@Suppress("MagicNumber")
internal val ProfileField.maxBytes: Int?
    get() =
        when (name) {
            "longName" -> 39

            "shortName" -> 4

            "tzdef",
            "wifiPsk",
            -> 64

            "wifiSsid",
            "ntpServer",
            "rsyslogServer",
            -> 32

            "address",
            "username",
            -> 63

            "allowInputSource" -> 15

            "broadcastMessage" -> 60

            "password",
            "root",
            -> 31

            "ringtone" -> 230

            "cannedMessages" -> 200

            "nodeStatus" -> 80

            "name" ->
                when {
                    "availablePins" in path -> 14
                    "detectionSensor" in path -> 19
                    else -> 11
                }

            else -> null
        }

@Suppress("MagicNumber")
internal val ProfileField.range: IntRange?
    get() =
        when (name) {
            "hopLimit" -> 0..7

            "spreadFactor" -> 5..12

            "txPower" -> 0..36

            "current" -> 0..31

            "red",
            "green",
            "blue",
            "gpio",
            -> 0..255

            "nodeinfoDirectResponseMaxHops" -> 0..3

            "rateLimitMaxPackets",
            "unknownPacketThreshold",
            -> 0..60

            "latitudeI" -> -900_000_000..900_000_000

            "longitudeI" -> -1_800_000_000..1_800_000_000

            else -> null
        }

@Suppress("MagicNumber")
internal val ProfileField.maxItems: Int?
    get() =
        when (name) {
            "settings" -> 8
            "adminKey" -> 3
            "availablePins" -> 4
            else -> null
        }

internal val ProfileField.privateValue: Boolean
    get() =
        type.serialName == "meshtastic.bytes" ||
            name in setOf("fixedPin", "password", "wifiPsk", "wifiSsid", "username") ||
            "fixedPosition" in path

internal fun ProfileField.validatedValue(input: String): JsonPrimitive {
    require(input.length <= MAX_PROFILE_BYTES && '\u0000' !in input)
    if (name == "longName" || name == "shortName") require(input.isNotBlank())
    maxBytes?.let { require(input.encodeToByteArray().size <= it) }
    range?.let { require(input.toInt() in it) }
    if (name == "fixedPin") require(input.length == PIN_DIGITS && input.all { it in '0'..'9' })
    if (type.serialName == "meshtastic.bytes") {
        val size = requireNotNull(input.decodeBase64()).size
        if (name == "psk") {
            require(size in setOf(0, 1, KEY_BYTES / 2, KEY_BYTES))
        } else {
            require(size == KEY_BYTES)
        }
    }
    return parse(input)
}
