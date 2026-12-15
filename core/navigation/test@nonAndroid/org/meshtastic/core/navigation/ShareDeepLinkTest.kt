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
package org.meshtastic.core.navigation

import org.meshtastic.core.common.util.CommonUri
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShareDeepLinkTest {

    @Test
    fun `shared text round trips through the deep link query`() {
        val messages =
            listOf(
                "camp & ridge #4",
                "question? answer=yes + backup",
                "line one\nline two",
                "emoji 🦙 and non-Latin 北山",
            )

        messages.forEach { message ->
            val deepLink = shareMessageDeepLink(message)

            assertEquals(message, deepLink.getQueryParameter("message"))
            assertEquals(setOf("message"), deepLink.getQueryParameterNames())
            assertNull(deepLink.fragment)
            assertEquals(
                listOf(ContactsRoute.Contacts, ContactsRoute.Share(message)),
                DeepLinkRouter.route(CommonUri.parse(deepLink.toString())),
            )
        }
    }
}
