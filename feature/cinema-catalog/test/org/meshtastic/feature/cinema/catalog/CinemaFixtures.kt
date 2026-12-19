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
package org.meshtastic.feature.cinema.catalog

// SHA-256 test vectors from FIPS 180-2 ("abc") and the common "hello" digest.
const val GLB_BODY = "abc"
const val GLB_SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
const val IBL_BODY = "hello"
const val IBL_SHA = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
const val GLB_URL = "https://example.test/sar_tent.glb"
const val IBL_URL = "https://example.test/sar_tent_ibl.zip"

fun tentRoom(id: String = "sar_tent", minSchemaVersion: Int = 1) = CinemaRoomEntry(
    id = id,
    nameKey = id,
    minSchemaVersion = minSchemaVersion,
    files =
    CinemaRoomFiles(
        geometry = CinemaFile(GLB_URL, GLB_BODY.length.toLong(), GLB_SHA),
        lighting = CinemaFile(IBL_URL, IBL_BODY.length.toLong(), IBL_SHA),
    ),
)

fun manifestOf(vararg rooms: CinemaRoomEntry) =
    CinemaManifest(schemaVersion = 1, minSchemaVersion = 1, generated = null, rooms = rooms.toList())
