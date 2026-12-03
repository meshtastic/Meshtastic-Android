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
package org.meshtastic.feature.settings.radio

import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.verifySuspend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.getStringResFrom
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.not_connected
import org.meshtastic.feature.settings.navigation.ConfigRoute
import org.meshtastic.feature.settings.navigation.ModuleRoute
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.Channel
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.Routing
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RadioConfigViewModelRequestLifecycleTest : RadioConfigViewModelTestBase() {
    @Test
    fun `setRingtone retires the pending route read without stranding loading`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        everySuspend { adminController.setRingtone(any(), any()) } returns Unit
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.setResponseStateLoading(ModuleRoute.EXT_NOTIFICATION)
        runCurrent()
        viewModel.setRingtone("ringtone.mp3")
        runCurrent()

        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
    }

    @Test
    fun `setCannedMessages retires the pending route read without stranding loading`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        everySuspend { adminController.setCannedMessages(any(), any()) } returns Unit
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.setResponseStateLoading(ModuleRoute.CANNED_MESSAGE)
        runCurrent()
        viewModel.setCannedMessages("Hello|World")
        runCurrent()

        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
    }

    // Catches: a refusal that ends only its own request, leaving a sibling read's deadline to overwrite the specific
    // failure with a timeout.
    @Test
    fun `a refused read stops its sibling read from timing out over the refusal`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        val channelReply = CompletableDeferred<AdminResult<Channel>>()
        everySuspend { adminController.getChannel(any(), any()) } calls { channelReply.await() }
        viewModel = createViewModel()

        viewModel.setResponseStateLoading(ConfigRoute.CHANNELS)
        runCurrent()
        verifySuspend { adminController.getConfig(123, AdminMessage.ConfigType.LORA_CONFIG.value) }

        val failure = UiText.Resource(getStringResFrom(Routing.Error.MAX_RETRANSMIT.value))
        channelReply.complete(AdminResult.Failed(Routing.Error.MAX_RETRANSMIT))
        runCurrent()
        assertEquals(ResponseState.Error(failure), viewModel.radioConfigState.value.responseState)

        advanceTimeBy(31_000)
        runCurrent()

        assertEquals(ResponseState.Error(failure), viewModel.radioConfigState.value.responseState)
    }

    // Catches: a write acknowledged while a read route is open staying tracked forever, so every later save takes
    // incrementCompleted instead of success.
    @Test
    fun `a save acknowledged while a read route is open does not block the next save`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        val config =
            Config.Builder()
                .also { wb ->
                    wb.device = Config.DeviceConfig.Builder().also { d -> d.node_info_broadcast_secs = 900 }.build()
                }
                .build()
        val saveReply = CompletableDeferred<AdminResult<Unit>>()
        val readReply = CompletableDeferred<AdminResult<Config>>()
        everySuspend { adminController.setConfig(any(), any()) } calls { saveReply.await() }
        everySuspend { adminController.getConfig(any(), any()) } calls { readReply.await() }
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.setConfig(config)
        runCurrent()
        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        saveReply.complete(AdminResult.Success(Unit))
        runCurrent()
        readReply.complete(AdminResult.Success(config))
        runCurrent()

        advanceTimeBy(31_000)
        runCurrent()

        everySuspend { adminController.setConfig(any(), any()) } returns AdminResult.Success(Unit)
        viewModel.setConfig(config)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    @Test
    fun `routing error clears request timeout without replacing the specific failure`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        val ownerReply = CompletableDeferred<AdminResult<User>>()
        everySuspend { adminController.getOwner(any()) } calls { ownerReply.await() }

        viewModel = createViewModel()
        viewModel.setResponseStateLoading(ConfigRoute.USER)
        runCurrent()
        verifySuspend { adminController.getOwner(123) }

        val failure = UiText.Resource(getStringResFrom(Routing.Error.MAX_RETRANSMIT.value))
        ownerReply.complete(AdminResult.Failed(Routing.Error.MAX_RETRANSMIT))
        runCurrent()

        assertEquals(ResponseState.Error(failure), viewModel.radioConfigState.value.responseState)

        advanceTimeBy(31_000)
        runCurrent()

        assertEquals(ResponseState.Error(failure), viewModel.radioConfigState.value.responseState)
    }

    @Test
    fun lateRemoteReadSatisfiesItsPendingRetry() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        val readReplies = mutableListOf<CompletableDeferred<AdminResult<Config>>>()
        val config =
            Config.Builder()
                .also { wb ->
                    wb.device = Config.DeviceConfig.Builder().also { wb -> wb.node_info_broadcast_secs = 900 }.build()
                }
                .build()

        everySuspend { adminController.getConfig(any(), any()) } calls
            {
                CompletableDeferred<AdminResult<Config>>().also { reply -> readReplies += reply }.await()
            }
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()

        assertEquals(timeoutError, viewModel.radioConfigState.value.responseState)

        advanceTimeBy(55_000)
        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)
        assertEquals(2, readReplies.size)

        advanceTimeBy(5_000)
        readReplies[0].complete(AdminResult.Success(config))
        runCurrent()

        assertEquals(config.device, viewModel.radioConfigState.value.radioConfig.device)
        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)

        advanceTimeBy(31_000)
        runCurrent()
        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
    }

    @Test
    fun `late remote read clears its deadline error without a retry`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        val config =
            Config.Builder()
                .also { wb ->
                    wb.device = Config.DeviceConfig.Builder().also { wb -> wb.node_info_broadcast_secs = 900 }.build()
                }
                .build()
        val readReply = CompletableDeferred<AdminResult<Config>>()

        everySuspend { adminController.getConfig(any(), any()) } calls { readReply.await() }
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()
        assertEquals(timeoutError, viewModel.radioConfigState.value.responseState)

        readReply.complete(AdminResult.Success(config))
        runCurrent()

        assertEquals(config.device, viewModel.radioConfigState.value.radioConfig.device)
        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
    }

    // Regression: the SDK reports a remote read's retransmit failure at its 150 s deadline; after the app's 30 s
    // deadline it was dropped and the screen kept showing a timeout.
    @Test
    fun `late max retransmit on a remote read replaces its deadline timeout`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        val maxRetransmit = UiText.Resource(getStringResFrom(Routing.Error.MAX_RETRANSMIT.value))
        val readReply = CompletableDeferred<AdminResult<Config>>()

        everySuspend { adminController.getConfig(any(), any()) } calls { readReply.await() }
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()
        assertEquals(timeoutError, viewModel.radioConfigState.value.responseState)

        readReply.complete(AdminResult.Failed(Routing.Error.MAX_RETRANSMIT))
        runCurrent()

        assertEquals(ResponseState.Error(maxRetransmit), viewModel.radioConfigState.value.responseState)
    }

    // Guards that a late refusal replaces only its own deadline timeout, never a retry in flight.
    @Test
    fun `a late refusal leaves a retry of its route loading`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        val readReplies = mutableListOf<CompletableDeferred<AdminResult<Config>>>()

        everySuspend { adminController.getConfig(any(), any()) } calls
            {
                CompletableDeferred<AdminResult<Config>>().also { reply -> readReplies += reply }.await()
            }
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()
        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()

        readReplies[0].complete(AdminResult.Failed(Routing.Error.MAX_RETRANSMIT))
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)
    }

    // Guards that a late refusal replaces only the timeout of its own route.
    @Test
    fun `a late refusal leaves the timeout of another route alone`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        val readReplies = mutableListOf<CompletableDeferred<AdminResult<Config>>>()

        everySuspend { adminController.getConfig(any(), any()) } calls
            {
                CompletableDeferred<AdminResult<Config>>().also { reply -> readReplies += reply }.await()
            }
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()
        viewModel.loadConfigRoute(ConfigRoute.DISPLAY)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()
        assertEquals(ConfigRoute.DISPLAY.name, viewModel.radioConfigState.value.route)
        assertEquals(timeoutError, viewModel.radioConfigState.value.responseState)

        readReplies[0].complete(AdminResult.Failed(Routing.Error.MAX_RETRANSMIT))
        runCurrent()

        assertEquals(timeoutError, viewModel.radioConfigState.value.responseState)
    }

    @Test
    fun `late owner read is retained when the user route reads only the owner`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode =
            Node(
                num = 456,
                user = User.Builder().also { wb -> wb.id = "!456" }.build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.7.19" }.build(),
            )
        val owner =
            User.Builder()
                .also { wb ->
                    wb.id = "!456"
                    wb.long_name = "Late"
                }
                .build()
        val ownerReply = CompletableDeferred<AdminResult<User>>()

        everySuspend { adminController.getOwner(any()) } calls { ownerReply.await() }
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.loadConfigRoute(ConfigRoute.USER)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()
        assertEquals(timeoutError, viewModel.radioConfigState.value.responseState)

        // Firmware without the status message module answers one get, so the route is a single-response read
        // whatever ConfigRoute.USER.hasReadFanOut says, and the late owner still lands.
        ownerReply.complete(AdminResult.Success(owner))
        runCurrent()

        assertEquals(owner, viewModel.radioConfigState.value.userConfig)
        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
    }

    @Test
    fun `newer save supersedes a retained read and its retry`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        val staleConfig =
            Config.Builder()
                .also { wb ->
                    wb.device = Config.DeviceConfig.Builder().also { wb -> wb.node_info_broadcast_secs = 900 }.build()
                }
                .build()
        val savedConfig =
            Config.Builder()
                .also { wb ->
                    wb.device = Config.DeviceConfig.Builder().also { wb -> wb.node_info_broadcast_secs = 300 }.build()
                }
                .build()
        val readReplies = mutableListOf<CompletableDeferred<AdminResult<Config>>>()
        val saveReply = CompletableDeferred<AdminResult<Unit>>()

        everySuspend { adminController.getConfig(any(), any()) } calls
            {
                CompletableDeferred<AdminResult<Config>>().also { reply -> readReplies += reply }.await()
            }
        everySuspend { adminController.setConfig(any(), any()) } calls { saveReply.await() }
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()

        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        viewModel.setConfig(savedConfig)
        runCurrent()
        assertEquals(ResponseState.Loading(), viewModel.radioConfigState.value.responseState)

        readReplies[0].complete(AdminResult.Success(staleConfig))
        runCurrent()
        assertEquals(
            ResponseState.Loading(),
            viewModel.radioConfigState.value.responseState,
            "a superseded read must not clear the active save",
        )
        assertEquals(savedConfig.device, viewModel.radioConfigState.value.radioConfig.device)

        saveReply.complete(AdminResult.Success(Unit))
        runCurrent()
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)

        advanceTimeBy(31_000)
        runCurrent()
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    @Test
    fun `remote write keeps max retransmit terminal`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        val maxRetransmit = UiText.Resource(getStringResFrom(Routing.Error.MAX_RETRANSMIT.value))
        val config =
            Config.Builder()
                .also { wb ->
                    wb.device = Config.DeviceConfig.Builder().also { wb -> wb.node_info_broadcast_secs = 900 }.build()
                }
                .build()

        everySuspend { adminController.setConfig(any(), any()) } returns
            AdminResult.Failed(Routing.Error.MAX_RETRANSMIT)
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.setConfig(config)
        runCurrent()

        assertEquals(ResponseState.Error(maxRetransmit), viewModel.radioConfigState.value.responseState)

        advanceTimeBy(31_000)
        runCurrent()
        assertEquals(ResponseState.Error(maxRetransmit), viewModel.radioConfigState.value.responseState)
    }

    @Test
    fun nodeUnreachableOutsideARestartReportsNotConnectedAtOnce() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        everySuspend { adminController.getConfig(any(), any()) } returns AdminResult.NodeUnreachable
        viewModel = createViewModel()
        runCurrent()

        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()

        assertFalse(nodeRestartTracker.restartExpected.value)
        assertEquals(
            ResponseState.Error(UiText.Resource(Res.string.not_connected)),
            viewModel.radioConfigState.value.responseState,
        )
    }

    @Test
    fun aRequestThatThrowsReportsItsFailureAtOnce() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        everySuspend { adminController.getConfig(any(), any()) } throws IllegalStateException("radio gone")
        viewModel = createViewModel()
        runCurrent()

        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()

        assertEquals(
            ResponseState.Error(UiText.DynamicString("radio gone")),
            viewModel.radioConfigState.value.responseState,
        )
    }

    @Test
    fun answerForATimedOutRequestIsDropped() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        val owner = User.Builder().also { wb -> wb.long_name = "Late" }.build()
        val ownerReply = CompletableDeferred<AdminResult<User>>()
        everySuspend { adminController.getOwner(any()) } calls { ownerReply.await() }
        viewModel = createViewModel()
        runCurrent()

        viewModel.loadConfigRoute(ConfigRoute.USER)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()
        assertEquals(timeoutError, viewModel.radioConfigState.value.responseState)
        val userConfigBefore = viewModel.radioConfigState.value.userConfig

        // A local read is never retained past its deadline, so its token is retired and the answer has no owner.
        ownerReply.complete(AdminResult.Success(owner))
        runCurrent()

        assertEquals(userConfigBefore, viewModel.radioConfigState.value.userConfig)
        assertEquals(timeoutError, viewModel.radioConfigState.value.responseState)
    }

    @Test
    fun answerForAClearedRequestIsIgnored() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        val owner = User.Builder().also { wb -> wb.long_name = "Late" }.build()
        val ownerReply = CompletableDeferred<AdminResult<User>>()
        everySuspend { adminController.getOwner(any()) } calls { ownerReply.await() }
        viewModel = createViewModel(destNum = 456)
        runCurrent()

        viewModel.loadConfigRoute(ConfigRoute.USER)
        runCurrent()
        val userConfigBefore = viewModel.radioConfigState.value.userConfig
        viewModel.clearPacketResponse()

        ownerReply.complete(AdminResult.Success(owner))
        runCurrent()

        assertEquals(userConfigBefore, viewModel.radioConfigState.value.userConfig)
        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
    }

    @Test
    fun aSaveKeepsRunningAfterItsRequestIsCleared() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        val saveReply = CompletableDeferred<AdminResult<Unit>>()
        var saveFinished = false
        everySuspend { adminController.setOwner(any(), any()) } calls
            {
                saveReply.await().also { saveFinished = true }
            }
        viewModel = createViewModel()
        runCurrent()

        viewModel.setOwner(User.Builder().also { wb -> wb.long_name = "Saved" }.build())
        runCurrent()
        viewModel.clearPacketResponse()
        saveReply.complete(AdminResult.Success(Unit))
        runCurrent()

        // The controller projects a write onto the local cache when it returns, so dismissing must not cancel it.
        assertTrue(saveFinished)
        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
    }

    @Test
    fun `a request without an answer times out with an error`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        viewModel.setResponseStateLoading(ConfigRoute.USER)
        runCurrent()
        verifySuspend { adminController.getOwner(123) }

        // state should be loading
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        // advance time past 30 seconds
        advanceTimeBy(31_000)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Error)
    }

    // Regression: the deadline ran inside the call's coroutine, so a call cancelled from outside ended the request
    // and left the overlay loading. Main settles every request at its deadline whatever its call did.
    @Test
    fun `a request whose call is cancelled from outside still times out`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        everySuspend { adminController.getOwner(any()) } calls { throw CancellationException("session gone") }
        viewModel = createViewModel()

        viewModel.setResponseStateLoading(ConfigRoute.USER)
        runCurrent()
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        advanceTimeBy(31_000)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Error)
    }

    // Regression: a read past its deadline kept its call waiting after nothing could use the answer.
    @Test
    fun `a read past its deadline that nothing retains stops its call`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        var readCancelled = false
        everySuspend { adminController.getOwner(any()) } calls
            {
                try {
                    awaitCancellation()
                } finally {
                    readCancelled = true
                }
            }
        viewModel = createViewModel()

        viewModel.setResponseStateLoading(ConfigRoute.USER)
        runCurrent()
        advanceTimeBy(31_000)
        runCurrent()

        assertTrue(readCancelled)
    }

    // Regression: leaving the screen stopped tracking a retained remote read but left its call waiting. Main cancelled
    // the read's job when the screen closed.
    @Test
    fun `leaving the screen stops a retained remote read`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode =
            Node(
                num = 456,
                user = User.Builder().also { wb -> wb.id = "!456" }.build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.7.19" }.build(),
            )
        var readCancelled = false
        everySuspend { adminController.getOwner(any()) } calls
            {
                try {
                    awaitCancellation()
                } finally {
                    readCancelled = true
                }
            }
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        viewModel.loadConfigRoute(ConfigRoute.USER)
        runCurrent()
        advanceTimeBy(30_001)
        runCurrent()
        assertFalse(readCancelled, "a single-response remote read is retained past its deadline")

        viewModel.clearPacketResponse()
        runCurrent()

        assertTrue(readCancelled)
    }

    // Catches: the next-channel read an answer starts carrying no owner, so leaving Channels mid-list strands it.
    @Test
    fun `leaving channels mid-list cancels the next channel read`() = runTest {
        remoteViewModel()
        everySuspend { adminController.getConfig(any(), any()) } calls { awaitCancellation() }
        var channelCalls = 0
        var nextChannelCancelled = false
        // Answered after loadConfigRoute returns, as a radio's reply is.
        val firstChannel = CompletableDeferred<AdminResult<Channel>>()
        everySuspend { adminController.getChannel(any(), any()) } calls
            {
                if (channelCalls++ == 0) {
                    firstChannel.await()
                } else {
                    try {
                        awaitCancellation()
                    } catch (e: CancellationException) {
                        nextChannelCancelled = true
                        throw e
                    }
                }
            }

        val reads = viewModel.loadConfigRoute(ConfigRoute.CHANNELS)
        runCurrent()
        firstChannel.complete(
            AdminResult.Success(
                Channel.Builder()
                    .also { cb ->
                        cb.index = 0
                        cb.role = Channel.Role.PRIMARY
                    }
                    .build(),
            ),
        )
        runCurrent()
        assertEquals(2, channelCalls)
        assertFalse(nextChannelCancelled)

        viewModel.leaveConfigRoute(reads)
        runCurrent()

        assertTrue(nextChannelCancelled)
        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
    }

    private fun remoteViewModel() {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)
    }

    // Catches: leaving a config route strands the settings list disabled, because the unanswered read's Loading and
    // later timeout Error are never dismissed.
    @Test
    fun `leaving a config route with an unanswered read resets to empty and stays empty past the timeout`() = runTest {
        remoteViewModel()
        everySuspend { adminController.getConfig(any(), any()) } calls { awaitCancellation() }

        val reads = viewModel.loadConfigRoute(ConfigRoute.LORA)
        runCurrent()
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        viewModel.leaveConfigRoute(reads)

        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
        advanceTimeBy(31_000)
        runCurrent()
        assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
    }

    // Catches: a superseded entry leaving cancels the re-opened entry's read instead of its own.
    @Test
    fun `leaving a superseded route entry cancels only its own read and the re-opened read still lands`() = runTest {
        remoteViewModel()
        val replies = listOf(CompletableDeferred<AdminResult<Config>>(), CompletableDeferred<AdminResult<Config>>())
        val cancelledCalls = mutableListOf<Int>()
        var issued = 0
        everySuspend { adminController.getConfig(any(), any()) } calls
            {
                val call = issued++
                try {
                    replies[call].await()
                } catch (e: CancellationException) {
                    cancelledCalls += call
                    throw e
                }
            }

        val first = viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        assertEquals(2, issued)
        assertEquals(emptyList(), cancelledCalls)

        viewModel.leaveConfigRoute(first)
        runCurrent()

        assertEquals(listOf(0), cancelledCalls)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        replies[1].complete(AdminResult.Success(Config.Builder().build()))
        runCurrent()

        assertFalse(viewModel.radioConfigState.value.responseState is ResponseState.Loading)
    }

    // Catches: an outgoing entry disposing after a re-opened one was refused wiping the fresh screen's Error.
    @Test
    fun `leaving a superseded route entry keeps the re-opened entry's error`() = runTest {
        remoteViewModel()
        var calls = 0
        everySuspend { adminController.getConfig(any(), any()) } calls
            {
                if (calls++ == 0) awaitCancellation() else AdminResult.Failed(Routing.Error.MAX_RETRANSMIT)
            }

        val first = viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        viewModel.loadConfigRoute(ConfigRoute.DEVICE)
        runCurrent()
        val failure = UiText.Resource(getStringResFrom(Routing.Error.MAX_RETRANSMIT.value))
        assertEquals(ResponseState.Error(failure), viewModel.radioConfigState.value.responseState)

        viewModel.leaveConfigRoute(first)
        runCurrent()

        assertEquals(ResponseState.Error(failure), viewModel.radioConfigState.value.responseState)
    }
}
