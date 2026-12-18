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
package org.meshtastic.core.data.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.util.isWithinSizeLimit
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.testing.message.FakeSendMessageUseCase
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.Constants
import org.meshtastic.proto.Data
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class AiFunctionProviderImplTest {

    private val serviceRepository = FakeServiceRepository().also { it.setConnectionState(ConnectionState.Connected) }
    private val nodeRepository = FakeNodeRepository()
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val sendMessageUseCase = FakeSendMessageUseCase()
    private val fuzzyNameResolver = FuzzyNameResolver(nodeRepository, radioConfigRepository)
    private val packetRepository = FakePacketRepository()
    private val clock = TestClock(Instant.fromEpochSeconds(1_700_000_000))
    private val rateLimiter = RateLimiter(clock)

    private fun createProvider() = AiFunctionProviderImpl(
        serviceRepository = serviceRepository,
        nodeRepository = nodeRepository,
        radioConfigRepository = radioConfigRepository,
        sendMessageUseCase = sendMessageUseCase,
        fuzzyNameResolver = fuzzyNameResolver,
        packetRepository = packetRepository,
        rateLimiter = rateLimiter,
        clock = clock,
    )

    // --- getNodeDetails tests ---

    @Test
    fun getNodeDetails_returns_not_connected_when_disconnected() = runTest {
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        val provider = createProvider()

        val result = provider.getNodeDetails("!abc123")
        assertIs<GetNodeDetailsResult.NotConnected>(result)
    }

    @Test
    fun getNodeDetails_returns_not_found_for_unknown_node() = runTest {
        nodeRepository.setNodes(emptyList())

        val provider = createProvider()
        val result = provider.getNodeDetails("!ffffff")

        assertIs<GetNodeDetailsResult.NotFound>(result)
    }

    @Test
    fun getNodeDetails_returns_node_data_for_valid_hex_id() = runTest {
        val testNode =
            Node(
                num = 0xabc,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!00000abc"
                        wb.long_name = "Alice"
                        wb.short_name = "AL"
                    }
                    .build(),
                lastHeard = 1_700_000_000,
                snr = 5.5f,
                rssi = -70,
                channel = 0,
                hopsAway = 1,
            )
        nodeRepository.setNodes(listOf(testNode))

        val provider = createProvider()
        val result = provider.getNodeDetails("!abc")

        assertIs<GetNodeDetailsResult.Success>(result)
        assertEquals("Alice", result.node.name)
        assertEquals(5.5f, result.node.snr)
        assertEquals(-70, result.node.rssi)
        assertEquals(1, result.node.hopsAway)
    }

    @Test
    fun getNodeDetails_returns_null_position_when_no_fix() = runTest {
        // Node with (0.0, 0.0) position and time=0 → no valid position
        val testNode =
            Node(
                num = 1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!00000001"
                        wb.long_name = "NoGPS"
                        wb.short_name = "NG"
                    }
                    .build(),
            )
        nodeRepository.setNodes(listOf(testNode))

        val provider = createProvider()
        val result = provider.getNodeDetails("!1")

        assertIs<GetNodeDetailsResult.Success>(result)
        assertNull(result.node.latitude)
        assertNull(result.node.longitude)
    }

    @Test
    fun getNodeDetails_returns_error_for_invalid_hex_format() = runTest {
        nodeRepository.setNodes(emptyList())

        val provider = createProvider()
        val result = provider.getNodeDetails("!not_hex")

        // Invalid hex should result in NotFound or Error
        val isHandled = result is GetNodeDetailsResult.NotFound || result is GetNodeDetailsResult.Error
        assertEquals(true, isHandled)
    }

    @Test
    fun getNodeDetails_round_trips_high_bit_node_num() = runTest {
        // A node num with the high bit set (-1 == 0xFFFFFFFF) must format and parse as the canonical
        // "!ffffffff", not the signed "!-1" — regression guard for the node-ID hex fix.
        val testNode =
            Node(
                num = -1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!ffffffff"
                        wb.long_name = "HighBit"
                        wb.short_name = "HB"
                    }
                    .build(),
            )
        nodeRepository.setNodes(listOf(testNode))

        val provider = createProvider()
        val result = provider.getNodeDetails("!ffffffff")

        assertIs<GetNodeDetailsResult.Success>(result)
        assertEquals("!ffffffff", result.node.id)
        assertEquals("HighBit", result.node.name)
    }

    // --- getMeshMetrics tests ---

    @Test
    fun getMeshMetrics_returns_not_connected_when_disconnected() = runTest {
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        val provider = createProvider()

        val result = provider.getMeshMetrics()
        assertIs<GetMeshMetricsResult.NotConnected>(result)
    }

    @Test
    fun getMeshMetrics_returns_valid_metrics_with_active_nodes() = runTest {
        val nodes = mapOf(1 to Node(num = 1, lastHeard = 1_699_999_990), 2 to Node(num = 2, lastHeard = 1_699_999_980))
        nodeRepository.setNodes(nodes.values.toList())
        nodeRepository.setNodeCounts(online = 2, total = 2)

        val provider = createProvider()
        val result = provider.getMeshMetrics()

        assertIs<GetMeshMetricsResult.Success>(result)
        assertEquals(2, result.metrics.totalNodeCount)
        assertEquals(2, result.metrics.onlineNodeCount)
        // Health score: 50 + (50 * 2) / 2 = 100
        assertEquals(100, result.metrics.meshHealthScore)
        // Most recent packet: 1_699_999_990 * 1000
        assertEquals(1_699_999_990_000L, result.metrics.mostRecentPacketTime)
    }

    @Test
    fun getMeshMetrics_returns_zero_health_score_when_empty() = runTest {
        nodeRepository.setNodes(emptyList())
        nodeRepository.setNodeCounts(online = 0, total = 0)

        val provider = createProvider()
        val result = provider.getMeshMetrics()

        assertIs<GetMeshMetricsResult.Success>(result)
        assertEquals(0, result.metrics.totalNodeCount)
        assertEquals(0, result.metrics.meshHealthScore)
    }

    @Test
    fun getMeshMetrics_falls_back_to_current_time_when_all_lastHeard_zero() = runTest {
        val nodes = mapOf(1 to Node(num = 1, lastHeard = 0))
        nodeRepository.setNodes(nodes.values.toList())
        nodeRepository.setNodeCounts(online = 0, total = 1)

        val provider = createProvider()
        val result = provider.getMeshMetrics()

        assertIs<GetMeshMetricsResult.Success>(result)
        // Falls back to clock.now() since all lastHeard are 0
        assertEquals(clock.now().toEpochMilliseconds(), result.metrics.mostRecentPacketTime)
    }

    @Test
    fun getMeshMetrics_returns_degraded_health_when_no_nodes_online() = runTest {
        val nodes = mapOf(1 to Node(num = 1, lastHeard = 1_000))
        nodeRepository.setNodes(nodes.values.toList())
        nodeRepository.setNodeCounts(online = 0, total = 1)

        val provider = createProvider()
        val result = provider.getMeshMetrics()

        assertIs<GetMeshMetricsResult.Success>(result)
        // HEALTH_SCORE_DEGRADED = 10
        assertEquals(10, result.metrics.meshHealthScore)
    }

    // --- sendMessage error propagation test ---

    @Test
    fun sendMessage_returns_not_connected_when_disconnected() = runTest {
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        val provider = createProvider()

        val result = provider.sendMessage("hello", null, null)
        assertIs<SendMessageResult.NotConnected>(result)
    }

    @Test
    fun sendMessage_returns_rate_limited_when_exhausted() = runTest {
        val provider = createProvider()

        // Exhaust rate limit
        repeat(RateLimiter.MAX_CALLS) { rateLimiter.tryAcquire() }

        val result = provider.sendMessage("hello", null, null)
        assertIs<SendMessageResult.RateLimited>(result)
    }

    // --- sendMessage length boundary tests ---
    //
    // The ceiling is UTF-8 *bytes*, not characters: PacketHandlerImpl.sendData applies
    // Constants.DATA_PAYLOAD_LEN (233) to the whole encoded Data proto, leaving
    // AiFunctionProviderImpl.MAX_MESSAGE_LENGTH bytes for the text itself.

    @Test
    fun sendMessage_accepts_text_exactly_at_the_byte_limit() = runTest {
        radioConfigRepository.setChannelSet(ChannelSet.Builder().build())
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(42)

        val text = "a".repeat(AiFunctionProviderImpl.MAX_MESSAGE_LENGTH)
        assertEquals(AiFunctionProviderImpl.MAX_MESSAGE_LENGTH, text.encodeToByteArray().size)

        val result = createProvider().sendMessage(text, null, null)

        assertIs<SendMessageResult.Success>(result)
        assertEquals(42, result.messageId)
    }

    private fun namedNode(num: Int, name: String, channel: Int, keyed: Boolean) = Node(
        num = num,
        channel = channel,
        user =
        User.Builder()
            .also { wb ->
                wb.id = NodeAddress.numToDefaultId(num)
                wb.long_name = name
                if (keyed) wb.public_key = ByteArray(32) { 0x2B.toByte() }.toByteString()
            }
            .build(),
    )

    @Test
    fun sendMessage_to_a_keyless_node_goes_on_its_own_channel_not_the_pkc_thread() = runTest {
        radioConfigRepository.setChannelSet(ChannelSet.Builder().build())
        nodeRepository.setNodes(listOf(namedNode(0x1234, "Legacy", channel = 2, keyed = false)))
        nodeRepository.setOurNode(namedNode(1, "Me", channel = 0, keyed = true))

        assertIs<SendMessageResult.Success>(createProvider().sendMessage("hi", "Legacy", null))

        assertEquals("2!00001234", sendMessageUseCase.sent.single().contactKey)
    }

    @Test
    fun getRecentMessages_reads_the_thread_the_history_was_saved_under() = runTest {
        nodeRepository.setNodes(listOf(namedNode(0x1234, "Legacy", channel = 2, keyed = false)))
        nodeRepository.setOurNode(namedNode(1, "Me", channel = 0, keyed = true))
        // Saved on the PKC thread before the send rule stopped using it for keyless nodes.
        packetRepository.savePacket(
            myNodeNum = 1,
            contactKey = "8!00001234",
            packet = DataPacket(to = "!00001234", channel = 8, text = "earlier"),
            receivedTime = 1L,
            read = true,
            filtered = false,
        )

        val result = assertIs<GetRecentMessagesResult.Success>(createProvider().getRecentMessages("Legacy", 10))

        assertEquals(1, result.messages.size)
    }

    @Test
    fun sendMessage_between_two_keyed_nodes_uses_the_pkc_thread() = runTest {
        radioConfigRepository.setChannelSet(ChannelSet.Builder().build())
        nodeRepository.setNodes(listOf(namedNode(0x1234, "Keyed", channel = 2, keyed = true)))
        nodeRepository.setOurNode(namedNode(1, "Me", channel = 0, keyed = true))

        assertIs<SendMessageResult.Success>(createProvider().sendMessage("hi", "Keyed", null))

        assertEquals("8!00001234", sendMessageUseCase.sent.single().contactKey)
    }

    @Test
    fun sendMessage_reports_a_transparent_mode_refusal_by_name_not_success() = runTest {
        radioConfigRepository.setChannelSet(ChannelSet.Builder().build())
        sendMessageUseCase.outcome = SendMessageOutcome.TransparentMode

        val result = createProvider().sendMessage("hello", null, null)

        val refused = assertIs<SendMessageResult.NotConnected>(result)
        assertTrue(refused.message.contains("transparent mode"), "the reason should be named: ${refused.message}")
    }

    @Test
    fun sendMessage_reports_a_refused_send_as_invalid_not_success() = runTest {
        radioConfigRepository.setChannelSet(ChannelSet.Builder().build())
        sendMessageUseCase.outcome = SendMessageOutcome.Refused

        val result = createProvider().sendMessage("hello", null, null)

        val invalid = assertIs<SendMessageResult.InvalidArgument>(result)
        assertTrue(invalid.reason.contains("retired"), "the refusal reason should be reported: ${invalid.reason}")
    }

    @Test
    fun sendMessage_propagates_cancellation_from_the_send() = runTest {
        radioConfigRepository.setChannelSet(ChannelSet.Builder().build())
        sendMessageUseCase.failure = CancellationException("scope closed")

        assertFailsWith<CancellationException> { createProvider().sendMessage("hello", null, null) }
    }

    @Test
    fun sendMessage_rejects_text_one_byte_over_the_limit() = runTest {
        val overBy = AiFunctionProviderImpl.MAX_MESSAGE_LENGTH + 1
        val text = "a".repeat(overBy)

        val result = createProvider().sendMessage(text, null, null)

        val invalid = assertIs<SendMessageResult.InvalidArgument>(result)
        assertTrue(invalid.reason.contains("$overBy bytes"), "actual size should be reported: ${invalid.reason}")
        assertTrue(
            invalid.reason.contains("${AiFunctionProviderImpl.MAX_MESSAGE_LENGTH} bytes"),
            "the real limit should be reported: ${invalid.reason}",
        )
    }

    @Test
    fun sendMessage_counts_multi_byte_text_in_bytes_not_characters() = runTest {
        radioConfigRepository.setChannelSet(ChannelSet.Builder().build())
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(7)

        // "\u00fc" is two UTF-8 bytes, so half as many characters fit.
        val fits = "\u00fc".repeat(AiFunctionProviderImpl.MAX_MESSAGE_LENGTH / 2)
        assertEquals(AiFunctionProviderImpl.MAX_MESSAGE_LENGTH, fits.encodeToByteArray().size)
        assertIs<SendMessageResult.Success>(createProvider().sendMessage(fits, null, null))

        // One more character is only one more *character* but two more bytes.
        val overflows = fits + "\u00fc"
        assertTrue(overflows.length < AiFunctionProviderImpl.MAX_MESSAGE_LENGTH, "must be under the limit in chars")
        assertIs<SendMessageResult.InvalidArgument>(createProvider().sendMessage(overflows, null, null))
    }

    @Test
    fun maxMessageLength_is_the_largest_text_the_send_path_will_encode() {
        // Pins the constant to the predicate PacketHandlerImpl.sendData actually applies, so a change to the
        // Data proto's framing fails here instead of in the send queue.
        fun encodesWithinLimit(byteCount: Int): Boolean {
            val data =
                Data.Builder()
                    .also { wb ->
                        wb.portnum = PortNum.TEXT_MESSAGE_APP
                        wb.payload = ByteArray(byteCount) { 'a'.code.toByte() }.toByteString()
                        wb.reply_id = 0
                        wb.emoji = 0
                    }
                    .build()
            return Data.ADAPTER.isWithinSizeLimit(data, Constants.DATA_PAYLOAD_LEN.value)
        }

        assertTrue(encodesWithinLimit(AiFunctionProviderImpl.MAX_MESSAGE_LENGTH), "the limit itself must fit")
        assertFalse(encodesWithinLimit(AiFunctionProviderImpl.MAX_MESSAGE_LENGTH + 1), "one byte over must not fit")
    }

    // --- getRecentMessages tests ---

    @Test
    fun getRecentMessages_contact_not_found() = runTest {
        nodeRepository.setNodes(emptyList())
        radioConfigRepository.setChannelSet(org.meshtastic.proto.ChannelSet.Builder().build())

        val provider = createProvider()
        val result = provider.getRecentMessages("NonExistent", 10)
        assertIs<GetRecentMessagesResult.ContactNotFound>(result)
    }

    // --- getUnreadSummary tests ---

    @Test
    fun getUnreadSummary_returns_empty_when_no_unread() = runTest {
        radioConfigRepository.setChannelSet(org.meshtastic.proto.ChannelSet.Builder().build())
        nodeRepository.setNodes(emptyList())

        val provider = createProvider()
        val result = provider.getUnreadSummary()
        assertIs<GetUnreadSummaryResult.Success>(result)
        assertEquals(0, result.summary.totalUnreadCount)
        assertEquals(0, result.summary.contacts.size)
    }
}
