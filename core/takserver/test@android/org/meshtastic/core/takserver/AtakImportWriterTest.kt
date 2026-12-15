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
package org.meshtastic.core.takserver

import co.touchlab.kermit.Severity
import org.meshtastic.core.testing.support.CapturingLogWriter
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AtakImportWriterTest {

    private class FakeSharedDownloads : SharedDownloads {
        class Row(
            val name: String,
            val marker: String?,
            var pending: Boolean,
            var bytes: ByteArray = byteArrayOf(),
            var owned: Boolean = true,
        )

        val rows = linkedMapOf<String, Row>()
        var failPublishWith: RuntimeException? = null
        var refuseInsert = false
        var touched = false
        private var nextId = 1

        override fun findOwned(marker: String, name: String): String? {
            touched = true
            return rows.entries
                .firstOrNull { (_, row) -> row.owned && !row.pending && (row.marker == marker || row.name == name) }
                ?.key
        }

        override fun insertPending(name: String, marker: String): String? {
            touched = true
            if (refuseInsert) return null
            val taken = rows.values.map { it.name }.toSet()
            val stem = name.substringBeforeLast('.')
            val unique =
                generateSequence(0) { it + 1 }
                    .map { if (it == 0) name else "$stem ($it)${name.substring(stem.length)}" }
                    .first { it !in taken }
            return "row-${nextId++}".also { rows[it] = Row(unique, marker, pending = true) }
        }

        override fun write(entry: String, mode: String, bytes: ByteArray) {
            touched = true
            val row = getValue(entry)
            row.bytes = if (mode == "wt") bytes else bytes + row.bytes.drop(bytes.size)
        }

        override fun publish(entry: String) {
            failPublishWith?.let { throw it }
            getValue(entry).pending = false
        }

        override fun discard(entry: String) {
            rows.remove(entry)
        }

        fun reinstall() = rows.values.forEach { it.owned = false }

        fun seed(name: String) {
            rows["row-${nextId++}"] = Row(name, marker = null, pending = false)
        }

        private fun getValue(entry: String) = rows.getValue(entry)
    }

    private val downloads = FakeSharedDownloads()
    private lateinit var appDir: File
    private lateinit var logs: CapturingLogWriter

    @BeforeTest
    fun setUp() {
        appDir = Files.createTempDirectory("atak-downloads").toFile()
        logs = CapturingLogWriter.install()
    }

    @AfterTest
    fun tearDown() {
        CapturingLogWriter.uninstall()
        appDir.deleteRecursively()
    }

    private fun writer(sdkInt: Int, dir: File? = appDir) =
        AtakImportWriter(sdkInt = sdkInt, sharedDownloads = lazy { downloads }, appDownloadsDir = { dir })

    @Test
    fun `saving the same route again replaces the earlier file`() {
        val writer = writer(34)

        assertTrue(writer.writeToImportDir("route-1.zip", byteArrayOf(1, 2, 3)))
        assertTrue(writer.writeToImportDir("route-1.zip", byteArrayOf(9)))

        assertContentEquals(byteArrayOf(9), downloads.rows.values.single().bytes)
    }

    @Test
    fun `after a reinstall every update of a route replaces one new copy`() {
        val writer = writer(34)
        assertTrue(writer.writeToImportDir("route-1.zip", byteArrayOf(1)))

        downloads.reinstall()
        assertTrue(writer.writeToImportDir("route-1.zip", byteArrayOf(2)))
        assertTrue(writer.writeToImportDir("route-1.zip", byteArrayOf(3)))

        assertEquals(listOf("route-1.zip", "route-1 (1).zip"), downloads.rows.values.map { it.name })
        assertContentEquals(byteArrayOf(3), downloads.rows.values.last().bytes)
    }

    @Test
    fun `a route file saved without a marker is still replaced in place`() {
        downloads.seed("route-1.zip")

        assertTrue(writer(34).writeToImportDir("route-1.zip", byteArrayOf(9)))

        assertContentEquals(byteArrayOf(9), downloads.rows.values.single().bytes)
    }

    @Test
    fun `a first save publishes one row carrying the route marker`() {
        assertTrue(writer(34).writeToImportDir("route-1.zip", byteArrayOf(1, 2, 3)))

        val row = downloads.rows.values.single()
        assertEquals("route-1.zip", row.name)
        assertEquals("meshtastic://atak-route/route-1.zip", row.marker)
        assertFalse(row.pending)
        assertContentEquals(byteArrayOf(1, 2, 3), row.bytes)
    }

    @Test
    fun `a failed save removes its pending row`() {
        downloads.failPublishWith = IllegalStateException("provider refused the update")

        assertFalse(writer(34).writeToImportDir("route-1.zip", byteArrayOf(1, 2, 3)))

        assertTrue(downloads.rows.isEmpty(), "pending rows left behind: ${downloads.rows.keys}")
    }

    @Test
    fun `a collection that refuses to create the row fails the save`() {
        downloads.refuseInsert = true

        assertFalse(writer(34).writeToImportDir("route-1.zip", byteArrayOf(1)))
        assertEquals(1, logs.messages(Severity.Error).size)
    }

    @Test
    fun `a failed save is logged as an error without the file name`() {
        downloads.failPublishWith = IllegalStateException("provider refused the update")

        assertFalse(writer(34).writeToImportDir("route-1.zip", byteArrayOf(1, 2, 3)))

        assertEquals(1, logs.messages(Severity.Error).size, "error logs: ${logs.messages(Severity.Error)}")
        logs.assertNotLogged("route-1")
    }

    @Test
    fun `a failed save below API 29 logs neither the file name nor its path`() {
        // A directory in the file's place makes the write fail with an error that names the full path.
        check(File(appDir, "route-1.zip").mkdirs())

        assertFalse(writer(28).writeToImportDir("route-1.zip", byteArrayOf(5)))

        assertEquals(1, logs.messages(Severity.Error).size, "error logs: ${logs.messages(Severity.Error)}")
        logs.assertNotLogged("route-1", appDir.absolutePath)
    }

    @Test
    fun `a successful save logs no error`() {
        assertTrue(writer(34).writeToImportDir("route-1.zip", byteArrayOf(1, 2, 3)))

        assertEquals(emptyList(), logs.messages(Severity.Error))
    }

    @Test
    fun `saves to the app external Downloads folder below API 29`() {
        assertTrue(writer(28).writeToImportDir("route/../1.zip", byteArrayOf(5)))

        assertContentEquals(byteArrayOf(5), File(appDir, "route_.._1.zip").readBytes())
        assertFalse(downloads.touched, "shared Downloads is untouched below API 29")
    }

    @Test
    fun `from API 29 the shared Downloads collection is used and the app folder is left empty`() {
        assertTrue(writer(29).writeToImportDir("route-1.zip", byteArrayOf(5)))

        assertEquals(1, downloads.rows.size)
        assertEquals(emptyList(), appDir.list()?.toList())
    }

    @Test
    fun `an unavailable app external folder below API 29 fails the save`() {
        assertFalse(writer(28, dir = null).writeToImportDir("route-1.zip", byteArrayOf(5)))
        assertTrue(downloads.rows.isEmpty())
        assertEquals(1, logs.messages(Severity.Error).size)
    }
}
