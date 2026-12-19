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

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IsValidAddressTest {
    @Test
    fun `surrounding whitespace is ignored`() {
        assertTrue("  192.168.1.10 ".isValidAddress())
        assertTrue("\tmeshtastic.local\n".isValidAddress())
    }

    @Test
    fun `localhost is accepted`() {
        assertTrue("localhost".isValidAddress())
    }

    @Test
    fun `null and blank are rejected`() {
        assertFalse(null.isValidAddress())
        assertFalse("".isValidAddress())
        assertFalse("   ".isValidAddress())
    }

    @Test
    fun `ipv4 octets above 255 are rejected`() {
        assertTrue("255.255.255.255".isValidAddress())
        assertFalse("256.1.1.1".isValidAddress())
        assertFalse("1.2.3".isValidAddress())
    }

    @Test
    fun `ipv6 forms are accepted and malformed ones are rejected`() {
        assertTrue("::1".isValidAddress())
        assertTrue("fe80::1".isValidAddress())
        assertTrue("2001:db8:0:0:0:0:0:1".isValidAddress())
        assertTrue("::ffff:192.0.2.1".isValidAddress())
        assertFalse("12345::1".isValidAddress())
        assertFalse("1:2:3:4:5:6:7:8:9".isValidAddress())
        assertFalse("gggg::1".isValidAddress())
    }

    @Test
    fun `domain labels may not start or end with a hyphen`() {
        assertTrue("mesh.example.com".isValidAddress())
        assertFalse("-bad.example.com".isValidAddress())
        assertFalse("bad-.example.com".isValidAddress())
        assertFalse("nodots".isValidAddress())
    }

    @Test
    fun `domain labels are limited to 63 characters`() {
        assertFalse("${"a".repeat(64)}.com".isValidAddress())
    }

    @Test
    fun `domain names are limited to 253 characters`() {
        assertFalse("${"a.".repeat(130)}com".isValidAddress())
    }

    @Test
    fun `ipv6 with an ipv4 tail accepts every rfc 4291 form and any hex case`() {
        assertTrue("::FFFF:192.0.2.1".isValidAddress())
        assertTrue("1:2:3:4:5:6:192.0.2.1".isValidAddress())
        assertTrue("1:2:3:4:5::192.0.2.1".isValidAddress())
        assertFalse("1:2:3:4:5:6::192.0.2.1".isValidAddress())
        assertFalse("1:2:3:4:5:6:7:192.0.2.1".isValidAddress())
    }
}
