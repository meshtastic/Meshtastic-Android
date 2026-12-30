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
package org.meshtastic.core.konsist

import kotlin.test.Test
import kotlin.test.assertTrue

/** Desktop notification code calls the OS in process and never launches another program. */
class NotificationProcessLaunchTest {

    private val processLaunch = Regex("""\bProcessBuilder\b|\bgetRuntime\(\)|\.exec\(""")

    private val notificationFiles =
        repoFiles()
            .filterNot { it.isTestSource }
            .filter {
                "/desktop/notification/" in it.scanPath || it.scanPath.endsWith("/DesktopNotificationManager.kt")
            }

    @Test
    fun `the scan reaches the desktop notification sources`() {
        val paths = notificationFiles.map { it.scanPath }
        for (file in listOf("DesktopNotificationManager.kt", "LinuxNotificationSender.kt")) {
            assertTrue(paths.any { it.endsWith("/$file") }, "expected $file in scope; got $paths")
        }
    }

    @Test
    fun `desktop notification code launches no process`() {
        val offenders = notificationFiles.filter { processLaunch.containsMatchIn(it.text) }.map { it.scanPath }

        assertTrue(offenders.isEmpty(), "Call the platform API in process instead of launching a program: $offenders")
    }
}
