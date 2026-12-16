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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.util.isRadioMuted
import org.meshtastic.core.model.util.withRadioMute
import org.meshtastic.core.repository.AdminController
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.not_connected
import org.meshtastic.core.testing.radio.FakeStaticRadioConfigRepository
import org.meshtastic.feature.settings.navigation.ConfigRoute
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.Routing
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration

@OptIn(ExperimentalCoroutinesApi::class)
class RadioConfigViewModelChannelWriteTest : RadioConfigViewModelTestBase() {
    @Test
    fun `updateChannels sends each changed channel`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val old = listOf(ChannelSettings.Builder().also { wb -> wb.name = "Old" }.build())
        val new = listOf(ChannelSettings.Builder().also { wb -> wb.name = "New" }.build())
        adminController.onSetRemoteChannel = { _, _ -> AdminResult.Success(Unit) }

        viewModel.updateChannels(new, old)

        assertTrue(adminController.callsTo(AdminController::setRemoteChannel).any { it[0] == 123 })
        assertEquals(new, viewModel.radioConfigState.value.channelList)
    }

    @Test
    fun `updateChannels writes changed channels sequentially in index order`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val channelA = ChannelSettings.Builder().also { wb -> wb.name = "A" }.build()
        val channelB = ChannelSettings.Builder().also { wb -> wb.name = "B" }.build()
        val channelC = ChannelSettings.Builder().also { wb -> wb.name = "C" }.build()
        val old = listOf(channelA, channelB, channelC)
        val new = listOf(channelA, channelC, channelB)
        val writtenIndexes = mutableListOf<Int>()
        var activeWrites = 0
        var maxConcurrentWrites = 0

        adminController.onSetRemoteChannel = { _, channel ->
            activeWrites++
            maxConcurrentWrites = maxOf(maxConcurrentWrites, activeWrites)
            writtenIndexes.add(channel.index)
            delay(1)
            activeWrites--
            AdminResult.Success(Unit)
        }

        viewModel.updateChannels(new, old)
        advanceUntilIdle()

        assertEquals(listOf(1, 2), writtenIndexes)
        assertEquals(1, maxConcurrentWrites)
        assertEquals(new, viewModel.radioConfigState.value.channelList)
        assertEquals(2, adminController.callsTo(AdminController::setRemoteChannel).count { it[0] == 123 })
    }

    @Test
    fun `updateChannels waits for all ordered writes before success`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val channelA = ChannelSettings.Builder().also { wb -> wb.name = "A" }.build()
        val channelB = ChannelSettings.Builder().also { wb -> wb.name = "B" }.build()
        val channelC = ChannelSettings.Builder().also { wb -> wb.name = "C" }.build()
        val old = listOf(channelA, channelB, channelC)
        val new = listOf(channelA, channelC, channelB)
        val writeReplies = mutableListOf<CompletableDeferred<AdminResult<Unit>>>()

        adminController.onSetRemoteChannel = { _, _ ->
            CompletableDeferred<AdminResult<Unit>>().also { reply -> writeReplies += reply }.await()
        }

        viewModel.updateChannels(new, old)
        runCurrent()

        writeReplies[0].complete(AdminResult.Success(Unit))
        runCurrent()

        val midBatchState = viewModel.radioConfigState.value.responseState
        assertTrue(midBatchState is ResponseState.Loading)
        assertEquals(2, midBatchState.total)
        assertEquals(1, midBatchState.completed)

        advanceTimeBy(MANUAL_CHANNEL_WRITE_DELAY.inWholeMilliseconds)
        runCurrent()

        writeReplies[1].complete(AdminResult.Success(Unit))
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    @Test
    fun `routing error stops remaining manual channel writes`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        val old =
            listOf(
                ChannelSettings.Builder().also { wb -> wb.name = "A" }.build(),
                ChannelSettings.Builder().also { wb -> wb.name = "B" }.build(),
                ChannelSettings.Builder().also { wb -> wb.name = "C" }.build(),
            )
        val new = listOf(old[0], old[2], old[1])
        val writtenIndexes = mutableListOf<Int>()
        val firstWriteReply = CompletableDeferred<AdminResult<Unit>>()

        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        adminController.onSetRemoteChannel = { _, channel ->
            writtenIndexes += channel.index
            firstWriteReply.await()
        }

        viewModel.updateChannels(new, old)
        runCurrent()
        assertEquals(listOf(1), writtenIndexes)

        firstWriteReply.complete(AdminResult.Failed(Routing.Error.MAX_RETRANSMIT))
        runCurrent()
        advanceTimeBy(MANUAL_CHANNEL_WRITE_DELAY.inWholeMilliseconds + 1)
        runCurrent()

        assertEquals(listOf(1), writtenIndexes, "a terminal response must invalidate the rest of the batch")
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Error)
    }

    @Test
    fun `routing error cancels manual channel batches queued behind the active batch`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        val old =
            listOf(
                ChannelSettings.Builder().also { wb -> wb.name = "A" }.build(),
                ChannelSettings.Builder().also { wb -> wb.name = "B" }.build(),
                ChannelSettings.Builder().also { wb -> wb.name = "C" }.build(),
            )
        val firstUpdate = listOf(old[0], old[2], old[1])
        val secondUpdate = listOf(old[0], ChannelSettings.Builder().also { wb -> wb.name = "D" }.build(), old[2])
        val writtenIndexes = mutableListOf<Int>()
        val firstWriteReply = CompletableDeferred<AdminResult<Unit>>()

        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        adminController.onSetRemoteChannel = { _, channel ->
            writtenIndexes += channel.index
            firstWriteReply.await()
        }

        viewModel.updateChannels(firstUpdate, old)
        runCurrent()
        viewModel.updateChannels(secondUpdate, old)
        runCurrent()

        firstWriteReply.complete(AdminResult.Failed(Routing.Error.MAX_RETRANSMIT))
        runCurrent()
        advanceUntilIdle()

        assertEquals(listOf(1), writtenIndexes, "terminal invalidation must cancel active and queued channel batches")
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Error)
    }

    @Test
    fun updateChannelsReconcilesAppliedChannelWritesWhenAWriteIsRefused() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        val old = fourChannelFixture()
        val (channelA, _, _, channelD) = old
        val new = listOf(channelA, channelD)
        val partiallyApplied = listOf(channelA, channelD, old[2], old[3])
        val writtenIndexes = mutableListOf<Int>()

        // Kept off the fake: it applies replaceAllSettings to channelSetFlow, which re-derives channelList, so the
        // channelList assertion below could no longer tell whether the view model committed it itself.
        val repository =
            FakeStaticRadioConfigRepository(channelSet = ChannelSet.Builder().also { wb -> wb.settings = old }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel(radioConfigRepository = repository)
        runCurrent()

        adminController.onSetRemoteChannel = { _, channel ->
            writtenIndexes.add(channel.index)
            if (channel.index == 1) AdminResult.Success(Unit) else AdminResult.Failed(Routing.Error.NO_CHANNEL)
        }

        viewModel.updateChannels(new, old)
        advanceUntilIdle()

        assertEquals(listOf(1, 2), writtenIndexes)
        assertEquals(partiallyApplied, viewModel.radioConfigState.value.channelList)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Error)
        // replaceAllSettings re-keys the conversations itself, so the partial set must still reach it.
        assertContains(repository.replacedSettings, partiallyApplied)
    }

    // Regression: a write counted as applied once it was launched, so a refused write reached the channel list and
    // replaceAllSettings as if the node had taken it.
    @Test
    fun `a refused channel write is not counted as applied`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        val old = fourChannelFixture()
        val (channelA, _, _, channelD) = old
        val writeReply = CompletableDeferred<AdminResult<Unit>>()

        val repository =
            FakeStaticRadioConfigRepository(channelSet = ChannelSet.Builder().also { wb -> wb.settings = old }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel(radioConfigRepository = repository)
        runCurrent()

        adminController.onSetRemoteChannel = { _, _ -> writeReply.await() }

        viewModel.updateChannels(listOf(channelA, channelD), old)
        runCurrent()
        writeReply.complete(AdminResult.Failed(Routing.Error.NO_CHANNEL))
        advanceUntilIdle()

        assertEquals(old, viewModel.radioConfigState.value.channelList)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Error)
        assertEquals(emptyList(), repository.replacedSettings)
    }

    @Test
    fun `a manual channel write waits for its answer before the next is sent`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()
        val (channelA, channelB, channelC) = fourChannelFixture()
        val writeReplies = mutableListOf<CompletableDeferred<AdminResult<Unit>>>()

        adminController.onSetRemoteChannel = { _, _ ->
            CompletableDeferred<AdminResult<Unit>>().also { reply -> writeReplies += reply }.await()
        }

        viewModel.updateChannels(listOf(channelA, channelC, channelB), listOf(channelA, channelB, channelC))
        runCurrent()
        advanceTimeBy(2 * MANUAL_CHANNEL_WRITE_DELAY.inWholeMilliseconds)
        runCurrent()

        assertEquals(1, writeReplies.size)
    }

    // Regression: an unanswered channel write past its deadline left the batch waiting, holding every later batch.
    @Test
    fun `a channel write with no answer by its deadline stops the batch and lets the next one run`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        val old = fourChannelFixture()
        val (channelA, _, channelC, channelD) = old
        val partiallyApplied = listOf(channelA, channelD, channelC, channelD)
        val writtenIndexes = mutableListOf<Int>()

        val repository =
            FakeStaticRadioConfigRepository(channelSet = ChannelSet.Builder().also { wb -> wb.settings = old }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel(radioConfigRepository = repository)
        runCurrent()

        adminController.onSetRemoteChannel = { _, channel ->
            writtenIndexes += channel.index
            if (writtenIndexes.size == 2) CompletableDeferred<AdminResult<Unit>>().await()
            AdminResult.Success(Unit)
        }

        viewModel.updateChannels(listOf(channelA, channelD), old)
        runCurrent()
        advanceTimeBy(MANUAL_CHANNEL_WRITE_DELAY.inWholeMilliseconds + 31_000)
        runCurrent()

        assertEquals(listOf(1, 2), writtenIndexes)
        assertEquals(partiallyApplied, viewModel.radioConfigState.value.channelList)
        assertEquals(timeoutError, viewModel.radioConfigState.value.responseState)
        assertContains(repository.replacedSettings, partiallyApplied)

        viewModel.updateChannels(listOf(channelA, channelC), partiallyApplied)
        advanceUntilIdle()

        assertTrue(writtenIndexes.size > 2)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    // Regression: dismissing the dialog mid-batch left the batch flag set, so the next save stuck on loading.
    @Test
    fun `dismissing the dialog mid-batch lets the next save complete`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()
        val (channelA, channelB, channelC) = fourChannelFixture()
        val writeReply = CompletableDeferred<AdminResult<Unit>>()

        adminController.onSetRemoteChannel = { _, _ -> writeReply.await() }
        adminController.onSetConfig = { _, _ -> AdminResult.Success(Unit) }

        viewModel.updateChannels(listOf(channelA, channelC, channelB), listOf(channelA, channelB, channelC))
        runCurrent()
        viewModel.clearPacketResponse()
        runCurrent()

        viewModel.setConfig(
            Config.Builder()
                .also { wb ->
                    wb.display = Config.DisplayConfig.Builder().also { wb -> wb.screen_on_secs = 60 }.build()
                }
                .build(),
        )
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    @Test
    fun `a remote read finishing in a pacing gap leaves the manual batch running`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        val (channelA, channelB, channelC) = fourChannelFixture()
        val old = listOf(channelA, channelB, channelC)
        val new = listOf(channelA, channelC, channelB)
        val writtenIndexes = mutableListOf<Int>()

        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)
        adminController.onSetRemoteChannel = { _, channel ->
            writtenIndexes += channel.index
            AdminResult.Success(Unit)
        }
        adminController.onGetConfig = { _, _ -> AdminResult.Success(Config.Builder().build()) }

        viewModel.updateChannels(new, old)
        runCurrent()
        assertEquals(listOf(1), writtenIndexes)

        viewModel.loadConfigRoute(ConfigRoute.DISPLAY)
        runCurrent()
        advanceUntilIdle()

        assertEquals(listOf(1, 2), writtenIndexes)
        assertEquals(new, viewModel.radioConfigState.value.channelList)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    @Test
    fun `a channel write answered with a lost link in a restart window stops the batch at once`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        val (channelA, channelB, channelC) = fourChannelFixture()
        val old = listOf(channelA, channelB, channelC)
        val writtenIndexes = mutableListOf<Int>()

        radioConfigRepository.setChannelSet(ChannelSet.Builder().also { wb -> wb.settings = old }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()
        runCurrent()
        adminController.onSetRemoteChannel = { _, channel ->
            writtenIndexes += channel.index
            AdminResult.NodeUnreachable
        }

        nodeRestartTracker.expectRestart()
        viewModel.updateChannels(listOf(channelA, channelC, channelB), old)
        runCurrent()

        assertEquals(
            ResponseState.Error(UiText.Resource(Res.string.not_connected)),
            viewModel.radioConfigState.value.responseState,
        )
        advanceUntilIdle()
        assertEquals(listOf(1), writtenIndexes)
        assertEquals(old, viewModel.radioConfigState.value.channelList)
    }

    // Regression: an acknowledged write was counted only once the batch resumed, so a dismissal in between dropped it
    // from the reconcile.
    @Test
    fun `a write acknowledged just before dismissal is kept in the reconcile`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        val old = fourChannelFixture()
        val (channelA, _, _, channelD) = old
        val reconciled = listOf(channelA, channelD, ChannelSettings.Builder().build(), channelD)
        val writeReplies = mutableListOf<CompletableDeferred<AdminResult<Unit>>>()

        val repository =
            FakeStaticRadioConfigRepository(channelSet = ChannelSet.Builder().also { wb -> wb.settings = old }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel(radioConfigRepository = repository)
        runCurrent()
        adminController.onSetRemoteChannel = { _, _ ->
            CompletableDeferred<AdminResult<Unit>>().also { reply -> writeReplies += reply }.await()
        }
        // Dismisses the dialog as the second acknowledgement lands, before the batch resumes from it.
        backgroundScope.launch {
            viewModel.radioConfigState.first { (it.responseState as? ResponseState.Loading)?.completed == 2 }
            viewModel.clearPacketResponse()
        }

        viewModel.updateChannels(listOf(channelA, channelD), old)
        runCurrent()
        writeReplies[0].complete(AdminResult.Success(Unit))
        runCurrent()
        advanceTimeBy(MANUAL_CHANNEL_WRITE_DELAY.inWholeMilliseconds)
        runCurrent()
        writeReplies[1].complete(AdminResult.Success(Unit))
        advanceUntilIdle()

        assertEquals(2, writeReplies.size)
        assertEquals(reconciled, viewModel.radioConfigState.value.channelList)
        assertContains(repository.replacedSettings, reconciled)
    }

    @Test
    fun `updateChannels serializes overlapping channel saves`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        val old = fourChannelFixture()
        val (channelA, _, channelC, channelD) = old
        val firstNew = listOf(channelA, channelD)
        val secondNew = listOf(channelA, channelC)
        val writtenChannels = mutableListOf<String>()
        var firstWrite = true

        radioConfigRepository.setChannelSet(ChannelSet.Builder().also { wb -> wb.settings = old }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()
        runCurrent()

        adminController.onSetRemoteChannel = { _, channel ->
            writtenChannels.add("${channel.index}:${channel.role}:${channel.settings?.name.orEmpty()}")
            if (firstWrite) {
                firstWrite = false
                delay(10_000)
            }
            AdminResult.Success(Unit)
        }

        viewModel.updateChannels(firstNew, old)
        runCurrent()
        viewModel.updateChannels(secondNew, old)
        advanceUntilIdle()

        assertEquals(listOf("1:SECONDARY:D", "2:DISABLED:", "3:DISABLED:", "1:SECONDARY:C"), writtenChannels)
        assertEquals(secondNew, viewModel.radioConfigState.value.channelList)
    }

    @Test
    fun `updateChannels does not start manual batch while another radio request is pending`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val old = listOf(ChannelSettings.Builder().also { wb -> wb.name = "Old" }.build())
        val new = listOf(ChannelSettings.Builder().also { wb -> wb.name = "New" }.build())

        val ownerReply = CompletableDeferred<AdminResult<User>>()
        adminController.onGetOwner = { ownerReply.await() }

        viewModel.setResponseStateLoading(ConfigRoute.USER)
        runCurrent()

        viewModel.updateChannels(new, old)
        runCurrent()

        assertEquals(ConfigRoute.USER.name, viewModel.radioConfigState.value.route)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)
        assertEquals(0, adminController.callsTo(AdminController::setRemoteChannel).size)

        advanceUntilIdle()
    }

    @Test
    fun `aborted manual batch preserves unrelated pending request`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        val old = fourChannelFixture()
        val (channelA, _, _, channelD) = old
        val new = listOf(channelA, channelD)
        val owner =
            User.Builder()
                .also { wb ->
                    wb.id = "!123"
                    wb.long_name = "Updated"
                }
                .build()
        val ownerReply = CompletableDeferred<AdminResult<User>>()

        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        // Kept off the fake: its replaceAllSettings cannot throw or call back into the view model.
        val repository = FakeStaticRadioConfigRepository()
        viewModel = createViewModel(radioConfigRepository = repository)

        adminController.onGetOwner = { ownerReply.await() }
        adminController.onSetRemoteChannel = { _, _ -> AdminResult.Success(Unit) }
        // The batch aborts after its writes were issued, with an owner read registered in the meantime.
        repository.onReplaceAllSettings = {
            viewModel.setResponseStateLoading(ConfigRoute.USER)
            throw IllegalStateException("boom")
        }

        viewModel.updateChannels(new, old)
        runCurrent()
        advanceTimeBy(2 * MANUAL_CHANNEL_WRITE_DELAY.inWholeMilliseconds)
        runCurrent()
        assertContains(adminController.callsTo(AdminController::getOwner), listOf(123))

        ownerReply.complete(AdminResult.Success(owner))
        runCurrent()

        assertEquals(owner, viewModel.radioConfigState.value.userConfig)
    }

    @Test
    fun `applyManualChannelUpdatePlan paces writes except after final channel`() = runTest {
        val channelA =
            Channel.Builder()
                .also { wb ->
                    wb.index = 1
                    wb.role = Channel.Role.SECONDARY
                    wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "A" }.build()
                }
                .build()
        val channelB =
            Channel.Builder()
                .also { wb ->
                    wb.index = 2
                    wb.role = Channel.Role.DISABLED
                    wb.settings = ChannelSettings.Builder().build()
                }
                .build()
        val channelC =
            Channel.Builder()
                .also { wb ->
                    wb.index = 3
                    wb.role = Channel.Role.DISABLED
                    wb.settings = ChannelSettings.Builder().build()
                }
                .build()
        val writtenIndexes = mutableListOf<Int>()
        val delays = mutableListOf<Duration>()

        applyManualChannelUpdatePlan(
            updatePlan = listOf(channelA, channelB, channelC),
            currentSettings = listOf(ChannelSettings.Builder().also { wb -> wb.name = "old" }.build()),
            writeChannel = { channel, acknowledge ->
                writtenIndexes.add(channel.index)
                acknowledge()
            },
            delayFn = { delays.add(it) },
        )

        assertEquals(listOf(1, 2, 3), writtenIndexes)
        assertEquals(listOf(MANUAL_CHANNEL_WRITE_DELAY, MANUAL_CHANNEL_WRITE_DELAY), delays)
    }

    @Test
    fun `applyManualChannelUpdatePlan invokes onInterrupted when writeChannel fails mid-plan`() = runTest {
        val channelA =
            Channel.Builder()
                .also { wb ->
                    wb.index = 1
                    wb.role = Channel.Role.SECONDARY
                    wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "A" }.build()
                }
                .build()
        val channelB =
            Channel.Builder()
                .also { wb ->
                    wb.index = 2
                    wb.role = Channel.Role.SECONDARY
                    wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "B" }.build()
                }
                .build()
        val channelC =
            Channel.Builder()
                .also { wb ->
                    wb.index = 3
                    wb.role = Channel.Role.SECONDARY
                    wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "C" }.build()
                }
                .build()
        val writtenIndexes = mutableListOf<Int>()

        var interrupted: InterruptedManualChannelUpdate? = null

        val error =
            assertFailsWith<IllegalStateException> {
                applyManualChannelUpdatePlan(
                    updatePlan = listOf(channelA, channelB, channelC),
                    currentSettings = listOf(ChannelSettings.Builder().also { wb -> wb.name = "old" }.build()),
                    writeChannel = { channel, acknowledge ->
                        writtenIndexes.add(channel.index)
                        if (channel.index == 2) throw IllegalStateException("boom")
                        acknowledge()
                    },
                    onInterrupted = { interrupted = it },
                    delayFn = {},
                )
            }

        assertEquals("boom", error.message)
        // Channel A (index 1) completed before channel B (index 2) threw.
        assertEquals(listOf(1, 2), writtenIndexes)
        assertNotNull(interrupted)
        assertEquals(1, interrupted.appliedWriteCount)
        assertEquals("A", interrupted.appliedSettings[1].name)
    }

    @Test
    fun `manual channel batch is not completed as success by a stale restart window`() = runTest {
        // A prior local MAY_RESTART save opened the 90s restart window, but the node never actually rebooted (stayed
        // Connected, so onConnected never re-fired to close it early). A manual channel batch shares the save shape
        // (empty route + Loading); a transient drop inside the stale window must not flip the incomplete batch to
        // success and silently misreport a partial channel write.
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))

        viewModel = createViewModel()
        runCurrent()

        nodeRestartTracker.expectRestart()

        // Enqueue a manual channel batch; its write is never answered.
        viewModel.updateChannels(
            listOf(ChannelSettings.Builder().also { wb -> wb.name = "New" }.build()),
            listOf(ChannelSettings.Builder().also { wb -> wb.name = "Old" }.build()),
        )
        runCurrent()

        assertTrue(nodeRestartTracker.restartExpected.value)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        // Transient transport drop inside the stale restart window.
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        runCurrent()

        assertFalse(viewModel.radioConfigState.value.responseState is ResponseState.Success)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)
    }

    // Regression: the batch exclusion in the deadline's restart-won rule dropped, which would report an incomplete
    // channel write as success inside a stale restart window.
    @Test
    fun `a manual channel batch with no answer ends in a timeout error inside a stale restart window`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel()
        runCurrent()

        nodeRestartTracker.expectRestart()
        viewModel.updateChannels(
            listOf(ChannelSettings.Builder().also { wb -> wb.name = "New" }.build()),
            listOf(ChannelSettings.Builder().also { wb -> wb.name = "Old" }.build()),
        )
        runCurrent()
        assertTrue(nodeRestartTracker.restartExpected.value)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        advanceTimeBy(31_000)
        runCurrent()

        assertEquals(timeoutError, viewModel.radioConfigState.value.responseState)
    }

    private fun connectLocalRadioThatMutesChannels() {
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        nodeRepository.setNodes(
            listOf(
                nodeNumbered(123)
                    .copy(metadata = DeviceMetadata.Builder().also { it.firmware_version = "2.8.3" }.build()),
            ),
        )
        viewModel = createViewModel()
    }

    @Test
    fun `a save keeps a mute set on the radio since its channels were read`() = runTest {
        connectLocalRadioThatMutesChannels()
        val old = fourChannelFixture().take(2)
        val new = listOf(old[0], old[1].newBuilder().also { it.uplink_enabled = true }.build())
        // The radio's own screen muted channel 1 after the editor read it.
        adminController.onGetChannel = { _, index ->
            val settings = old[index].withRadioMute(index == 1)
            AdminResult.Success(
                Channel.Builder()
                    .also { cb ->
                        cb.index = index
                        cb.settings = settings
                    }
                    .build(),
            )
        }
        val written = mutableListOf<Channel>()
        adminController.onSetRemoteChannel = { _, channel ->
            written += channel
            AdminResult.Success(Unit)
        }

        viewModel.updateChannels(new, old)
        advanceUntilIdle()

        assertTrue(written.single { it.index == 1 }.settings?.isRadioMuted == true)
        assertTrue(viewModel.radioConfigState.value.channelList[1].isRadioMuted)
    }

    @Test
    fun `a save that cannot read the radio's mutes writes nothing`() = runTest {
        connectLocalRadioThatMutesChannels()
        val old = fourChannelFixture().take(2)
        val new = listOf(old[0], old[1].newBuilder().also { it.uplink_enabled = true }.build())
        adminController.onSetRemoteChannel = { _, _ -> AdminResult.Success(Unit) }

        viewModel.updateChannels(new, old)
        advanceUntilIdle()

        assertEquals(0, adminController.callsTo(AdminController::setRemoteChannel).size)
    }
}
