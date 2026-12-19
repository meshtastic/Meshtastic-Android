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
package org.meshtastic.desktop.power

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopScreenWakeLockTest {
    private var started = 0
    private var released = 0
    private val lock = DesktopScreenWakeLock {
        started++
        AutoCloseable { released++ }
    }

    @Test
    fun `overlapping holders share one hold that ends with the last`() {
        val first = lock.acquire()
        val second = lock.acquire()
        first.close()

        assertEquals(1 to 0, started to released)

        second.close()

        assertEquals(1 to 1, started to released)
    }

    @Test
    fun `closing a handle twice releases it once`() {
        val first = lock.acquire()
        val second = lock.acquire()
        first.close()
        first.close()

        assertEquals(0, released)

        second.close()
        lock.acquire()

        assertEquals(2 to 1, started to released)
    }

    @Test
    fun `a GNOME session listed among others gets the GNOME session inhibitor`() {
        assertEquals("gnome-session-inhibit", linuxInhibitCommand("ubuntu:GNOME", "42").first())
        assertEquals("systemd-inhibit", linuxInhibitCommand("sway", "42").first())
    }
}
