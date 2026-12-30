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
package org.meshtastic.core.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.MeshtasticException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActiveLinkTest {
    private fun activeLink() = ActiveLink(
        address = "xAA:BB:CC:DD:EE:FF",
        link = FakeLink("xAA:BB:CC:DD:EE:FF"),
        scope = CoroutineScope(Job()),
    )

    @Test
    fun `a baseline with no connection shows no progress`() {
        val link = activeLink()

        assertFalse(
            link.connectionProgressedAfter(link.connectionBaseline()),
            "an unconnected link has made no connection progress",
        )
    }

    @Test
    fun `a Connected observation after the baseline registers progress`() {
        val link = activeLink()
        val baseline = link.connectionBaseline()

        link.onConnectionStateObserved(ConnectionState.Connected)

        assertTrue(link.connectionProgressedAfter(baseline), "the connection after binding progresses the link")
    }

    @Test
    fun `a non-Connected observation after the baseline registers no progress`() {
        val link = activeLink()
        val baseline = link.connectionBaseline()

        link.onConnectionStateObserved(ConnectionState.Disconnected)
        link.onConnectionStateObserved(
            ConnectionState.Reconnecting(MeshtasticException.Transport("dropped"), attempt = 1),
        )

        assertFalse(
            link.connectionProgressedAfter(baseline),
            "only a Connected publication counts as connection progress",
        )
    }
}
