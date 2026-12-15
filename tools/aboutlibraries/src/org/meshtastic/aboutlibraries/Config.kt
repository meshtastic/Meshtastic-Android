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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Merges the definitions in [configDir] into [libraries] and [licenseByHash]: a license is matched by hash, a library
 * by `uniqueId` (or by regex for an id ending `::regex`); a library no dependency brought in is added.
 */
internal fun applyConfig(
    libraries: List<Library>,
    licenseByHash: MutableMap<String, License>,
    configDir: Path,
): List<Library> {
    readLicenses(configDir).forEach { lic ->
        val existing = licenseByHash[lic.hash]
        if (existing != null) existing.merge(lic) else licenseByHash[lic.hash] = lic
    }
    val byId = libraries.associateBy { it.uniqueId }.toMutableMap()
    val extra = ArrayList<Library>()
    for (custom in readLibraries(configDir)) {
        val matched =
            if (custom.uniqueId.endsWith("::regex")) {
                val regex = custom.uniqueId.removeSuffix("::regex").toRegex()
                byId.filterKeys { it.contains(regex) }.values.toList()
            } else {
                listOfNotNull(byId[custom.uniqueId])
            }
        if (matched.isNotEmpty()) {
            matched.forEach { it.merge(custom) }
        } else if (!custom.uniqueId.endsWith("::regex")) {
            extra += custom
            byId[custom.uniqueId] = custom
        }
    }
    return libraries + extra
}

internal fun Library.merge(with: Library) {
    with.name?.takeIf { it.isNotBlank() }?.let { name = it }
    with.description?.takeIf { it.isNotBlank() }?.let { description = it }
    with.website?.takeIf { it.isNotBlank() }?.let { website = it }
    if (organization == null) organization = with.organization
    if (scm == null) scm = with.scm
    val merged = developers.toMutableList()
    with.developers.forEach { dev ->
        val i = merged.indexOfFirst { it.name == dev.name }
        if (i >= 0) merged[i] = merged[i].copy(organizationUrl = dev.organizationUrl) else merged += dev
    }
    developers = merged
    licenses =
        LinkedHashSet<String>().also {
            it.addAll(with.licenses)
            it.addAll(licenses)
        }
}

private fun readJsonFiles(dir: Path): List<JsonObject> = if (!dir.isDirectory()) {
    emptyList()
} else {
    dir.listDirectoryEntries()
        .filter { it.extension == "json" }
        .sortedBy { it.name }
        .map { Json.parseToJsonElement(it.readText()).jsonObject }
}

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

internal fun readLicenses(configDir: Path): List<License> = readJsonFiles(configDir.resolve("licenses")).map { c ->
    License(
        c.str("name") ?: error("a license definition has no name"),
        c.str("url"),
        c.str("year"),
        c.str("content"),
    )
        .also {
            it.spdxId = c.str("spdxId")
            it.internalHash = c.str("hash")
        }
}

internal fun readLibraries(configDir: Path): List<Library> = readJsonFiles(configDir.resolve("libraries")).map { c ->
    Library(
        uniqueId = c.str("uniqueId") ?: error("a library definition has no uniqueId"),
        artifactVersion = c.str("artifactVersion"),
        name = c.str("name"),
        description = c.str("description"),
        website = c.str("website"),
        developers =
        (c["developers"] as? JsonArray).orEmpty().map {
            PomDeveloper(it.jsonObject.str("name"), it.jsonObject.str("organisationUrl"))
        },
        organization =
        (c["organization"] as? JsonObject)?.let { PomOrganization(it.str("name") ?: "", it.str("url")) },
        scm =
        (c["scm"] as? JsonObject)?.let {
            PomScm(it.str("connection"), it.str("developerConnection"), it.str("url"))
        },
        licenses = (c["licenses"] as? JsonArray).orEmpty().mapTo(LinkedHashSet()) { it.jsonPrimitive.content },
    )
}
