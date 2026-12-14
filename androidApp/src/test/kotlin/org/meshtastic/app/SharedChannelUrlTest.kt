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
package org.meshtastic.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SharedChannelUrlTest {

    @Test
    fun `shared text that is only a channel link goes to the channel import`() {
        val link = "https://meshtastic.org/e/#CgMSAQESBggBQANIAQ"

        assertEquals(link, sharedChannelUrl(link).toString())
        assertEquals(link, sharedChannelUrl("  $link\n").toString())
    }

    @Test
    fun `other shared text stays a message`() {
        val texts =
            listOf(
                "camp & ridge #4",
                "join us https://meshtastic.org/e/#CgMSAQESBggBQANIAQ",
                "https://meshtastic.org/e/#!!!!",
                "https://meshtastic.org/v/#CgMSAQESBggBQANIAQ",
            )

        texts.forEach { assertNull(sharedChannelUrl(it), it) }
    }
}
