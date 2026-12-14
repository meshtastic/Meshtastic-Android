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

import android.content.Intent
import org.meshtastic.core.common.util.CommonUri
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShareCallbackIntentTest {

    @Test
    fun `share callback intent carries the encoded message deep link`() {
        val message = "camp & ridge #4? answer=yes + backup"

        val spec = shareCallbackSpec(message)
        val data = CommonUri.parse(spec.data)

        assertEquals(Intent.ACTION_VIEW, spec.action)
        assertEquals(Intent.FLAG_ACTIVITY_SINGLE_TOP, spec.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP)
        assertEquals(message, data.getQueryParameter("message"))
        assertEquals(setOf("message"), data.getQueryParameterNames())
        assertNull(data.fragment)
    }
}
