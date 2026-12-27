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
package org.meshtastic.feature.settings.debugging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogcatCapturePlanTest {

    @Test
    fun `argv names the explicit buffer set threadtime format pid scoping and the line cap in order`() {
        val argv = LogcatCapturePlan.argv(pid = 4321, lineCap = 5000)

        assertEquals(
            listOf(
                "logcat",
                "-b",
                "main",
                "-b",
                "system",
                "-b",
                "crash",
                "-b",
                "events",
                "-d",
                "-v",
                "threadtime",
                "--pid=4321",
                "-t",
                "5000",
            ),
            argv,
            "the capture contract must be explicit: buffers, format, dump-once, pid scope, cap",
        )
    }

    @Test
    fun `argv carries the requested pid and line cap rather than fixed values`() {
        val argv = LogcatCapturePlan.argv(pid = 99, lineCap = 200)

        assertTrue(argv.contains("--pid=99"), "every buffer must stay scoped to the requested pid")
        assertEquals("200", argv[argv.indexOf("-t") + 1], "the capture must carry the requested line cap")
    }
}
