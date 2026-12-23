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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrowserUrlTest {

    @Test
    fun `a web link that any app may open is a browser link`() {
        listOf("https://meshtastic.org/docs", "http://example.org", "HTTPS://example.org").forEach { url ->
            assertEquals(url, browserUrl(Intent.ACTION_VIEW, url, targetsApp = false))
        }
    }

    @Test
    fun `an intent for the app itself or another kind of target still starts`() {
        assertNull(browserUrl(Intent.ACTION_VIEW, "https://meshtastic.org/e/#abc", targetsApp = true))
        assertNull(browserUrl(Intent.ACTION_VIEW, "geo:0,0?q=1,2", targetsApp = false))
        assertNull(browserUrl(Intent.ACTION_SEND, "https://example.org", targetsApp = false))
        assertNull(browserUrl("android.settings.SETTINGS", null, targetsApp = false))
    }
}
