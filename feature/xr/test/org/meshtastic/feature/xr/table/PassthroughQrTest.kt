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
package org.meshtastic.feature.xr.table

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PassthroughQrTest {
    private val channel = "https://meshtastic.org/e/#CgMSAQESBggBQANIAQ"
    private val label = "meshtastic://meshtastic/connections?address=xAA:BB:CC:DD:EE:FF"

    @Test
    fun `a channel link offers to join and a radio label offers to connect`() {
        assertEquals(QrOffer.Join(channel), PassthroughQr.offerFor(channel))
        assertEquals(QrOffer.Connect(label), PassthroughQr.offerFor(label))
    }

    @Test
    fun `links without a payload and other codes offer nothing`() {
        assertNull(PassthroughQr.offerFor("https://meshtastic.org/e/"))
        assertNull(PassthroughQr.offerFor("meshtastic://meshtastic/connections?pin=123456"))
        assertNull(PassthroughQr.offerFor("https://example.com/e/#CgMSAQE"))
        assertNull(PassthroughQr.offerFor("hello"))
    }

    @Test
    fun `a taken code stays quiet while in view and offers again after it leaves`() {
        val (whileInView, kept) = PassthroughQr.next(listOf(channel), setOf(channel))
        assertNull(whileInView)
        assertEquals(setOf(channel), kept)

        val (_, afterLeaving) = PassthroughQr.next(emptyList(), kept)
        val (back, _) = PassthroughQr.next(listOf(channel), afterLeaving)
        assertEquals(QrOffer.Join(channel), back)
    }

    @Test
    fun `a taken code gives way to the next code in view`() {
        val (offer, _) = PassthroughQr.next(listOf(channel, label), setOf(channel))
        assertEquals(QrOffer.Connect(label), offer)
    }

    @Test
    fun `a www or capitalized link offers the form the app's link filter takes`() {
        assertEquals(QrOffer.Join(channel), PassthroughQr.offerFor("HTTPS://WWW.Meshtastic.org/e/#CgMSAQESBggBQANIAQ"))
        assertEquals(
            QrOffer.Connect(label),
            PassthroughQr.offerFor("https://www.meshtastic.org/connections?address=xAA:BB:CC:DD:EE:FF"),
        )
    }

    @Test
    fun `a label with the disconnect address offers nothing`() {
        assertNull(PassthroughQr.offerFor("meshtastic://meshtastic/connections?address=n"))
    }

    @Test
    fun `the address is read without the fragment and never from inside it`() {
        assertEquals(QrOffer.Connect("$label#radio"), PassthroughQr.offerFor("$label#radio"))
        assertNull(PassthroughQr.offerFor("meshtastic://meshtastic/connections?pin=1#&address=xAA:BB:CC:DD:EE:FF"))
    }
}
