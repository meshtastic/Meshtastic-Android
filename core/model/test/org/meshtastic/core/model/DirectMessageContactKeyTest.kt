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
package org.meshtastic.core.model

import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals

class DirectMessageContactKeyTest {

    private val key = ByteArray(32) { 0x2B.toByte() }.toByteString()

    private fun node(num: Int, channel: Int = 0, keyed: Boolean = false) = Node(
        num = num,
        channel = channel,
        user =
        User.Builder()
            .also { wb ->
                wb.id = NodeAddress.numToDefaultId(num)
                if (keyed) wb.public_key = key
            }
            .build(),
    )

    @Test
    fun usesThePkcChannelWhenBothNodesHoldAKey() {
        val key = node(0x1234, channel = 3, keyed = true).directMessageContactKey(node(1, keyed = true))
        assertEquals("8!00001234", key.value)
    }

    @Test
    fun usesTheNodeChannelWhenTheNodeHasNoKey() {
        val key = node(0x1234, channel = 3).directMessageContactKey(node(1, keyed = true))
        assertEquals("3!00001234", key.value)
    }

    @Test
    fun usesTheNodeChannelWhenOurNodeHasNoKey() {
        val key = node(0x1234, channel = 3, keyed = true).directMessageContactKey(node(1))
        assertEquals("3!00001234", key.value)
    }

    @Test
    fun usesTheNodeChannelWhenOurNodeIsUnknown() {
        val key = node(0x1234, channel = 2, keyed = true).directMessageContactKey(null)
        assertEquals("2!00001234", key.value)
    }

    @Test
    fun keepsTheNodeIdAsTheNodeSpelledIt() {
        val legacy =
            node(0xabcd, channel = 1).let {
                it.copy(user = it.user.newBuilder().also { wb -> wb.id = "!ABCD" }.build())
            }
        assertEquals("1!ABCD", legacy.directMessageContactKey(null).value)
    }
}
