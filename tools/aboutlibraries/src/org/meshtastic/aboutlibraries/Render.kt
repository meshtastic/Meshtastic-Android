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
package org.meshtastic.aboutlibraries

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private fun JsonObjectBuilder.opt(key: String, value: String?) {
    if (value != null) put(key, value)
}

/** The document in the field order AboutLibraries' Gradle plugin wrote, compact, with libraries and licenses sorted. */
internal fun render(libs: List<Library>, licenses: Map<String, License>): String = buildJsonObject {
    put("libraries", JsonArray(libs.map(::libraryJson)))
    put(
        "licenses",
        buildJsonObject { licenses.toSortedMap().forEach { (key, lic) -> put(key, licenseJson(lic)) } },
    )
}
    .toString()

private fun libraryJson(l: Library): JsonObject = buildJsonObject {
    put("uniqueId", l.uniqueId)
    opt("artifactVersion", l.artifactVersion)
    opt("name", l.name)
    opt("description", l.description)
    opt("website", l.website)
    put(
        "developers",
        JsonArray(
            l.developers.map { d ->
                buildJsonObject {
                    opt("name", d.name)
                    opt("organisationUrl", d.organizationUrl)
                }
            },
        ),
    )
    l.organization?.let { o ->
        put(
            "organization",
            buildJsonObject {
                opt("name", o.name)
                opt("url", o.url)
            },
        )
    }
    l.scm?.let { s ->
        put(
            "scm",
            buildJsonObject {
                opt("connection", s.connection)
                opt("developerConnection", s.developerConnection)
                opt("url", s.url)
            },
        )
    }
    put("licenses", buildJsonArray { l.licenses.forEach { add(JsonPrimitive(it)) } })
    put("funding", buildJsonArray {})
}

private fun licenseJson(lic: License): JsonObject = buildJsonObject {
    put("name", lic.name)
    opt("url", lic.url)
    opt("year", lic.year)
    opt("content", lic.content)
    opt("internalHash", lic.internalHash)
    opt("spdxId", lic.spdxId)
    put("hash", lic.hash)
}
