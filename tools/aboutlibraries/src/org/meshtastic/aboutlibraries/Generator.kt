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

import java.nio.file.Path

class Library(
    var uniqueId: String,
    var artifactVersion: String?,
    var name: String?,
    var description: String?,
    var website: String?,
    var developers: List<PomDeveloper>,
    var organization: PomOrganization?,
    var scm: PomScm?,
    var licenses: Set<String>,
) {
    val groupId: String
        get() = uniqueId.substringBefore(':')
}

/** [errors] are libraries that would ship without a license or POM; [warnings] are licenses with no text. */
class Generated(val json: String, val libraries: List<Library>, val warnings: List<String>, val errors: List<String>)

/** The libraries the Gradle plugin never listed: itself. */
private val skipped = setOf("com.mikepenz:aboutlibraries", "com.mikepenz:aboutlibraries-definitions")

/**
 * Builds the `aboutlibraries.json` document AboutLibraries' Gradle plugin wrote for [artifacts] (offline mode,
 * duplicates merged by group and name, licenses mapped to SPDX ids), plus the library and license definitions in
 * [configDir] (its `libraries` and `licenses` directories of JSON files). The result has no timestamp and is sorted.
 */
fun generate(artifacts: Collection<Coordinates>, repo: PomRepository, configDir: Path?): Generated {
    val warnings = ArrayList<String>()
    val errors = ArrayList<String>()
    val rootOf = HashMap<String, String>()
    val all = LinkedHashSet<Coordinates>(artifacts.sortedBy { it.toString() })
    for (c in artifacts) {
        val root = platformRoot(c, repo) ?: continue
        rootOf[c.id] = root.id
        all += root
    }

    val licenseByHash = sortedMapOf<String, License>()
    val libraries = ArrayList<Library>()
    val seen = HashSet<String>()
    for (c in all) {
        val pom = repo.effectivePom(c)
        if (pom == null) {
            errors +=
                "no POM for $c in the cache (an unfinished download?); build the app so its dependencies resolve, then run again"
        } else if (seen.add(pom.coordinates.id) && pom.coordinates.id !in skipped) {
            libraries += libraryOf(pom, licenseByHash)
        }
    }

    val withConfig = if (configDir == null) libraries else applyConfig(libraries, licenseByHash, configDir)
    val result = mergeDuplicates(withConfig, rootOf).sortedBy { it.uniqueId }
    warnings += missingTexts(result, licenseByHash)
    errors +=
        result
            .filter { it.licenses.isEmpty() }
            .map {
                "${it.uniqueId}:${it.artifactVersion} has no license (a parent POM missing from the cache?); " +
                    "define it in config/aboutlibraries/libraries/"
            }
    return Generated(render(result, licenseByHash), result, warnings, errors)
}

private fun libraryOf(pom: EffectivePom, licenseByHash: MutableMap<String, License>): Library {
    val licenses = pom.licenses.map { License(it.name ?: "", it.url) }.distinct()
    licenses.forEach { it.internalHash = it.spdxId }
    licenses.forEach { licenseByHash[it.hash] = it }
    val id = pom.coordinates.id
    return Library(
        uniqueId = id,
        artifactVersion = pom.coordinates.version.takeIf { it.isNotBlank() },
        name = fixLibraryName(id, pom.name ?: id),
        description = pom.description?.takeIf { it != "null" }?.trimIndent() ?: "",
        website = pom.url,
        developers = pom.developers.distinct(),
        organization = pom.organization,
        scm = pom.scm,
        licenses = licenses.mapTo(LinkedHashSet()) { it.hash },
    )
}

private fun missingTexts(libraries: List<Library>, licenseByHash: Map<String, License>): List<String> = libraries
    .flatMap { it.licenses }
    .distinct()
    .mapNotNull { h ->
        val lic = licenseByHash[h]
        when {
            lic == null -> "a library names license $h, which has no definition"

            lic.content.isNullOrBlank() ->
                "license `${lic.name}` (hash $h) has no text; add config/aboutlibraries/licenses/<name>.json"

            else -> null
        }
    }

private fun fixLibraryName(uniqueId: String, value: String): String = when {
    value.startsWith("Android Support Library") -> value.replace("Android Support Library", "Support")
    value.startsWith("Android Support") -> value.replace("Android Support", "Support")
    value.startsWith("org.jetbrains.kotlin:") -> value.replace("org.jetbrains.kotlin:", "")
    value == "\${project.groupId}:\${project.artifactId}" -> uniqueId
    else -> value
}.trimIndent()

/** AboutLibraries' MERGE mode with the SIMPLE rule: one library per group and name, grouped by platform root. */
private fun mergeDuplicates(libs: List<Library>, rootOf: Map<String, String>): List<Library> = libs
    .groupBy { it.groupId + it.name }
    .values
    .flatMap { sameName -> sameName.groupBy { rootOf[it.uniqueId] ?: it.uniqueId }.values }
    .map { group ->
        // The shorter name is the base library; on a tie, as with a platform artifact, the shorter id is the root.
        group.minWithOrNull(
            compareBy({ it.name?.length ?: it.description?.length ?: Int.MAX_VALUE }, { it.uniqueId.length }),
        ) ?: group.first()
    }
