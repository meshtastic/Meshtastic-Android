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
package org.meshtastic.feature.map.kml

import org.meshtastic.feature.map.layers.isKmzArchive

/** Bare KML only: unpacking a KMZ needs `java.util.zip`, and no iOS surface renders a map yet. */
actual fun readKmlDocument(bytes: ByteArray): String? = if (bytes.isKmzArchive()) null else bytes.decodeToString()

actual val kmzSupported: Boolean = false

/** Nothing: the KMZ case needs `java.util.zip`, and no iOS surface renders a map yet. */
actual fun readKmlArchiveImages(bytes: ByteArray, hrefs: Set<String>, budgetBytes: Long): Map<String, ByteArray> =
    emptyMap()
