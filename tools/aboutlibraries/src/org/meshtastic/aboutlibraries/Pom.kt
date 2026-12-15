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

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.io.path.exists
import kotlin.io.path.inputStream

data class Coordinates(val group: String, val artifact: String, val version: String) {
    val id: String
        get() = "$group:$artifact"

    override fun toString() = "$group:$artifact:$version"
}

data class PomLicense(val name: String?, val url: String?)

data class PomDeveloper(val name: String?, val organizationUrl: String?)

data class PomOrganization(val name: String?, val url: String?)

data class PomScm(val connection: String?, val developerConnection: String?, val url: String?)

/** The elements of a POM exactly as written; `${...}` placeholders and inheritance are not applied. */
data class RawPom(
    val groupId: String?,
    val artifactId: String?,
    val version: String?,
    val parent: Coordinates?,
    val name: String?,
    val description: String?,
    val url: String?,
    val licenses: List<PomLicense>,
    val developers: List<PomDeveloper>,
    val organization: PomOrganization?,
    val scm: PomScm?,
    val properties: Map<String, String>,
)

/** The metadata AboutLibraries reads from a POM after Maven's parent inheritance. */
data class EffectivePom(
    val coordinates: Coordinates,
    val name: String?,
    val description: String?,
    val url: String?,
    val licenses: List<PomLicense>,
    val developers: List<PomDeveloper>,
    val organization: PomOrganization?,
    val scm: PomScm?,
)

private val dbFactory =
    DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        // POMs are untrusted input: no DTDs, no external entities.
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", false)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        isXIncludeAware = false
        isExpandEntityReferences = false
    }

private fun Element.child(name: String): Element? {
    var n: Node? = firstChild
    while (n != null) {
        if (n is Element && n.tagName == name) return n
        n = n.nextSibling
    }
    return null
}

private fun Element.children(name: String): List<Element> = buildList {
    var n: Node? = firstChild
    while (n != null) {
        if (n is Element && n.tagName == name) add(n)
        n = n.nextSibling
    }
}

private fun Element.text(name: String): String? = child(name)?.textContent?.trim()

fun parseRawPom(xml: java.io.InputStream): RawPom {
    val root = xml.use { dbFactory.newDocumentBuilder().parse(it).documentElement }
    val parent =
        root.child("parent")?.let {
            val g = it.text("groupId")
            val a = it.text("artifactId")
            val v = it.text("version")
            if (g != null && a != null && v != null) Coordinates(g, a, v) else null
        }
    val properties =
        root
            .child("properties")
            ?.let { props ->
                buildMap {
                    var n: Node? = props.firstChild
                    while (n != null) {
                        if (n is Element) put(n.tagName, n.textContent.trim())
                        n = n.nextSibling
                    }
                }
            }
            .orEmpty()
    return RawPom(
        groupId = root.text("groupId"),
        artifactId = root.text("artifactId"),
        version = root.text("version"),
        parent = parent,
        name = root.text("name"),
        description = root.text("description"),
        url = root.text("url"),
        licenses =
        root.child("licenses")?.children("license")?.map { PomLicense(it.text("name"), it.text("url")) }.orEmpty(),
        developers =
        root
            .child("developers")
            ?.children("developer")
            ?.map { PomDeveloper(it.text("name"), it.text("organizationUrl")) }
            .orEmpty(),
        organization = root.child("organization")?.let { PomOrganization(it.text("name"), it.text("url")) },
        scm = root.child("scm")?.let { PomScm(it.text("connection"), it.text("developerConnection"), it.text("url")) },
        properties = properties,
    )
}

/**
 * Reads POMs from a Maven repository layout (`group/path/artifact/version/artifact-version.pom`), the shape of the
 * Toolchain's `.m2.cache`. A POM that is not present reads as an empty one, as the Gradle plugin's synthetic parent
 * does, so a missing parent never fails the build.
 */
class PomRepository(private val root: Path, private val remotes: List<String> = emptyList()) {
    private val raw = HashMap<Coordinates, RawPom?>()

    fun pomPath(c: Coordinates): Path = artifactDir(c).resolve("${c.artifact}-${c.version}.pom")

    fun moduleMetadataPath(c: Coordinates): Path = artifactDir(c).resolve("${c.artifact}-${c.version}.module")

    private fun artifactDir(c: Coordinates): Path =
        c.group.split('.').fold(root) { p, s -> p.resolve(s) }.resolve(c.artifact).resolve(c.version)

    fun rawPom(c: Coordinates): RawPom? =
        raw.getOrPut(c) { pomPath(c).takeIf { it.exists() }?.let { parseRawPom(it.inputStream()) } }

    private val fetched = HashMap<Coordinates, RawPom?>()

    /**
     * [rawPom], else the POM from a remote: for a dependency itself, never a parent (its absence is part of the
     * committed output) or a guessed root.
     */
    private fun pomOrFetch(c: Coordinates): RawPom? =
        rawPom(c) ?: fetched.getOrPut(c) { fetchPom(c)?.let { parseRawPom(it.byteInputStream()) } }

    /** A POM the Toolchain never cached (it resolves some artifacts from Gradle module metadata alone). */
    private fun fetchPom(c: Coordinates): String? = remotes.firstNotNullOfOrNull { base ->
        val path = c.group.replace('.', '/') + "/${c.artifact}/${c.version}/${c.artifact}-${c.version}.pom"
        runCatching {
            val request = HttpRequest.newBuilder(URI.create("${base.trimEnd('/')}/$path")).GET().build()
            http.send(request, HttpResponse.BodyHandlers.ofString()).takeIf { it.statusCode() == HTTP_OK }?.body()
        }
            .getOrNull()
    }

    private val http: HttpClient by lazy { HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build() }

    /** Maven's effective model for the fields AboutLibraries reads, or null when [c] has no POM here. */
    fun effectivePom(c: Coordinates): EffectivePom? {
        val own = pomOrFetch(c) ?: return null
        return effective(c, own, ancestors(own))
    }

    /** Parent POMs from the nearest up, stopping at the first one missing from the repository or already seen. */
    private fun ancestors(start: RawPom): List<RawPom> {
        val out = ArrayList<RawPom>()
        val seen = HashSet<Coordinates>()
        var next = start.parent?.takeIf { seen.add(it) }?.let { rawPom(it) }
        while (next != null) {
            out += next
            next = next.parent?.takeIf { seen.add(it) }?.let { rawPom(it) }
        }
        return out
    }

    private fun effective(c: Coordinates, own: RawPom, parents: List<RawPom>): EffectivePom {
        val chain = listOf(own) + parents
        val groupId = chain.firstNotNullOfOrNull { it.groupId } ?: c.group
        val version = chain.firstNotNullOfOrNull { it.version } ?: c.version
        val artifactId = own.artifactId ?: c.artifact
        val props = properties(own, parents, Coordinates(groupId, artifactId, version))

        fun String?.i(): String? = this?.let { interpolate(it, props) }

        // A name or description missing from the child falls back to the nearest parent's, as AboutLibraries does.
        fun firstOf(pick: (RawPom) -> String?): String? =
            pick(own)?.takeIf { it.isNotEmpty() } ?: parents.firstOrNull()?.let(pick)?.takeIf { it.isNotEmpty() }

        // Maven does not inherit a child's missing licenses or developers piecemeal: the nearest non-empty list wins.
        fun <T> nearest(pick: (RawPom) -> List<T>): List<T> =
            chain.firstOrNull { pick(it).isNotEmpty() }?.let(pick).orEmpty()

        val scm = inherited(own, parents) { it.scm }?.let { (s, hops) -> s.appendingArtifactIds(hops) }
        val url =
            inherited(own, parents) { it.url }?.let { (u, hops) -> hops.fold(u) { acc, id -> appendPath(acc, id) } }
        return EffectivePom(
            coordinates = Coordinates(groupId, artifactId, version),
            name = firstOf { it.name }.i(),
            description = firstOf { it.description }.i(),
            url = url.i(),
            licenses = nearest { it.licenses }.map { PomLicense(it.name.i(), it.url.i()) },
            developers = nearest { it.developers }.map { PomDeveloper(it.name.i(), it.organizationUrl.i()) },
            organization =
            chain.firstNotNullOfOrNull { it.organization }?.let { PomOrganization(it.name.i(), it.url.i()) },
            scm = scm?.let { PomScm(it.connection.i(), it.developerConnection.i(), it.url.i()) },
        )
    }

    private fun properties(own: RawPom, parents: List<RawPom>, c: Coordinates): Map<String, String> {
        val props = HashMap<String, String>()
        (listOf(own) + parents).asReversed().forEach { props.putAll(it.properties) }
        for (prefix in listOf("project", "pom")) {
            props["$prefix.groupId"] = c.group
            props["$prefix.artifactId"] = c.artifact
            props["$prefix.version"] = c.version
        }
        own.parent?.let {
            props["project.parent.groupId"] = it.group
            props["project.parent.artifactId"] = it.artifact
            props["project.parent.version"] = it.version
        }
        return props
    }
}

/**
 * The value [pick] finds on [own] or its nearest ancestor, with the artifactIds of the POMs below the one that set it
 * (nearest the parent first), which Maven appends to an inherited url.
 */
private fun <T> inherited(own: RawPom, parents: List<RawPom>, pick: (RawPom) -> T?): Pair<T, List<String>>? {
    val i = if (pick(own) != null) -1 else parents.indexOfFirst { pick(it) != null }
    val source = if (i < 0) own.takeIf { pick(it) != null } else parents[i]
    val value = source?.let(pick) ?: return null
    val below = if (i < 0) emptyList() else (listOf(own) + parents.take(i)).map { it.artifactId.orEmpty() }.asReversed()
    return value to below
}

private fun PomScm.appendingArtifactIds(ids: List<String>): PomScm {
    fun app(v: String?) = v?.let { ids.fold(it) { acc, id -> appendPath(acc, id) } }
    return PomScm(app(connection), app(developerConnection), app(url))
}

/** Maven's path adjustment: a parent url that ends in a slash gives a child url that does. */
private fun appendPath(base: String, segment: String): String = when {
    segment.isEmpty() -> base
    base.endsWith("/") -> "$base$segment/"
    else -> "$base/$segment"
}

private val placeholder = Regex("""\$\{([^}]+)}""")

private const val MAX_INTERPOLATION_PASSES = 5
private const val HTTP_OK = 200

fun interpolate(value: String, props: Map<String, String>): String {
    var current = value
    repeat(MAX_INTERPOLATION_PASSES) {
        val next = placeholder.replace(current) { m -> props[m.groupValues[1]] ?: m.value }
        if (next == current) return next
        current = next
    }
    return current
}
