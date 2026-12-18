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
package org.meshtastic.core.common.util

import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ShortTimeOrDateTimeTest {
    private lateinit var previous: Locale

    @BeforeTest
    fun setUp() {
        previous = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @AfterTest
    fun tearDown() {
        Locale.setDefault(previous)
    }

    @Test
    fun `within the last day only the short time is shown`() {
        val timestamp = nowMillis - 60 * 60 * 1000L

        assertEquals(DateFormatter.formatTime(timestamp), DateFormatter.formatShortTimeOrDateTime(timestamp))
    }

    @Test
    fun `older than a day shows the short date and the short time without seconds`() {
        val timestamp = nowMillis - 3 * 24 * 60 * 60 * 1000L

        val formatted = DateFormatter.formatShortTimeOrDateTime(timestamp)

        assertEquals("${DateFormatter.formatDate(timestamp)}, ${DateFormatter.formatTime(timestamp)}", formatted)
        assertNotEquals(DateFormatter.formatDateTimeShort(timestamp), formatted)
    }
}
