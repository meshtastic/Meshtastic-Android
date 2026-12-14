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
package org.meshtastic.app.ai.appfunctions

import kotlinx.coroutines.test.runTest
import org.meshtastic.core.data.ai.AiFunctionProvider
import org.meshtastic.core.data.ai.ChannelSummary
import org.meshtastic.core.data.ai.ContactUnread
import org.meshtastic.core.data.ai.DeviceStatus
import org.meshtastic.core.data.ai.GetChannelInfoResult
import org.meshtastic.core.data.ai.GetDeviceStatusResult
import org.meshtastic.core.data.ai.GetMeshMetricsResult
import org.meshtastic.core.data.ai.GetNodeDetailsResult
import org.meshtastic.core.data.ai.GetNodeListResult
import org.meshtastic.core.data.ai.GetRecentMessagesResult
import org.meshtastic.core.data.ai.GetUnreadSummaryResult
import org.meshtastic.core.data.ai.MeshMetrics
import org.meshtastic.core.data.ai.MeshStatusResult
import org.meshtastic.core.data.ai.MessageSummary
import org.meshtastic.core.data.ai.NodeDetails
import org.meshtastic.core.data.ai.NodeSummary
import org.meshtastic.core.data.ai.SendMessageResult
import org.meshtastic.core.data.ai.UnreadSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MeshtasticAppFunctionsTest {

    private val provider = FakeAiFunctionProvider()
    private val appFunctions = MeshtasticAppFunctions(provider, FakeErrors)

    @Test
    fun sendMessage_success() = runTest {
        provider.sendMessage = SendMessageResult.Success(messageId = 1234, channel = "Primary", timestamp = 1700000000L)

        val response = appFunctions.sendMessage("Hello", "Alice", null)

        assertEquals(1234, response.messageId)
        assertEquals("Primary", response.channel)
        assertEquals(1700000000L, response.timestamp)
        assertEquals(Triple("Hello", "Alice", null), provider.sendArgs)
    }

    @Test
    fun sendMessage_ambiguousName() = runTest {
        provider.sendMessage = SendMessageResult.AmbiguousName(listOf("Alice", "Albert"))

        val exception = assertFailsWith<Failure.InvalidArgument> { appFunctions.sendMessage("Hello", "Al", null) }
        assertTrue(exception.message!!.contains("Multiple nodes match that name"))
    }

    @Test
    fun sendMessage_notConnected() = runTest {
        provider.sendMessage = SendMessageResult.NotConnected("Not connected")

        assertFailsWith<Failure.NotSupported> { appFunctions.sendMessage("Hello", "Alice", null) }
    }

    @Test
    fun getMeshStatus_success() = runTest {
        provider.getMeshStatus =
            MeshStatusResult(
                connectionState = "CONNECTED",
                onlineNodeCount = 5,
                totalNodeCount = 10,
                localBatteryLevel = 88,
                localNodeName = "MyNode",
            )

        val response = appFunctions.getMeshStatus()

        assertEquals("CONNECTED", response.connectionState)
        assertEquals(5, response.onlineNodeCount)
        assertEquals(10, response.totalNodeCount)
        assertEquals(88, response.localBatteryLevel)
        assertEquals("MyNode", response.localNodeName)
    }

    @Test
    fun getNodeList_success() = runTest {
        val nodes =
            listOf(
                NodeSummary(id = "1", name = "Alice", batteryLevel = 90, lastHeard = 1700000000L, isOnline = true),
                NodeSummary(id = "2", name = "Bob", batteryLevel = null, lastHeard = 1600000000L, isOnline = false),
            )
        provider.getNodeList = GetNodeListResult.Success(nodes)

        val response = appFunctions.getNodeList()

        assertEquals(2, response.nodes.size)
        assertEquals("1", response.nodes[0].id)
        assertEquals("Alice", response.nodes[0].name)
        assertEquals(90, response.nodes[0].batteryLevel)
        assertTrue(response.nodes[0].isOnline)
        assertEquals("Bob", response.nodes[1].name)
        assertEquals(null, response.nodes[1].batteryLevel)
    }

    @Test
    fun getChannelInfo_success() = runTest {
        val channels =
            listOf(
                ChannelSummary(
                    index = 0,
                    name = "Primary",
                    isPrimary = true,
                    uplinkEnabled = true,
                    downlinkEnabled = true,
                ),
                ChannelSummary(
                    index = 1,
                    name = "Secondary",
                    isPrimary = false,
                    uplinkEnabled = true,
                    downlinkEnabled = false,
                ),
            )
        provider.getChannelInfo = GetChannelInfoResult.Success(channels)

        val response = appFunctions.getChannelInfo()

        assertEquals(2, response.channels.size)
        assertEquals("Primary", response.channels[0].name)
        assertTrue(response.channels[0].isPrimary)
        assertTrue(response.channels[0].uplinkEnabled)
        assertEquals("Secondary", response.channels[1].name)
    }

    @Test
    fun getDeviceStatus_success() = runTest {
        val device =
            DeviceStatus(
                model = "T-Beam",
                firmwareVersion = "2.3.15",
                batteryLevel = 100,
                chargingStatus = "NOT_CHARGING",
                deviceName = "MyDevice",
                isActive = true,
            )
        provider.getDeviceStatus = GetDeviceStatusResult.Success(device)

        val response = appFunctions.getDeviceStatus()

        assertEquals("T-Beam", response.model)
        assertEquals("2.3.15", response.firmwareVersion)
        assertEquals(100, response.batteryLevel)
        assertEquals("NOT_CHARGING", response.chargingStatus)
        assertEquals("MyDevice", response.deviceName)
        assertTrue(response.isActive)
    }

    @Test
    fun getNodeDetails_success() = runTest {
        val nodeDetails =
            NodeDetails(
                id = "!abc12345",
                userId = "abc12345",
                name = "TestNode",
                batteryLevel = 75,
                voltage = 3.9f,
                hardwareModel = "T-Echo",
                firmwareVersion = "2.3.15",
                snr = 5.5f,
                rssi = -90,
                hopsAway = 1,
                channel = 0,
                lastHeard = 1700000000L,
                userRole = "CLIENT",
                isLicensed = false,
                latitude = 45.0,
                longitude = -90.0,
            )
        provider.getNodeDetails = GetNodeDetailsResult.Success(nodeDetails)

        val response = appFunctions.getNodeDetails("!abc12345")

        assertEquals("!abc12345", response.id)
        assertEquals("TestNode", response.name)
        assertEquals(75, response.batteryLevel)
        assertEquals(3.9f, response.voltage)
        assertEquals(45.0, response.latitude)
        assertEquals("!abc12345", provider.nodeIdArg)
    }

    @Test
    fun getNodeDetails_notFound() = runTest {
        provider.getNodeDetails = GetNodeDetailsResult.NotFound("Node not found")

        assertFailsWith<Failure.NotFound> { appFunctions.getNodeDetails("!unknown") }
    }

    @Test
    fun getMeshMetrics_success() = runTest {
        val metrics =
            MeshMetrics(
                totalNodeCount = 12,
                onlineNodeCount = 4,
                averageBatteryLevel = 82,
                meshHealthScore = 95,
                mostRecentPacketTime = 1700000000L,
                meshUptimeSeconds = 3600L,
                channelUtilizationPercent = 5,
            )
        provider.getMeshMetrics = GetMeshMetricsResult.Success(metrics)

        val response = appFunctions.getMeshMetrics()

        assertEquals(12, response.totalNodeCount)
        assertEquals(4, response.onlineNodeCount)
        assertEquals(82, response.averageBatteryLevel)
        assertEquals(95, response.meshHealthScore)
    }

    @Test
    fun getRecentMessages_success() = runTest {
        val messages =
            listOf(
                MessageSummary(
                    senderName = "Alice",
                    text = "Hi",
                    contactName = "Alice",
                    receivedTime = 1700000000L,
                    fromLocal = false,
                    read = true,
                ),
            )
        provider.getRecentMessages = GetRecentMessagesResult.Success(messages)

        val response = appFunctions.getRecentMessages(null, 10)

        assertEquals(1, response.messages.size)
        assertEquals("Alice", response.messages[0].senderName)
        assertEquals("Hi", response.messages[0].text)
        assertEquals(null to 10, provider.recentArgs)
    }

    @Test
    fun getUnreadSummary_success() = runTest {
        val summary =
            UnreadSummary(
                totalUnreadCount = 3,
                contacts =
                listOf(
                    ContactUnread(
                        name = "Alice",
                        unreadCount = 2,
                        lastMessagePreview = "Hi",
                        lastMessageTime = 1700000000L,
                    ),
                ),
            )
        provider.getUnreadSummary = GetUnreadSummaryResult.Success(summary)

        val response = appFunctions.getUnreadSummary()

        assertEquals(3, response.totalUnreadCount)
        assertEquals(1, response.contacts.size)
        assertEquals("Alice", response.contacts[0].name)
        assertEquals(2, response.contacts[0].unreadCount)
    }
}

private class FakeAiFunctionProvider : AiFunctionProvider {
    var sendMessage: SendMessageResult? = null
    var getMeshStatus: MeshStatusResult? = null
    var getNodeList: GetNodeListResult? = null
    var getChannelInfo: GetChannelInfoResult? = null
    var getDeviceStatus: GetDeviceStatusResult? = null
    var getNodeDetails: GetNodeDetailsResult? = null
    var getMeshMetrics: GetMeshMetricsResult? = null
    var getRecentMessages: GetRecentMessagesResult? = null
    var getUnreadSummary: GetUnreadSummaryResult? = null

    var sendArgs: Triple<String, String?, String?>? = null
    var nodeIdArg: String? = null
    var recentArgs: Pair<String?, Int>? = null

    override suspend fun sendMessage(text: String, recipientName: String?, channelName: String?): SendMessageResult {
        sendArgs = Triple(text, recipientName, channelName)
        return checkNotNull(sendMessage)
    }

    override suspend fun getMeshStatus() = checkNotNull(getMeshStatus)

    override suspend fun getNodeList() = checkNotNull(getNodeList)

    override suspend fun getChannelInfo() = checkNotNull(getChannelInfo)

    override suspend fun getDeviceStatus() = checkNotNull(getDeviceStatus)

    override suspend fun getNodeDetails(nodeId: String): GetNodeDetailsResult {
        nodeIdArg = nodeId
        return checkNotNull(getNodeDetails)
    }

    override suspend fun getMeshMetrics() = checkNotNull(getMeshMetrics)

    override suspend fun getRecentMessages(contactName: String?, limit: Int): GetRecentMessagesResult {
        recentArgs = contactName to limit
        return checkNotNull(getRecentMessages)
    }

    override suspend fun getUnreadSummary() = checkNotNull(getUnreadSummary)
}

private sealed class Failure(message: String) : Exception(message) {
    class InvalidArgument(message: String) : Failure(message)

    class NotSupported(message: String) : Failure(message)

    class NotFound(message: String) : Failure(message)
}

private object FakeErrors : AppFunctionErrors {
    override fun invalidArgument(message: String) = Failure.InvalidArgument(message)

    override fun notSupported(message: String) = Failure.NotSupported(message)

    override fun notFound(message: String) = Failure.NotFound(message)
}
