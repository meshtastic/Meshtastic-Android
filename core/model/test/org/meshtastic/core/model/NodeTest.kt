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

import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.util.onlineTimeThreshold
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Position
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NodeTest {

    @Test
    fun isOnline_usesStrictThresholdBoundary() {
        val threshold = onlineTimeThreshold()

        assertFalse(Node(num = 1, lastHeard = threshold).isOnline(threshold))
        assertTrue(Node(num = 1, lastHeard = threshold + 1).isOnline(threshold))
    }

    @Test
    fun distance_returnsMetersForKnownCoordinates() {
        val a = nodeWithPosition(num = 1, latitudeI = 450000000, longitudeI = -930000000)
        val b = nodeWithPosition(num = 2, latitudeI = 450000000, longitudeI = -920000000)

        val distance = a.distance(b)

        assertNotNull(distance)
        assertTrue(distance in 78000..79000, "Distance was $distance")
    }

    @Test
    fun bearing_returnsCardinalDirections() {
        val northOrigin = nodeWithPosition(num = 1, latitudeI = 100000000, longitudeI = 100000000)
        val northTarget = nodeWithPosition(num = 2, latitudeI = 200000000, longitudeI = 100000000)
        val southTarget = nodeWithPosition(num = 3, latitudeI = -100000000, longitudeI = 100000000)
        val eastOrigin = nodeWithPosition(num = 4, latitudeI = 0, longitudeI = 200000000)
        val eastTarget = nodeWithPosition(num = 5, latitudeI = 0, longitudeI = 300000000)
        val westTarget = nodeWithPosition(num = 6, latitudeI = 0, longitudeI = 100000000)

        assertEquals(0, northOrigin.bearing(northTarget))
        assertEquals(180, northOrigin.bearing(southTarget))
        assertTrue((eastOrigin.bearing(eastTarget) ?: -1) in 89..90)
        assertTrue((eastOrigin.bearing(westTarget) ?: -1) in 269..270)
    }

    @Test
    fun colors_returnsForegroundAndBackgroundValues() {
        val colors = Node(num = 0x123456).colors

        assertNotNull(colors.first)
        assertNotNull(colors.second)
    }

    @Test
    fun createFallback_createsUnknownUserWithDerivedNames() {
        val node = Node.createFallback(nodeNum = 0x12345678, fallbackNamePrefix = "Unknown")

        assertEquals(0x12345678, node.num)
        assertEquals("!12345678", node.user.id)
        assertEquals("Unknown 5678", node.user.long_name)
        assertEquals("5678", node.user.short_name)
        assertEquals(HardwareModel.UNSET, node.user.hw_model)
        assertTrue(node.isUnknownUser)
    }

    @Test
    fun getRelayNode_filtersCandidatesAndChoosesFewestHops() {
        val chosen = Node(num = 0x000001AA, lastHeard = 100, hopsAway = 2)
        val farther = Node(num = 0x000002AA, lastHeard = 100, hopsAway = 5)
        val unheard = Node(num = 0x000003AA, lastHeard = 0, hopsAway = 1)
        val ourNode = Node(num = 0x000004AA, lastHeard = 100, hopsAway = 0)
        val otherSuffix = Node(num = 0x000005BB, lastHeard = 100, hopsAway = 1)

        val relayNode =
            Node.getRelayNode(
                relayNodeId = 0x0000FFAA.toInt(),
                nodes = listOf(chosen, farther, unheard, ourNode, otherSuffix),
                ourNodeNum = ourNode.num,
            )

        assertEquals(chosen, relayNode)
    }

    @Test
    fun getRelayNode_ranksUnknownHopsAfterKnownHops() {
        val direct = Node(num = 0x000001AA, lastHeard = 100, hopsAway = 0)
        val unknownHops = Node(num = 0x000002AA, lastHeard = 200, hopsAway = -1)

        val relayNode = Node.getRelayNode(relayNodeId = 0xAA, nodes = listOf(unknownHops, direct), ourNodeNum = null)

        assertEquals(direct, relayNode)
    }

    @Test
    fun getRelayNode_picksUnknownHopsWhenNoKnownHopsMatch() {
        val unknownHops = Node(num = 0x000002AA, lastHeard = 200, hopsAway = -1)

        assertEquals(unknownHops, Node.getRelayNode(relayNodeId = 0xAA, nodes = listOf(unknownHops), ourNodeNum = null))
    }

    @Test
    fun getRelayNode_breaksHopTiesByMostRecentlyHeard() {
        val older = Node(num = 0x000001AA, lastHeard = 100, hopsAway = 0)
        val newer = Node(num = 0x000002AA, lastHeard = 300, hopsAway = 0)

        val relayNode = Node.getRelayNode(relayNodeId = 0xAA, nodes = listOf(older, newer), ourNodeNum = null)

        assertEquals(newer, relayNode)
    }

    @Test
    fun isUnknownUser_falseWhenHardwareModelIsKnown() {
        val node = Node(num = 1, user = User.Builder().also { wb -> wb.hw_model = HardwareModel.TLORA_V2 }.build())

        assertFalse(node.isUnknownUser)
    }

    @Test
    fun validPosition_returnsPositionOnlyForValidCoordinates() {
        val validPosition =
            Position.Builder()
                .also { wb ->
                    wb.latitude_i = 377749000
                    wb.longitude_i = -1224194000
                }
                .build()
        val validNode = Node(num = 1, position = validPosition)
        val zeroNode =
            Node(
                num = 2,
                position =
                Position.Builder()
                    .also { wb ->
                        wb.latitude_i = 0
                        wb.longitude_i = 0
                    }
                    .build(),
            )
        val outOfRangeNode =
            Node(
                num = 3,
                position =
                Position.Builder()
                    .also { wb ->
                        wb.latitude_i = 910000000
                        wb.longitude_i = -1224194000
                    }
                    .build(),
            )

        val equatorPosition =
            Position.Builder()
                .also { wb ->
                    wb.latitude_i = 0
                    wb.longitude_i = 100000000
                }
                .build()
        val equatorNode = Node(num = 4, position = equatorPosition)

        assertEquals(validPosition, validNode.validPosition)
        assertEquals(equatorPosition, equatorNode.validPosition)
        assertEquals(null, zeroNode.validPosition)
        assertEquals(null, outOfRangeNode.validPosition)
    }

    @Test
    fun hasPKC_usesUserPublicKeyWhenNodeKeyIsMissing() {
        val key = ByteArray(32) { (it + 1).toByte() }.toByteString()
        val node = Node(num = 1, user = User.Builder().also { wb -> wb.public_key = key }.build())

        assertTrue(node.hasPKC)
        assertFalse(node.mismatchKey)
    }

    @Test
    fun mismatchKey_trueForErrorByteString() {
        val node = Node(num = 1, publicKey = Node.ERROR_BYTE_STRING)

        assertTrue(node.hasPKC)
        assertTrue(node.mismatchKey)
    }

    @Test
    fun isKeyCollision_trueWhenBothKeysHashToTheNodeNumber() {
        val node = Node(num = COLLIDING_NUM, publicKey = VANITY_KEY_A, keyMatch = false, newPublicKey = VANITY_KEY_B)

        assertTrue(node.isKeyCollision)
    }

    @Test
    fun isKeyCollision_falseWhenOnlyTheRefusedKeyHashesToTheNodeNumber() {
        // An older contact whose number came from its MAC, and a 2.8 key forged to that number.
        val node = Node(num = COLLIDING_NUM, publicKey = UNRELATED_KEY, keyMatch = false, newPublicKey = VANITY_KEY_B)

        assertFalse(node.isKeyCollision)
    }

    @Test
    fun isKeyCollision_falseWhenOnlyTheStoredKeyHashesToTheNodeNumber() {
        val node = Node(num = COLLIDING_NUM, publicKey = VANITY_KEY_A, keyMatch = false, newPublicKey = UNRELATED_KEY)

        assertFalse(node.isKeyCollision)
    }

    @Test
    fun matchesSearch_isCaseInsensitiveForNonAsciiLetters() {
        val node =
            Node(
                num = 1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.long_name = "KOLSÅS"
                        wb.short_name = "KOLS"
                    }
                    .build(),
            )

        // #6750: "kols" matched via ASCII-only SQL LIKE folding, but "kolså" did not.
        assertTrue(node.matchesSearch("kols"))
        assertTrue(node.matchesSearch("kolså"))
        assertTrue(node.matchesSearch("KOLSÅS"))
        assertFalse(node.matchesSearch("nomatch"))
    }

    @Test
    fun matchesSearch_matchesHexAndDecimalNodeId() {
        val node = Node(num = -1, user = User.Builder().also { wb -> wb.id = "!ffffffff" }.build())

        assertTrue(node.matchesSearch("ffffffff"))
        assertTrue(node.matchesSearch("4294967295"))
        assertFalse(node.matchesSearch("1234"))
    }

    @Test
    fun matchesSearch_blankFilterMatchesEveryNode() {
        assertTrue(Node(num = 1).matchesSearch(""))
    }

    @Test
    fun matchesSearch_matchesTheStatusMessage() {
        val node =
            Node(
                num = 1,
                user = User.Builder().also { wb -> wb.long_name = "Summit Repeater" }.build(),
                nodeStatus = "På fjellet",
            )

        assertTrue(node.matchesSearch("fjellet"))
        assertTrue(node.matchesSearch("PÅ FJELLET"))
        assertFalse(node.matchesSearch("nomatch"))
    }

    @Test
    fun matchesSearch_toleratesAnAbsentStatusMessage() {
        assertFalse(Node(num = 1, nodeStatus = null).matchesSearch("anything"))
    }

    private fun nodeWithPosition(num: Int, latitudeI: Int, longitudeI: Int): Node = Node(
        num = num,
        position =
        Position.Builder()
            .also { wb ->
                wb.latitude_i = latitudeI
                wb.longitude_i = longitudeI
            }
            .build(),
    )

    @Test
    fun `isUnheardOnCurrentLora is true for a node not heard on the config in force now`() {
        assertTrue(Node(num = 1, heardOnCurrentLora = false).isUnheardOnCurrentLora)
        assertFalse(Node(num = 1, heardOnCurrentLora = true).isUnheardOnCurrentLora)
    }

    @Test
    fun `isUnheardOnCurrentLora excludes MQTT nodes the radio never heard over RF`() {
        // The radio sets the mark only on an RF hear, so a node that only ever arrives over MQTT reports false for
        // the lifetime of the entry. Presenting that as "unreachable since you changed settings" would badge every
        // node on an MQTT-uplinked mesh and offer it for removal, and removing one is pointless.
        assertFalse(Node(num = 1, heardOnCurrentLora = false, viaMqtt = true).isUnheardOnCurrentLora)
        assertFalse(Node(num = 1, heardOnCurrentLora = true, viaMqtt = true).isUnheardOnCurrentLora)
    }

    @Test
    fun `isUnheardOnCurrentLora excludes UDP nodes but not LoRa nodes`() {
        assertFalse(
            Node(
                num = 1,
                heardOnCurrentLora = false,
                lastTransport = MeshPacket.TransportMechanism.TRANSPORT_MULTICAST_UDP.value,
            )
                .isUnheardOnCurrentLora,
        )
        assertFalse(
            Node(
                num = 2,
                heardOnCurrentLora = false,
                lastTransport = MeshPacket.TransportMechanism.TRANSPORT_UNICAST_UDP.value,
            )
                .isUnheardOnCurrentLora,
        )
        assertTrue(
            Node(
                num = 3,
                heardOnCurrentLora = false,
                lastTransport = MeshPacket.TransportMechanism.TRANSPORT_LORA.value,
            )
                .isUnheardOnCurrentLora,
        )
    }

    private companion object {
        // Both keys hash to 0x12345678 under zlib.crc32, the CRC firmware's crc32Buffer computes. UNRELATED hashes to
        // 0x306356bd.
        const val COLLIDING_NUM = 0x12345678
        val VANITY_KEY_A = "tuvT2D0TcIcGMFSEoQ9F70IhY9EWDh5mE7417P4MpR8=".decodeBase64()!!
        val VANITY_KEY_B = "hF6IuwXfz5fW9iQu0UohPbjLMooKSOHyJllpswwn6Hc=".decodeBase64()!!
        val UNRELATED_KEY = "wnA6fd9sdLOVBTOa8g3W3U8HlHIOA4t4ujlWAMckF9Q=".decodeBase64()!!
    }
}
