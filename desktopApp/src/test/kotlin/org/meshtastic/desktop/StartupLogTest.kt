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
package org.meshtastic.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StartupLogTest {
    private val dir = Files.createTempDirectory("startupLogTest").toFile()
    private val file = File(dir, STARTUP_LOG_NAME)

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `a failed launch leaves its steps in order and the cause`() {
        val log = StartupLog(file)
        log.start()
        log.step("services created")
        log.fail(IllegalStateException("wrapper", UnsatisfiedLinkError("Access is denied")))

        val lines = file.readLines()
        assertEquals(listOf("services created", "failed"), lines.drop(1).take(2).map { it.substringAfter(" ms: ") })
        assertContains(file.readText(), "Caused by: java.lang.UnsatisfiedLinkError: Access is denied")
    }

    @Test
    fun `a new launch drops the previous launch's steps`() {
        StartupLog(file).apply { start() }.step("previous launch")

        StartupLog(file).start()

        assertFalse("previous launch" in file.readText())
    }

    @Test
    fun `an unwritable log does not stop the app from starting`() {
        val log = StartupLog(File(dir, STARTUP_LOG_NAME).apply { mkdir() })

        log.start()
        log.step("services created")
    }

    @Test
    fun `a data directory that does not exist yet still gets a log`() {
        val log = StartupLog(File(dir, "new/$STARTUP_LOG_NAME"))

        log.start()

        assertContains(log.file.readText(), "Meshtastic Desktop")
    }
}
