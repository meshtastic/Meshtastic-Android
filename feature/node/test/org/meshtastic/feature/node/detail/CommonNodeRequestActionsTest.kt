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
package org.meshtastic.feature.node.detail

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.model.getStringResFrom
import org.meshtastic.core.repository.LocalNodeUnavailableException
import org.meshtastic.core.repository.NodeRequest
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.request_failed_from
import org.meshtastic.core.resources.request_metadata
import org.meshtastic.core.resources.requesting_from
import org.meshtastic.core.resources.requesting_from_on_channel
import org.meshtastic.core.resources.user_info
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.FakeRadioController.NodeRequestCall
import org.meshtastic.proto.Routing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CommonNodeRequestActionsTest {
    private val radioController = FakeRadioController()
    private val snackbarManager = RecordingSnackbarManager()

    private fun TestScope.actions(resolveUiText: suspend (UiText) -> String = resolveNodeRequestFailureUiText) =
        CommonNodeRequestActions(
            radioController = radioController,
            snackbarManager = snackbarManager,
            analytics = FakePlatformAnalytics(),
            serviceScope = backgroundScope.asServiceScope(),
            resolveUiText = resolveUiText,
        )

    private fun TestScope.sendingActions() = actions { "feedback" }

    private fun answered(requestId: Int = 42) = NodeRequest(requestId) { null }

    private fun FakeRadioController.tracerouteRequestCount() = nodeRequests.count { it.kind == "requestTraceroute" }

    @Test
    fun `missing local identity uses the same localized request feedback`() = runTest {
        radioController.onNodeRequest = { throw LocalNodeUnavailableException("local node") }

        actions().requestUserInfo(destNum = 1234, longName = "Test Node")

        assertEquals(listOf(NodeRequestCall("requestUserInfo", 1234)), radioController.nodeRequests)
        assertEquals(listOf(NODE_REQUEST_SEND_FAILED_TEXT), snackbarManager.messages)
    }

    @Test
    fun `a request the mesh refuses shows which request failed and why`() = runTest {
        radioController.onNodeRequest = { NodeRequest(41) { Routing.Error.NOT_AUTHORIZED.value } }
        val resolved = mutableListOf<UiText>()

        actions {
            resolved += it
            ""
        }
            .requestUserInfo(destNum = 1234, longName = "Test Node")
        runCurrent()

        assertEquals(listOf(NodeRequestCall("requestUserInfo", 1234)), radioController.nodeRequests)
        val nak = resolved.filterIsInstance<UiText.Resource>().single { it.res == Res.string.request_failed_from }
        assertEquals(
            listOf(Res.string.user_info, "Test Node", getStringResFrom(Routing.Error.NOT_AUTHORIZED.value)),
            nak.args.toList(),
        )
    }

    @Test
    fun `an answered request shows no failure`() = runTest {
        radioController.onNodeRequest = { answered() }
        val resolved = mutableListOf<UiText>()

        actions {
            resolved += it
            ""
        }
            .requestUserInfo(destNum = 1234, longName = "Test Node")
        runCurrent()

        assertEquals(listOf(NodeRequestCall("requestUserInfo", 1234)), radioController.nodeRequests)
        assertTrue(resolved.filterIsInstance<UiText.Resource>().none { it.res == Res.string.request_failed_from })
    }

    @Test
    fun `a metadata NAK still shows after the screen that asked is gone`() = runTest {
        val nak = CompletableDeferred<Int?>()
        radioController.onNodeRequest = { NodeRequest(null) { nak.await() } }
        val resolved = mutableListOf<UiText>()
        val actions = actions {
            resolved += it
            ""
        }

        val screen = launch { actions.refreshMetadata(destNum = 1234, longName = "Test Node") }
        runCurrent()
        screen.cancel()
        nak.complete(Routing.Error.MAX_RETRANSMIT.value)
        runCurrent()

        assertEquals(listOf(NodeRequestCall("refreshMetadata", 1234)), radioController.nodeRequests)
        val shown = resolved.filterIsInstance<UiText.Resource>().single { it.res == Res.string.request_failed_from }
        assertEquals(
            listOf(Res.string.request_metadata, "Test Node", getStringResFrom(Routing.Error.MAX_RETRANSMIT.value)),
            shown.args.toList(),
        )
    }

    @Test
    fun `traceroute rejection is surfaced without starting the request timer`() = runTest {
        val actions = actions()
        radioController.onNodeRequest = { throw RadioRequestRejectedException("Traceroute") }

        actions.requestTraceroute(destNum = 1234, longName = "Test Node")

        assertEquals(listOf(NodeRequestCall("requestTraceroute", 1234)), radioController.nodeRequests)
        assertNull(actions.lastTracerouteTime.value)
        assertEquals(listOf(NODE_REQUEST_SEND_FAILED_TEXT), snackbarManager.messages)
    }

    @Test
    fun `neighbor rejection is surfaced without starting the request timer`() = runTest {
        val actions = actions()
        radioController.requestNeighborInfoFailure = RadioRequestRejectedException("Neighbor")

        actions.requestNeighborInfo(destNum = 1234, longName = "Test Node")

        assertEquals(listOf(NodeRequestCall("requestNeighborInfo", 1234)), radioController.nodeRequests)
        assertEquals(emptyMap(), actions.lastRequestNeighborTimes.value)
        assertEquals(listOf(NODE_REQUEST_SEND_FAILED_TEXT), snackbarManager.messages)
    }

    @Test
    fun `traceroute request stamps the shared cooldown`() = runTest {
        radioController.onNodeRequest = { answered() }
        val sending = sendingActions()

        sending.requestTraceroute(destNum = 1234, longName = "Test Node")

        assertNotNull(sending.lastTracerouteTime.value)
        assertEquals(listOf(NodeRequestCall("requestTraceroute", 1234)), radioController.nodeRequests)
    }

    @Test
    fun `a rate limit refusal is recorded against the traceroute request`() = runTest {
        radioController.onNodeRequest = { NodeRequest(42) { Routing.Error.RATE_LIMIT_EXCEEDED.value } }
        val sending = sendingActions()

        sending.requestTraceroute(destNum = 1234, longName = "Test Node")
        runCurrent()

        assertEquals(mapOf(42 to Routing.Error.RATE_LIMIT_EXCEEDED.value), sending.tracerouteNaks.value)
    }

    @Test
    fun `second traceroute request inside the cooldown is not sent`() = runTest {
        radioController.onNodeRequest = { answered() }
        val sending = sendingActions()

        sending.requestTraceroute(destNum = 1234, longName = "Test Node")
        val stamped = sending.lastTracerouteTime.value
        sending.requestTraceroute(destNum = 5678, longName = "Other Node")

        assertEquals(stamped, sending.lastTracerouteTime.value)
        assertEquals(1, radioController.tracerouteRequestCount())
    }

    @Test
    fun `concurrent traceroute requests send exactly once`() = runTest {
        val gate = CompletableDeferred<Unit>()
        radioController.onNodeRequest = {
            gate.await()
            answered()
        }
        val sending = sendingActions()

        val first = launch { sending.requestTraceroute(destNum = 1234, longName = "Test Node") }
        val second = launch { sending.requestTraceroute(destNum = 5678, longName = "Other Node") }
        runCurrent()
        gate.complete(Unit)
        first.join()
        second.join()

        assertEquals(1, radioController.tracerouteRequestCount())
        assertNotNull(sending.lastTracerouteTime.value)
    }

    @Test
    fun `failed traceroute send leaves the cooldown unclaimed`() = runTest {
        radioController.onNodeRequest = { throw RadioRequestRejectedException("x") }
        val sending = sendingActions()

        sending.requestTraceroute(destNum = 1234, longName = "Test Node")
        assertNull(sending.lastTracerouteTime.value)

        radioController.onNodeRequest = { answered() }
        sending.requestTraceroute(destNum = 1234, longName = "Test Node")

        assertNotNull(sending.lastTracerouteTime.value)
        assertEquals(2, radioController.tracerouteRequestCount())
    }

    @Test
    fun `explicit secondary channel is forwarded and uses channel feedback`() = runTest {
        radioController.onNodeRequest = { answered() }
        val resolved = mutableListOf<UiText>()
        val actions = actions {
            resolved += it
            ""
        }

        actions.requestUserInfo(destNum = 1234, longName = "Alice", channelIndex = 2)
        actions.requestPosition(destNum = 1234, longName = "Alice", channelIndex = 3)
        actions.requestTraceroute(destNum = 1234, longName = "Alice", channelIndex = 1)

        assertEquals(2, radioController.nodeRequests[0].channelIndex)
        assertEquals(3, radioController.nodeRequests[1].channelIndex)
        assertEquals(1, radioController.nodeRequests[2].channelIndex)
        val feedback =
            resolved.filterIsInstance<UiText.Resource>().filter { it.res == Res.string.requesting_from_on_channel }
        assertEquals(3, feedback.size)
        assertEquals(2, feedback[0].args[2])
        assertEquals(3, feedback[1].args[2])
        assertEquals(1, feedback[2].args[2])
    }

    @Test
    fun `default null channel keeps standard feedback`() = runTest {
        radioController.onNodeRequest = { answered() }
        val resolved = mutableListOf<UiText>()
        val actions = actions {
            resolved += it
            ""
        }

        actions.requestUserInfo(destNum = 1234, longName = "Alice")
        actions.requestPosition(destNum = 1234, longName = "Alice")
        actions.requestTraceroute(destNum = 1234, longName = "Alice")

        assertTrue(radioController.nodeRequests.all { it.channelIndex == null })
        assertEquals(3, resolved.filterIsInstance<UiText.Resource>().count { it.res == Res.string.requesting_from })
    }
}
