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
package org.meshtastic.feature.map.terrain.cinema

import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.LatLon

/**
 * The lookout rooms' sites as kept between sessions, found once per set of downloads: an entry is used only while the
 * downloads it was found in, and the search that found it, are the same.
 */
object LookoutSiteCache {
    /** Bump when a site search changes, so lists found the old way are found again. */
    const val VERSION = 1

    /** What the sites are found in: each download's box, in a stable order. */
    fun key(regions: List<GeoBounds>): String =
        regions.map { "${it.south},${it.west},${it.north},${it.east}" }.sorted().joinToString(";")

    /** [sites] kept for [key]. */
    fun encode(key: String, sites: List<LookoutSite>): String = buildString {
        appendLine("$VERSION|$key")
        sites.forEach { site ->
            val c = site.coordinate
            appendLine("${site.kind.name},${c.latitude},${c.longitude},${site.elevation},${site.facing ?: ""}")
        }
    }

    /** The sites in [text] if they were kept for [key] by this version; null otherwise or when unreadable. */
    fun decode(text: String, key: String): List<LookoutSite>? {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.firstOrNull() != "$VERSION|$key") return null
        val sites = lines.drop(1).map(::site)
        return if (sites.any { it == null }) null else sites.filterNotNull()
    }

    private fun site(line: String): LookoutSite? {
        val fields = line.split(",").takeIf { it.size == FIELDS } ?: return null
        val kind = LookoutSiteKind.entries.firstOrNull { it.name == fields[0] }
        val latitude = fields[1].toDoubleOrNull()
        val longitude = fields[2].toDoubleOrNull()
        val elevation = fields[ELEVATION_FIELD].toFloatOrNull()
        return if (kind == null || latitude == null || longitude == null || elevation == null) {
            null
        } else {
            LookoutSite(LatLon(latitude, longitude), elevation, kind, fields[FACING_FIELD].toDoubleOrNull())
        }
    }

    private const val FIELDS = 5
    private const val ELEVATION_FIELD = 3
    private const val FACING_FIELD = 4
}
