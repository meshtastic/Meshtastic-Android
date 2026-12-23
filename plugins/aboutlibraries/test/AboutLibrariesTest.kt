// SPDX-License-Identifier: GPL-3.0-or-later
package org.meshtastic.toolchain.aboutlibraries

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val APACHE =
    """<license><name>The Apache Software License, Version 2.0</name><url>https://www.apache.org/licenses/LICENSE-2.0.txt</url></license>"""

class AboutLibrariesTest {
    private val root: Path = createTempDirectory("m2").also { it.toFile().deleteOnExit() }
    private val repo = PomRepository(root)

    private fun pom(g: String, a: String, v: String, body: String, parent: Coordinates? = null) {
        val dir = g.split('.').fold(root) { p, s -> p.resolve(s) }.resolve(a).resolve(v).createDirectories()
        val parentXml =
            parent
                ?.let {
                    "<parent><groupId>${it.group}</groupId><artifactId>${it.artifact}</artifactId><version>${it.version}</version></parent>"
                }
                .orEmpty()
        dir.resolve("$a-$v.pom")
            .writeText(
                """<?xml version="1.0"?><project>$parentXml<groupId>$g</groupId><artifactId>$a</artifactId><version>$v</version>$body</project>""",
            )
    }

    private fun module(g: String, a: String, v: String, redirectsTo: String) {
        val dir = g.split('.').fold(root) { p, s -> p.resolve(s) }.resolve(a).resolve(v).createDirectories()
        dir.resolve("$a-$v.module")
            .writeText(
                """{"formatVersion":"1.1","variants":[{"name":"x","available-at":{"url":"../../$redirectsTo/$v/$redirectsTo-$v.module","group":"$g","module":"$redirectsTo","version":"$v"}}]}""",
            )
    }

    @Test
    fun `a child without licenses inherits the parent's, but not its name`() {
        pom(
            "org.x",
            "parent",
            "1",
            "<name>Parent</name><licenses>$APACHE</licenses><developers><developer><name>Dev</name></developer></developers>",
        )
        pom("org.x", "child", "1", "<name>Child</name>", parent = Coordinates("org.x", "parent", "1"))
        val eff = assertNotNull(repo.effectivePom(Coordinates("org.x", "child", "1")))
        assertEquals("Child", eff.name)
        assertEquals(listOf("The Apache Software License, Version 2.0"), eff.licenses.map { it.name })
        assertEquals(listOf("Dev"), eff.developers.map { it.name })
    }

    @Test
    fun `a child's own licenses replace the parent's rather than adding to them`() {
        pom("org.x", "parent", "1", "<licenses>$APACHE</licenses>")
        pom(
            "org.x",
            "child",
            "1",
            "<licenses><license><name>MIT License</name></license></licenses>",
            Coordinates("org.x", "parent", "1"),
        )
        val eff = assertNotNull(repo.effectivePom(Coordinates("org.x", "child", "1")))
        assertEquals(listOf("MIT License"), eff.licenses.map { it.name })
    }

    @Test
    fun `licenses come through a grandparent`() {
        pom("org.x", "grand", "1", "<licenses>$APACHE</licenses>")
        pom("org.x", "parent", "1", "", Coordinates("org.x", "grand", "1"))
        pom("org.x", "child", "1", "", Coordinates("org.x", "parent", "1"))
        val eff = assertNotNull(repo.effectivePom(Coordinates("org.x", "child", "1")))
        assertEquals(1, eff.licenses.size)
    }

    @Test
    fun `a name and description missing from the child fall back to the parent's`() {
        pom("org.x", "parent", "1", "<name>Parent name</name><description>Parent description</description>")
        pom("org.x", "child", "1", "", Coordinates("org.x", "parent", "1"))
        val eff = assertNotNull(repo.effectivePom(Coordinates("org.x", "child", "1")))
        assertEquals("Parent name", eff.name)
        assertEquals("Parent description", eff.description)
    }

    @Test
    fun `an inherited url and scm get the child artifactId appended`() {
        pom(
            "org.x",
            "parent",
            "1",
            "<url>https://example.org/project</url><scm><url>https://github.com/x/y</url><connection>scm:git:https://github.com/x/y</connection></scm>",
        )
        pom("org.x", "child", "1", "", Coordinates("org.x", "parent", "1"))
        val eff = assertNotNull(repo.effectivePom(Coordinates("org.x", "child", "1")))
        assertEquals("https://example.org/project/child", eff.url)
        assertEquals("https://github.com/x/y/child", eff.scm?.url)
        assertEquals("scm:git:https://github.com/x/y/child", eff.scm?.connection)
    }

    @Test
    fun `a parent url with a trailing slash gives the inherited url one`() {
        pom("org.x", "parent", "1", "<scm><url>https://github.com/x/y/</url></scm>")
        pom("org.x", "child", "1", "", Coordinates("org.x", "parent", "1"))
        assertEquals("https://github.com/x/y/child/", repo.effectivePom(Coordinates("org.x", "child", "1"))?.scm?.url)
    }

    @Test
    fun `a library whose licenses cannot be read is an error, and a config definition fixes it`() {
        pom("org.x", "child", "1", "<name>Child</name>", Coordinates("org.x", "gone", "1"))
        val cs = listOf(Coordinates("org.x", "child", "1"))
        assertEquals(1, generate(cs, repo, null).errors.size)
        val config = root.resolve("config").also { it.resolve("libraries").createDirectories() }
        config.resolve("libraries/child.json").writeText("""{"uniqueId":"org.x:child","licenses":["Apache-2.0"]}""")
        assertTrue(generate(cs, repo, config).errors.isEmpty())
    }

    @Test
    fun `an artifact with no POM in the cache is an error and not silently left out`() {
        val out = generate(listOf(Coordinates("org.x", "absent", "1")), repo, null)
        assertTrue(out.errors.any { "no POM" in it }, out.errors.toString())
    }

    @Test
    fun `project and property placeholders are filled in`() {
        pom("org.x", "parent", "1", "<properties><site>https://site.example</site></properties>")
        pom(
            "org.x",
            "child",
            "2",
            "<name>\${project.groupId}:\${project.artifactId}</name><url>\${site}/\${project.version}</url>",
            Coordinates("org.x", "parent", "1"),
        )
        val eff = assertNotNull(repo.effectivePom(Coordinates("org.x", "child", "2")))
        assertEquals("org.x:child", eff.name)
        assertEquals("https://site.example/2", eff.url)
    }

    @Test
    fun `a parent missing from the cache does not fail the child`() {
        pom("org.x", "child", "1", "<name>Child</name>", Coordinates("org.x", "gone", "1"))
        val eff = assertNotNull(repo.effectivePom(Coordinates("org.x", "child", "1")))
        assertEquals("Child", eff.name)
        assertTrue(eff.licenses.isEmpty())
        assertNull(repo.effectivePom(Coordinates("org.x", "absent", "1")))
    }

    @Test
    fun `license names map to the SPDX ids AboutLibraries maps them to`() {
        assertEquals("Apache-2.0", License("The Apache Software License, Version 2.0", null).spdxId)
        assertEquals("Apache-2.0", License("Whatever", "https://www.apache.org/licenses/LICENSE-2.0.txt").spdxId)
        assertEquals("MIT", License("MIT License", null).spdxId)
        assertEquals("BSD-3-Clause", License("New BSD License", null).spdxId)
        assertEquals("EPL-2.0", License("x", "https://www.eclipse.org/legal/epl-v20.html").spdxId)
        assertNull(License("Bouncy Castle Licence", "https://www.bouncycastle.org/licence.html").spdxId)
    }

    @Test
    fun `a license without an SPDX id is keyed by an md5 of its fields, as the Gradle plugin keyed it`() {
        // The key AboutLibraries 15.3.0 gave this license in the Gradle-generated output.
        val bc = License("Bouncy Castle Licence", "https://www.bouncycastle.org/licence.html")
        assertEquals("73252b46f36df25ef51a7994de439aea", bc.hash)
    }

    @Test
    fun `a platform artifact maps to the root whose module metadata redirects to it`() {
        pom("androidx.x", "lib", "1", "")
        module("androidx.x", "lib", "1", "lib-android")
        pom("androidx.x", "lib-android", "1", "")
        pom("androidx.x", "unrelated", "1", "")
        pom("androidx.x", "unrelated-android", "1", "")
        assertEquals(
            Coordinates("androidx.x", "lib", "1"),
            platformRoot(Coordinates("androidx.x", "lib-android", "1"), repo),
        )
        assertNull(platformRoot(Coordinates("androidx.x", "unrelated-android", "1"), repo))
    }

    @Test
    fun `a library and its platform artifact come out as one entry under the root id`() {
        pom("androidx.x", "lib", "1", "<name>Lib</name><licenses>$APACHE</licenses>")
        module("androidx.x", "lib", "1", "lib-android")
        pom("androidx.x", "lib-android", "1", "<name>Lib</name><licenses>$APACHE</licenses>")
        val out = generate(listOf(Coordinates("androidx.x", "lib-android", "1")), repo, null)
        assertEquals(listOf("androidx.x:lib"), out.libraries.map { it.uniqueId })
    }

    @Test
    fun `two artifacts of a group sharing a name stay apart when neither redirects to the other`() {
        pom("org.x", "a", "1", "<name>Same</name>")
        pom("org.x", "b", "1", "<name>Same</name>")
        val out = generate(listOf(Coordinates("org.x", "a", "1"), Coordinates("org.x", "b", "1")), repo, null)
        assertEquals(listOf("org.x:a", "org.x:b"), out.libraries.map { it.uniqueId })
    }

    @Test
    fun `config license text fills in the text of a mapped license and a config library is added`() {
        pom("org.x", "a", "1", "<name>A</name><licenses>$APACHE</licenses>")
        val config =
            root.resolve("config").also {
                it.resolve("licenses").createDirectories()
                it.resolve("libraries").createDirectories()
            }
        config
            .resolve("licenses/Apache-2.0.json")
            .writeText(
                """{"name":"Apache License, Version 2.0","url":"https://spdx.org/licenses/Apache-2.0.html","hash":"Apache-2.0","content":"TEXT"}""",
            )
        config
            .resolve("libraries/font.json")
            .writeText(
                """{"uniqueId":"com.example:font","artifactVersion":"1","name":"Font","licenses":["Apache-2.0"]}""",
            )
        val out = generate(listOf(Coordinates("org.x", "a", "1")), repo, config)
        val doc = Json.parseToJsonElement(out.json).jsonObject
        assertEquals(
            listOf("com.example:font", "org.x:a"),
            doc["libraries"]!!.jsonArray.map { it.jsonObject["uniqueId"]!!.jsonPrimitive.content },
        )
        val apache = doc["licenses"]!!.jsonObject["Apache-2.0"]!!.jsonObject
        assertEquals("TEXT", apache["content"]!!.jsonPrimitive.content)
        assertEquals("Apache License, Version 2.0", apache["name"]!!.jsonPrimitive.content)
        assertTrue(out.warnings.isEmpty(), out.warnings.toString())
    }

    @Test
    fun `a license with no text is reported`() {
        pom("org.x", "a", "1", "<licenses>$APACHE</licenses>")
        val out = generate(listOf(Coordinates("org.x", "a", "1")), repo, null)
        assertTrue(out.warnings.any { "no text" in it }, out.warnings.toString())
    }

    @Test
    fun `the output does not depend on the order of the input`() {
        pom("org.x", "a", "1", "<name>A</name><licenses>$APACHE</licenses>")
        pom("org.x", "b", "1", "<name>B</name>")
        val cs = listOf(Coordinates("org.x", "a", "1"), Coordinates("org.x", "b", "1"))
        assertEquals(generate(cs, repo, null).json, generate(cs.reversed(), repo, null).json)
    }

    @Test
    fun `a dependency tree gives the resolved version of each artifact and skips constraints and module nodes`() {
        val tree =
            listOf(
                "Dependencies of module app:",
                "",
                "Module app",
                "│ - scope = RUNTIME",
                "│ - platforms = [android]",
                "├─── app:main:dev.zacsweers.metro:runtime:1.6.1",
                "│    ╰─── dev.zacsweers.metro:runtime:1.6.1",
                "│         ╰─── org.jetbrains.kotlin:kotlin-stdlib:2.3.0 -> 2.5.0",
                "│              ├─── org.jetbrains:annotations:13.0 -> 26.1.0",
                "│              ╰─── org.jetbrains.kotlin:kotlin-stdlib-common:2.5.0 (c)",
                "├─── Module lib",
                "│    ├─── common:android:co.touchlab:kermit:2.2.1",
                "│    ╰─── org.jetbrains.kotlin:kotlin-stdlib:2.5.0 (*)",
                "├─── app:main:org.jetbrains.kotlinx:kotlinx-serialization-core:1.13.0, implicit (because Kotlinx Serialization is enabled)",
                "├─── app:main:com.google.firebase:firebase-ai:unspecified",
                "│    ╰─── com.google.firebase:firebase-ai:unspecified -> 18.3.0",
            )
                .joinToString("\n")
        assertEquals(
            setOf(
                Coordinates("dev.zacsweers.metro", "runtime", "1.6.1"),
                Coordinates("org.jetbrains.kotlin", "kotlin-stdlib", "2.5.0"),
                Coordinates("org.jetbrains", "annotations", "26.1.0"),
                Coordinates("co.touchlab", "kermit", "2.2.1"),
                Coordinates("org.jetbrains.kotlinx", "kotlinx-serialization-core", "1.13.0"),
                Coordinates("com.google.firebase", "firebase-ai", "18.3.0"),
            ),
            parseDependencyTree(tree),
        )
    }

    @Test
    fun `a declared dependency that resolution upgrades is listed once at its resolved version`() {
        val tree = listOf("├─── app:main:com.example:lib:1.0", "│    ╰─── com.example:lib:1.0 -> 2.0").joinToString("\n")
        assertEquals(setOf(Coordinates("com.example", "lib", "2.0")), parseDependencyTree(tree))
    }

    @Test
    fun `a classifier is not read as the version`() {
        val tree =
            listOf(
                "├─── app:main:org.lwjgl:lwjgl:3.4.2:natives-linux",
                "│    ╰─── org.lwjgl:lwjgl-opengl:3.4.2:natives-linux-arm64",
            )
                .joinToString("\n")
        assertEquals(
            setOf(Coordinates("org.lwjgl", "lwjgl", "3.4.2"), Coordinates("org.lwjgl", "lwjgl-opengl", "3.4.2")),
            parseDependencyTree(tree),
        )
    }

    @Test
    fun `only Compose Desktop's per-host runtime is mapped to one host`() {
        val tree =
            listOf(
                "├─── org.jetbrains.compose.desktop:desktop-jvm-linux-x64:1.13.0",
                "├─── com.acme:desktop-jvm-linux-x64:1.0",
            )
                .joinToString("\n")
        assertEquals(
            setOf(
                Coordinates("org.jetbrains.compose.desktop", "desktop-jvm-macos-arm64", "1.13.0"),
                Coordinates("com.acme", "desktop-jvm-linux-x64", "1.0"),
            ),
            parseDependencyTree(tree),
        )
    }

    @Test
    fun `a build warning source location in the output is not a dependency`() {
        val tree =
            listOf(
                "    ╭─ WARNING: Android signing enabled, but keystore.properties does not exist",
                "    │ → android-app.module-template.yaml:118:14",
                "    │",
                "├─── dev.zacsweers.metro:runtime:1.6.1",
            )
                .joinToString("\n")
        assertEquals(setOf(Coordinates("dev.zacsweers.metro", "runtime", "1.6.1")), parseDependencyTree(tree))
    }

    @Test
    fun `the compose desktop runtime of any host reads as one artifact`() {
        val tree = "├─── org.jetbrains.compose.desktop:desktop-jvm-linux-x64:1.13.0"
        assertEquals(
            setOf(Coordinates("org.jetbrains.compose.desktop", "desktop-jvm-macos-arm64", "1.13.0")),
            parseDependencyTree(tree),
        )
    }
}
