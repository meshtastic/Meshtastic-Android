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
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakeMeshDataHandler
import org.meshtastic.core.testing.packet.FakePacketHandler
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MessagingControllerImplTest {

    private val packetHandler = FakePacketHandler()
    private val nodeManager = FakeNodeManager()
    private val dataHandler = FakeMeshDataHandler()
    private val packetRepository = FakePacketRepository()
    private val analytics = FakePlatformAnalytics()
    private val contactKey = "0!12345678"

    /** The controller under test; [scope] only backs the admin session these send paths never touch. */
    private fun controller(scope: CoroutineScope) = MessagingControllerImpl(
        packetHandler = packetHandler,
        sessionAdmin = SessionAdmin(FakeRadioInterfaceService(scope), scope.asServiceScope()),
        nodeManager = nodeManager,
        nodeRepository = FakeNodeRepository(),
        dataHandler = lazy { dataHandler },
        analytics = analytics,
        packetRepository = lazy { packetRepository },
    )

    @Test
    fun `a queued claim submits once through the packet handler and inserts no unscoped history`() = runTest {
        nodeManager.myNodeNum.value = MY_NODE_NUM
        val admitted = DatabaseSource()
        val claim = queuedClaim(admitted)

        controller(backgroundScope).sendQueuedMessage(claim)

        // Queued submission went through, so the empty history below is the claim gate and not an early refusal.
        assertEquals(listOf(claim), packetHandler.sentQueuedClaims)
        assertEquals(listOf(admitted), packetHandler.sentAdmittedSources)
        assertEquals(1, packetHandler.sentPackets.size)
        assertTrue(dataHandler.rememberedPackets.isEmpty())
    }

    @Test
    fun `an uncertain queued handoff propagates without recording success or a second history row`() = runTest {
        val claim = queuedClaim(packetRepository.activeSource())
        val uncertain = IllegalStateException("submission uncertain")
        packetHandler.onSendData = { throw uncertain }

        val failure = assertFailsWith<IllegalStateException> { controller(backgroundScope).sendQueuedMessage(claim) }

        assertSame(uncertain, failure)
        assertEquals(listOf(claim), packetHandler.sentQueuedClaims)
        assertTrue(dataHandler.rememberedPackets.isEmpty())
        assertTrue(analytics.events.isEmpty())
    }

    @Test
    fun `a rejected queued handoff reaches the queue owner without reporting a send`() = runTest {
        val claim = queuedClaim(packetRepository.activeSource())
        val rejection = RadioRequestRejectedException("Queued send")
        packetHandler.sendDataFailure = rejection

        val failure =
            assertFailsWith<RadioRequestRejectedException> { controller(backgroundScope).sendQueuedMessage(claim) }

        assertSame(rejection, failure)
        assertTrue(packetHandler.sentQueuedClaims.isEmpty())
        assertTrue(dataHandler.rememberedPackets.isEmpty())
        assertTrue(analytics.events.isEmpty())
    }

    @Test
    fun `a send without an admitted source remembers the packet once for the local node`() = runTest {
        nodeManager.myNodeNum.value = MY_NODE_NUM
        val packet = DataPacket(to = contactKey, channel = 0, text = "hello")

        controller(backgroundScope).sendMessage(packet)

        assertEquals(listOf<DatabaseSource?>(null), packetHandler.sentAdmittedSources)
        val remembered = dataHandler.rememberedPackets.single()
        assertSame(packet, remembered.dataPacket)
        assertEquals(MY_NODE_NUM, remembered.myNodeNum)
        assertFalse(remembered.updateNotification)
        assertNull(remembered.session)
    }

    @Test
    fun `an ambiguous unqueued send propagates without retrying or recording a message`() = runTest {
        nodeManager.myNodeNum.value = MY_NODE_NUM
        val ambiguous = IllegalStateException("submission uncertain")
        packetHandler.onSendData = { throw ambiguous }
        val packet = DataPacket(to = contactKey, channel = 0, text = "hello")

        val failure = assertFailsWith<IllegalStateException> { controller(backgroundScope).sendMessage(packet) }

        assertSame(ambiguous, failure)
        assertEquals(1, packetHandler.sentPackets.size)
        assertTrue(dataHandler.rememberedPackets.isEmpty())
        assertTrue(analytics.events.isEmpty())
        assertTrue(analytics.actions.isEmpty())
    }

    @Test
    fun `an ambiguous reaction propagates without retrying or recording a reaction`() = runTest {
        nodeManager.myNodeNum.value = MY_NODE_NUM
        val ambiguous = IllegalStateException("submission uncertain")
        packetHandler.onSendData = { throw ambiguous }

        val failure =
            assertFailsWith<IllegalStateException> {
                controller(backgroundScope).sendReaction("+", 77, contactKey, packetRepository.activeSource())
            }

        assertSame(ambiguous, failure)
        assertEquals(1, packetHandler.sentPackets.size)
        assertTrue(packetRepository.insertedReactions.isEmpty())
        assertTrue(analytics.named("reaction_send").isEmpty())
    }

    @Test
    fun `a database switch after a queued claim submits inserts no history`() = runTest {
        nodeManager.myNodeNum.value = MY_NODE_NUM
        val admitted = DatabaseSource()
        val replacement = DatabaseSource()
        val claim = queuedClaim(admitted)
        // The switch lands inside sendQueuedData, after radio admission and before the history step the send runs next.
        packetHandler.onSendData = { packetRepository.publishMessageSource(replacement) }

        controller(backgroundScope).sendQueuedMessage(claim)

        assertEquals(listOf(claim), packetHandler.sentQueuedClaims)
        assertEquals(listOf(admitted), packetHandler.sentAdmittedSources)
        assertTrue(dataHandler.rememberedPackets.isEmpty())
        assertEquals("data_send", analytics.events.single().first)
    }

    private fun queuedClaim(source: DatabaseSource): QueuedClaim.Claimed = QueuedClaim.Claimed(
        persisted =
        PersistedPacket(
            id = PersistedPacketId(myNodeNum = MY_NODE_NUM, uuid = 7L),
            packet = DataPacket(to = contactKey, channel = 0, text = "hello"),
            source = source,
            attemptToken = 11L,
        ),
        owner = DatabaseOwner("storage-1"),
    )

    private companion object {
        private const val MY_NODE_NUM = 1234
    }
}
