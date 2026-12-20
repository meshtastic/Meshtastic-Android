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
package org.meshtastic.feature.messaging

import kotlin.test.Test
import kotlin.test.assertEquals

class DictatedTextTest {
    @Test
    fun `dictation into an empty field is the transcript alone`() {
        assertEquals("hello mesh", dictatedText("", "hello mesh"))
    }

    @Test
    fun `dictation after typed text is separated by one space`() {
        assertEquals("Hi there", dictatedText("Hi", "there"))
    }

    @Test
    fun `dictation after trailing whitespace adds no second space`() {
        assertEquals("Hi there", dictatedText("Hi ", "there"))
        assertEquals("Hi\nthere", dictatedText("Hi\n", "there"))
    }

    @Test
    fun `an empty partial result leaves the typed text untouched`() {
        assertEquals("Hi", dictatedText("Hi", ""))
    }
}
