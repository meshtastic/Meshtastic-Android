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
package org.meshtastic.core.ui.util

import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.testing.platform.FakeFileService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WriteExportTest {

    private val uri = CommonUri.parse("file:///tmp/export.txt")

    @Test
    fun `produced bytes are written and reported as exported`() = runTest {
        val fileService = FakeFileService()

        val exported = writeExport(fileService, uri) { { sink -> sink.writeUtf8("log line") } }

        assertTrue(exported)
        assertEquals("log line", fileService.written.readUtf8())
    }

    @Test
    fun `nothing to export is reported as a failure without opening the file`() = runTest {
        val fileService = FakeFileService()

        val exported = writeExport(fileService, uri) { null }

        assertFalse(exported)
        assertEquals(0, fileService.writes)
    }

    @Test
    fun `content that throws is reported as a failure without opening the file`() = runTest {
        val fileService = FakeFileService()

        val exported = writeExport(fileService, uri) { error("log query failed") }

        assertFalse(exported)
        assertEquals(0, fileService.writes)
    }

    @Test
    fun `a failed write is reported as a failure`() = runTest {
        val fileService = FakeFileService(writeSucceeds = false)

        val exported = writeExport(fileService, uri) { { sink -> sink.writeUtf8("log line") } }

        assertFalse(exported)
        assertEquals(1, fileService.writes)
    }
}
