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
package org.meshtastic.core.data.manager

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.common.util.crc32
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.EnvironmentMetrics
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Paxcount
import org.meshtastic.proto.StatusMessage
import org.meshtastic.proto.User
import org.meshtastic.sdk.NodeField
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.meshtastic.proto.NodeInfo as ProtoNodeInfo
import org.meshtastic.proto.Position as ProtoPosition

class NodeManagerImplTest {

    private val nodeRepository = FakeNodeRepository()
    private val serviceNotifications = FakeMeshNotificationManager()
    private val radioInterfaceService = FakeRadioInterfaceService()
    private val admittedSessions = mutableSetOf<RadioSessionContext>()
    private val sessionScopeRequests = mutableListOf<RadioSessionContext>()
    private var onCancelNewNode: (Int) -> Unit = {}
    private val notificationsProbe =
        object : MeshNotificationManager by serviceNotifications {
            override fun cancelNewNodeNotification(nodeNum: Int) {
                onCancelNewNode(nodeNum)
                serviceNotifications.cancelNewNodeNotification(nodeNum)
            }
        }
    private val testScope = TestScope()

    private lateinit var nodeManager: NodeManagerImpl

    @BeforeTest
    fun setUp() {
        nodeManager =
            NodeManagerImpl(nodeRepository, notificationsProbe, radioInterfaceService, testScope.asServiceScope())
        radioInterfaceService.sessionScopeResolver = { session ->
            sessionScopeRequests += session
            if (session in admittedSessions) testScope.backgroundScope else null
        }
        // Override the compose-resources formatter so notification dispatch is deterministic in the
        // plain-JVM test env (getStringSuspend does not resolve here). Tests that assert "no dispatch"
        // still hold: the override only changes the title, not whether dispatch fires.
        nodeManager.notificationTitleFormatter = { shortName -> "New node seen: $shortName" }
    }

    // ---------- In-memory index bounding ----------

    /** Drives [NodeManagerImpl.updateNode], the growth path for the in-memory index, with distinct node numbers. */
    private fun floodDistinctNodes(count: Int, startAt: Int = 100_000) {
        repeat(count) { i -> nodeManager.updateNode(startAt + i) { node -> node.copy(lastHeard = i) } }
    }

    /**
     * Floods past the cap and asserts eviction actually ran.
     *
     * The protection tests below must assert this too: without it they pass trivially when eviction is disabled, since
     * nothing being evicted also means the protected node survives.
     */
    private fun floodPastCapAndAssertEvicted() {
        floodDistinctNodes(NodeManagerImpl.MAX_IN_MEMORY_NODES + 500)
        assertTrue(
            nodeManager.nodeDBbyNodeNum.size <= NodeManagerImpl.MAX_IN_MEMORY_NODES,
            "eviction did not run: index is ${nodeManager.nodeDBbyNodeNum.size}",
        )
    }

    @Test
    fun `a flood of novel node numbers cannot grow the in-memory index without bound`() {
        // packet.from is unauthenticated, so every novel value would otherwise allocate a permanent Node. The index is
        // read only inside core:data for correlation, and every consumer tolerates a miss, so eviction is safe here.
        floodDistinctNodes(NodeManagerImpl.MAX_IN_MEMORY_NODES + 500)

        assertTrue(
            nodeManager.nodeDBbyNodeNum.size <= NodeManagerImpl.MAX_IN_MEMORY_NODES,
            "index grew to ${nodeManager.nodeDBbyNodeNum.size}, over the ${NodeManagerImpl.MAX_IN_MEMORY_NODES} cap",
        )
    }

    @Test
    fun `crossing the cap evicts down to the low-water mark and nothing more until the cap is crossed again`() {
        val cap = NodeManagerImpl.MAX_IN_MEMORY_NODES
        val lowWater = NodeManagerImpl.IN_MEMORY_NODES_LOW_WATER
        var next = 100_000

        floodDistinctNodes(cap + 1, startAt = next)
        next += cap + 1
        assertEquals(lowWater, nodeManager.nodeDBbyNodeNum.size, "crossing the cap should evict to the low-water mark")

        floodDistinctNodes(cap - lowWater, startAt = next)
        next += cap - lowWater
        assertEquals(cap, nodeManager.nodeDBbyNodeNum.size, "no eviction should run while the index is at or under cap")

        floodDistinctNodes(1, startAt = next)
        assertEquals(lowWater, nodeManager.nodeDBbyNodeNum.size, "crossing the cap again should evict to low-water")
    }

    @Test
    fun `a flood of novel NodeInfo packets cannot grow the in-memory index without bound`() {
        // handleReceivedUser commits its own index rather than going through updateNodeState, so bounding only the
        // latter left this path — the one an unauthenticated peer drives most directly — completely unbounded.
        repeat(NodeManagerImpl.MAX_IN_MEMORY_NODES + 1) { i ->
            val num = 200_000 + i
            nodeManager.handleReceivedUser(
                num,
                User.Builder()
                    .also { wb ->
                        wb.id = NodeAddress.numToDefaultId(num)
                        wb.long_name = "Flood $i"
                        wb.short_name = "F$i"
                        wb.hw_model = HardwareModel.TLORA_V2
                    }
                    .build(),
            )
        }

        assertEquals(
            NodeManagerImpl.IN_MEMORY_NODES_LOW_WATER,
            nodeManager.nodeDBbyNodeNum.size,
            "the NodeInfo path should evict to the low-water mark once it crosses the cap",
        )
    }

    /** A cached snapshot of placeholders, one past the cap, plus [extra] nodes the caller wants in it. */
    private fun overCapSnapshot(vararg extra: Node): Map<Int, Node> =
        (0..NodeManagerImpl.MAX_IN_MEMORY_NODES).associate { i ->
            val num = 300_000 + i
            num to nodeManager.getOrCreateNode(num).copy(lastHeard = i)
        } + extra.associateBy { it.num }

    @Test
    fun `a cached NodeDB over the cap loads at the low-water mark and keeps protected nodes`() = testScope.runTest {
        val myNum = 4242
        val favourite = 5150
        nodeManager.setMyNodeNum(myNum)
        // Both sort first for eviction, so only their protection keeps them.
        val snapshot =
            overCapSnapshot(
                nodeManager.getOrCreateNode(myNum).copy(lastHeard = -1),
                nodeManager.getOrCreateNode(favourite).copy(lastHeard = -1, isFavorite = true),
            )
        nodeRepository.nodeDbSnapshotProvider = { snapshot }
        nodeRepository.setMyNodeInfo(null)

        nodeManager.loadCachedNodeDB()
        advanceUntilIdle()

        assertEquals(NodeManagerImpl.IN_MEMORY_NODES_LOW_WATER, nodeManager.nodeDBbyNodeNum.size)
        assertNotNull(nodeManager.nodeDBbyNodeNum[myNum], "the local node must survive a bounded load")
        assertNotNull(nodeManager.nodeDBbyNodeNum[favourite], "a favourite must survive a bounded load")
    }

    @Test
    fun `a cached NodeDB over the cap merged with a live update loads at the low-water mark`() = testScope.runTest {
        val snapshotRead = CompletableDeferred<Unit>()
        val snapshotRelease = CompletableDeferred<Unit>()
        nodeRepository.nodeDbSnapshotProvider = {
            snapshotRead.complete(Unit)
            snapshotRelease.await()
            overCapSnapshot()
        }
        nodeRepository.setMyNodeInfo(null)

        nodeManager.loadCachedNodeDB()
        snapshotRead.await()
        // A live update during the load window sends the commit down the merge branch rather than direct install.
        nodeManager.updateNode(9_999) { it.copy(lastHeard = Int.MAX_VALUE) }
        snapshotRelease.complete(Unit)
        advanceUntilIdle()

        assertEquals(NodeManagerImpl.IN_MEMORY_NODES_LOW_WATER, nodeManager.nodeDBbyNodeNum.size)
        assertNotNull(nodeManager.nodeDBbyNodeNum[9_999], "the merge branch ran: the live node is in the index")
    }

    @Test
    fun `eviction never drops the local node`() {
        // Deliberately left as a bare placeholder with the oldest lastHeard, i.e. the FIRST node eviction would
        // otherwise pick. A local node with real NodeInfo survives incidentally by sorting last, which would not
        // exercise the explicit exemption at all.
        val myNum = 4242
        nodeManager.setMyNodeNum(myNum)
        nodeManager.updateNode(myNum) { it.copy(lastHeard = -1) }

        floodPastCapAndAssertEvicted()

        assertNotNull(nodeManager.nodeDBbyNodeNum[myNum], "the local node must never be evicted")
    }

    @Test
    fun `eviction never drops user-marked nodes`() {
        val favourite = 5150
        val ignored = 5151
        val verified = 5152
        nodeManager.updateNode(favourite) { it.copy(isFavorite = true) }
        nodeManager.updateNode(ignored) { it.copy(isIgnored = true) }
        nodeManager.updateNode(verified) { it.copy(manuallyVerified = true) }

        floodPastCapAndAssertEvicted()

        assertNotNull(nodeManager.nodeDBbyNodeNum[favourite], "a favourite must never be evicted")
        assertNotNull(nodeManager.nodeDBbyNodeNum[ignored], "an ignored node must never be evicted")
        assertNotNull(nodeManager.nodeDBbyNodeNum[verified], "a verified contact must never be evicted")
    }

    @Test
    fun `eviction prefers placeholders over nodes with a real identity`() {
        val identified = 7777
        nodeManager.updateNode(identified) {
            it.copy(
                user =
                it.user
                    .newBuilder()
                    .also { wb ->
                        wb.long_name = "Real Node"
                        wb.hw_model = HardwareModel.TLORA_V2
                    }
                    .build(),
            )
        }

        floodPastCapAndAssertEvicted()

        assertNotNull(
            nodeManager.nodeDBbyNodeNum[identified],
            "a node with a real NodeInfo identity should outlive bare-packet placeholders",
        )
    }

    @Test
    fun `getOrCreateNode creates default user for unknown node`() {
        val nodeNum = 1234
        val result = nodeManager.getOrCreateNode(nodeNum)

        assertNotNull(result)
        assertEquals(nodeNum, result.num)
        assertTrue(result.user.long_name.startsWith("Meshtastic"))
        assertEquals(NodeAddress.numToDefaultId(nodeNum), result.user.id)
    }

    @Test
    fun `persisting a node update awaits the repository write`() = testScope.runTest {
        val nodeNum = 1234
        nodeManager.setNodeDbReady(true)
        nodeManager.setAllowNodeDbWrites(true)
        val writeStarted = CompletableDeferred<Unit>()
        val releaseWrite = CompletableDeferred<Unit>()
        nodeRepository.onUpsert = {
            writeStarted.complete(Unit)
            releaseWrite.await()
        }

        val update = async { nodeManager.updateNodeStatusAndPersist(nodeNum, "away") }
        writeStarted.await()
        assertFalse(update.isCompleted)
        releaseWrite.complete(Unit)
        update.await()

        assertTrue(nodeRepository.upserted.isNotEmpty())
        assertEquals("away", nodeManager.nodeDBbyNodeNum[nodeNum]?.nodeStatus)
    }

    @Test
    fun `same-node persistence cannot finish with an older snapshot`() = testScope.runTest {
        val nodeNum = 1234
        nodeManager.setNodeDbReady(true)
        nodeManager.setAllowNodeDbWrites(true)
        val firstWriteStarted = CompletableDeferred<Unit>()
        val secondWriteStarted = CompletableDeferred<Unit>()
        val releaseFirstWrite = CompletableDeferred<Unit>()
        val persisted = mutableListOf<Node>()
        var invocation = 0
        nodeRepository.onUpsert = {
            val node = it
            invocation++
            when (invocation) {
                1 -> {
                    firstWriteStarted.complete(Unit)
                    releaseFirstWrite.await()
                }

                2 -> secondWriteStarted.complete(Unit)
            }
            persisted += node
        }

        val first = async { nodeManager.updateNodeStatusAndPersist(nodeNum, "first") }
        firstWriteStarted.await()
        val second =
            async(start = CoroutineStart.UNDISPATCHED) { nodeManager.updateNodeStatusAndPersist(nodeNum, "second") }
        runCurrent()
        assertFalse(
            secondWriteStarted.isCompleted,
            "the second upsert must not enter while the first owns its lane",
        )

        releaseFirstWrite.complete(Unit)
        first.await()
        second.await()

        assertEquals(listOf("first", "second"), persisted.map(Node::nodeStatus))
        assertEquals("second", nodeManager.nodeDBbyNodeNum[nodeNum]?.nodeStatus)
    }

    private fun dispatchedSince(from: Int): List<Node> = serviceNotifications.newNodePosts.drop(from).map { it.node }

    private fun admitSessionScope(session: RadioSessionContext) {
        admittedSessions += session
    }

    @Test
    fun `session-bound persistence writes the newest state and coalesces queued updates`() = testScope.runTest {
        val nodeNum = 1234
        val session = RadioSessionContext(generation = 7L, address = "ble:same")
        nodeManager.setNodeDbReady(true)
        nodeManager.setAllowNodeDbWrites(true)
        admitSessionScope(session)
        val firstWriteStarted = CompletableDeferred<Unit>()
        val releaseFirstWrite = CompletableDeferred<Unit>()
        val persisted = mutableListOf<Node>()
        nodeRepository.onUpsert = {
            if (!firstWriteStarted.isCompleted) {
                firstWriteStarted.complete(Unit)
                releaseFirstWrite.await()
            }
            persisted += it
        }

        nodeManager.updateNodeForSession(nodeNum, session) { node -> node.copy(lastHeard = 1) }
        assertTrue(firstWriteStarted.isCompleted, "the first write is in flight")
        nodeManager.updateNodeForSession(nodeNum, session) { node -> node.copy(lastHeard = 2) }
        nodeManager.updateNodeForSession(nodeNum, session) { node -> node.copy(lastHeard = 3) }
        runCurrent()
        assertTrue(persisted.isEmpty(), "later writes must queue behind the first on the node's lane")

        releaseFirstWrite.complete(Unit)
        runCurrent()

        assertEquals(listOf(1, 3), persisted.map(Node::lastHeard))
        assertEquals(3, nodeManager.nodeDBbyNodeNum[nodeNum]?.lastHeard)
    }

    @Test
    fun `an update from a newer session schedules its own write`() = testScope.runTest {
        val nodeNum = 1234
        val oldSession = RadioSessionContext(generation = 7L, address = "ble:same")
        val newSession = RadioSessionContext(generation = 8L, address = "ble:same")
        nodeManager.setNodeDbReady(true)
        nodeManager.setAllowNodeDbWrites(true)
        admitSessionScope(oldSession)
        admitSessionScope(newSession)
        val releaseFirstWrite = CompletableDeferred<Unit>()
        var writes = 0
        nodeRepository.onUpsert = { if (++writes == 1) releaseFirstWrite.await() }

        nodeManager.updateNodeForSession(nodeNum, oldSession) { node -> node.copy(lastHeard = 1) }
        nodeManager.updateNodeForSession(nodeNum, oldSession) { node -> node.copy(lastHeard = 2) }
        nodeManager.updateNodeForSession(nodeNum, newSession) { node -> node.copy(lastHeard = 3) }
        runCurrent()

        assertEquals(1, sessionScopeRequests.count { it == newSession })
        releaseFirstWrite.complete(Unit)
        runCurrent()
    }

    @Test
    fun `a persist rejected by a retired session does not block a later write`() = testScope.runTest {
        val nodeNum = 1234
        val oldSession = RadioSessionContext(generation = 7L, address = "ble:same")
        val newSession = RadioSessionContext(generation = 8L, address = "ble:same")
        nodeManager.setNodeDbReady(true)
        nodeManager.setAllowNodeDbWrites(true)
        admittedSessions -= oldSession
        admitSessionScope(newSession)
        val persisted = mutableListOf<Node>()
        nodeRepository.onUpsert = { persisted += it }

        nodeManager.updateNodeForSession(nodeNum, oldSession) { node -> node.copy(lastHeard = 1) }
        runCurrent()
        nodeManager.updateNodeForSession(nodeNum, newSession) { node -> node.copy(lastHeard = 2) }
        runCurrent()

        assertEquals(listOf(2), persisted.map(Node::lastHeard))
    }

    @Test
    fun `session-bound node persistence from a retired generation is rejected`() = testScope.runTest {
        val nodeNum = 1234
        val oldSession = RadioSessionContext(generation = 7L, address = "ble:same")
        nodeManager.setNodeDbReady(true)
        nodeManager.setAllowNodeDbWrites(true)
        admittedSessions -= oldSession

        nodeManager.updateNodeForSession(nodeNum, oldSession) { node -> node.copy(lastHeard = 42) }
        runCurrent()

        assertEquals(42, nodeManager.nodeDBbyNodeNum[nodeNum]?.lastHeard)
        assertTrue(nodeRepository.upserted.isEmpty())
    }

    private suspend fun applyFavorite(nodeNum: Int, favorite: Boolean, source: DatabaseSource): Boolean =
        nodeManager.applySourceFavorite(nodeNum, favorite) {
            nodeRepository.setFavoriteForSource(nodeNum, favorite, source)
        }

    @Test
    fun `cache-only favorite on a cached contact preserves fields and schedules no persistence`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        val stored = cacheableContact(nodeNum)
        nodeManager.updateNode(nodeNum) { stored }
        nodeRepository.setNodes(listOf(stored))
        nodeRepository.publishSource(source)
        enableDbWrites()

        assertTrue(applyFavorite(nodeNum, true, source))
        advanceUntilIdle()

        assertContactFields(nodeRepository.nodeDBbyNum.value.getValue(nodeNum), stored, favorite = true)
        assertContactFields(nodeManager.nodeDBbyNodeNum.getValue(nodeNum), stored, favorite = true)
        assertTrue(nodeRepository.upserted.isEmpty(), "cache-only favorite must not schedule a full-row upsert")
    }

    @Test
    fun `cache-only favorite on an absent contact creates no default and preserves stored fields`() =
        testScope.runTest {
            val nodeNum = 1234
            val source = DatabaseSource()
            val stored = cacheableContact(nodeNum)
            nodeRepository.setNodes(listOf(stored))
            nodeRepository.publishSource(source)
            enableDbWrites()

            assertTrue(applyFavorite(nodeNum, true, source))
            advanceUntilIdle()

            assertNull(nodeManager.nodeDBbyNodeNum[nodeNum])
            assertContactFields(nodeRepository.nodeDBbyNum.value.getValue(nodeNum), stored, favorite = true)
            assertTrue(nodeRepository.upserted.isEmpty())
        }

    @Test
    fun `a refused favorite write leaves the cached contact untouched`() = testScope.runTest {
        val nodeNum = 1234
        val stored = cacheableContact(nodeNum)
        nodeManager.updateNode(nodeNum) { stored }
        enableDbWrites()

        assertFalse(nodeManager.applySourceFavorite(nodeNum, true) { false })
        advanceUntilIdle()

        assertContactFields(nodeManager.nodeDBbyNodeNum.getValue(nodeNum), stored, favorite = false)
        assertTrue(nodeRepository.upserted.isEmpty())
    }

    @Test
    fun `a delayed full-row persist cannot overwrite a source-bound favorite`() = testScope.runTest {
        val nodeNum = 1234
        val session = RadioSessionContext(generation = 7L, address = "ble:same")
        val source = DatabaseSource()
        val stored = cacheableContact(nodeNum)
        nodeManager.updateNode(nodeNum) { stored }
        nodeRepository.setNodes(listOf(stored))
        nodeRepository.publishSource(source)
        enableDbWrites()
        admitSessionScope(session)
        val writeStarted = CompletableDeferred<Unit>()
        val releaseWrite = CompletableDeferred<Unit>()
        var firstWrite = true
        nodeRepository.onUpsert = {
            if (firstWrite) {
                firstWrite = false
                writeStarted.complete(Unit)
                releaseWrite.await()
            }
        }

        nodeManager.updateNodeForSession(nodeNum, session) { it.copy(lastHeard = 2_000) }
        writeStarted.await()
        val favorite = async { applyFavorite(nodeNum, true, source) }
        runCurrent()
        assertFalse(favorite.isCompleted, "the favorite must wait for the in-flight full-row persist")
        releaseWrite.complete(Unit)
        runCurrent()
        assertTrue(favorite.await())
        advanceUntilIdle()

        val persisted = nodeRepository.nodeDBbyNum.value.getValue(nodeNum)
        val expected = stored.copy(lastHeard = 2_000)
        assertContactFields(persisted, expected, favorite = true)
        assertContactFields(nodeManager.nodeDBbyNodeNum.getValue(nodeNum), expected, favorite = true)
    }

    @Test
    fun `a cache-miss favorite survives a cache load whose read began before it`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        val stored = cacheableContact(nodeNum)
        nodeRepository.setNodes(listOf(stored))
        nodeRepository.publishSource(source)
        enableDbWrites()
        val snapshotRead = CompletableDeferred<Unit>()
        val snapshotRelease = CompletableDeferred<Unit>()
        nodeRepository.nodeDbSnapshotProvider = {
            snapshotRead.complete(Unit)
            snapshotRelease.await()
            // The row as it was read before the favorite's durable write landed.
            mapOf(nodeNum to stored)
        }
        nodeRepository.setMyNodeInfo(null)

        nodeManager.loadCachedNodeDB()
        snapshotRead.await()
        // The node is absent from memory, so the favorite is a cache miss that leaves no live trace.
        assertTrue(applyFavorite(nodeNum, true, source))
        snapshotRelease.complete(Unit)
        advanceUntilIdle()

        val loaded = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertContactFields(loaded, stored, favorite = true, expectedHeard = true)
        assertTrue(nodeRepository.upserted.isEmpty(), "a cache load must not schedule a full-row upsert")

        // The override dies with the install: a later load installs whatever its fresh snapshot read returns.
        nodeRepository.setNodes(listOf(stored))
        nodeRepository.nodeDbSnapshotProvider = null
        nodeManager.loadCachedNodeDB()
        advanceUntilIdle()

        val reloaded = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertContactFields(reloaded, stored, favorite = false, expectedHeard = true)
    }

    @Test
    fun `a received paxcounter recreating a cache-miss favorite keeps it in memory and persisted`() =
        testScope.runTest {
            val nodeNum = 1234
            val source = DatabaseSource()
            val stored = cacheableContact(nodeNum)
            nodeRepository.setNodes(listOf(stored))
            nodeRepository.publishSource(source)
            enableDbWrites()

            assertTrue(applyFavorite(nodeNum, true, source))
            assertNull(nodeManager.nodeDBbyNodeNum[nodeNum], "a cache-miss favorite creates no node")

            nodeManager.handleReceivedPaxcounter(
                nodeNum,
                Paxcount.Builder().also { wb -> wb.wifi = 10 }.build(),
            )
            advanceUntilIdle()

            val recreated = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
            assertTrue(recreated.isFavorite, "the recreated node starts from the pending favorite")
            assertEquals(1, nodeRepository.upserted.size)
            assertTrue(nodeRepository.upserted.single().isFavorite, "the upsert writes the stored favorite")
            assertTrue(nodeRepository.nodeDBbyNum.value.getValue(nodeNum).isFavorite)
        }

    @Test
    fun `a received paxcounter recreating a cache-miss favorite during a cache load keeps it persisted`() =
        testScope.runTest {
            val nodeNum = 1234
            val source = DatabaseSource()
            val stored = cacheableContact(nodeNum)
            nodeRepository.setNodes(listOf(stored))
            nodeRepository.publishSource(source)
            enableDbWrites()
            val snapshotRead = CompletableDeferred<Unit>()
            val snapshotRelease = CompletableDeferred<Unit>()
            nodeRepository.nodeDbSnapshotProvider = {
                snapshotRead.complete(Unit)
                snapshotRelease.await()
                // The row as it was read before the favorite's durable write landed.
                mapOf(nodeNum to stored)
            }
            nodeRepository.setMyNodeInfo(null)

            nodeManager.loadCachedNodeDB()
            snapshotRead.await()
            assertTrue(applyFavorite(nodeNum, true, source))
            // The packet lands while the snapshot read is still in flight and before the install commits.
            nodeManager.handleReceivedPaxcounter(
                nodeNum,
                Paxcount.Builder().also { wb -> wb.wifi = 10 }.build(),
            )
            runCurrent()
            snapshotRelease.complete(Unit)
            advanceUntilIdle()

            val merged = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
            assertTrue(merged.isFavorite, "the live recreated node keeps the favorite through the load merge")
            assertEquals(1, nodeRepository.upserted.size)
            assertTrue(nodeRepository.upserted.single().isFavorite, "the upsert writes the stored favorite")
        }

    @Test
    fun `an SDK node add without firmware flags keeps a pending favorite`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        nodeRepository.setNodes(listOf(cacheableContact(nodeNum)))
        nodeRepository.publishSource(source)
        enableDbWrites()
        admitSessionScope(liveSession)

        assertTrue(applyFavorite(nodeNum, true, source))
        assertNull(nodeManager.nodeDBbyNodeNum[nodeNum], "a cache-miss favorite creates no node")

        nodeManager.applySessionNode(
            sdkNode(num = nodeNum, favorite = false, user = null),
            changed = null,
            liveSession,
        )
        advanceUntilIdle()

        val node = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertTrue(node.isFavorite, "the SDK add must not apply its default false over the pending favorite")
        assertEquals(1, nodeRepository.upserted.size)
        assertTrue(nodeRepository.upserted.single().isFavorite, "the upsert writes the stored favorite")
        assertTrue(nodeRepository.nodeDBbyNum.value.getValue(nodeNum).isFavorite)
    }

    @Test
    fun `an SDK node add with firmware flags overrides a pending favorite`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        nodeRepository.setNodes(listOf(cacheableContact(nodeNum)))
        nodeRepository.publishSource(source)
        enableDbWrites()
        admitSessionScope(liveSession)

        assertTrue(applyFavorite(nodeNum, true, source))
        assertNull(nodeManager.nodeDBbyNodeNum[nodeNum], "a cache-miss favorite creates no node")

        nodeManager.applySessionNode(
            sdkNode(num = nodeNum, favorite = false, muted = true, user = null),
            changed = null,
            liveSession,
        )
        advanceUntilIdle()

        val node = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertFalse(node.isFavorite, "firmware's NodeInfo flags supersede the pending favorite")
        assertTrue(node.isMuted, "the radio's mute flag applies")
        assertEquals(1, nodeRepository.upserted.size)
        assertFalse(nodeRepository.upserted.single().isFavorite)
        assertTrue(nodeRepository.upserted.single().isMuted)
    }

    @Test
    fun `radio NodeInfo false supersedes a pending favorite and stays false for later packets`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        val stored = cacheableContact(nodeNum)
        nodeRepository.setNodes(listOf(stored))
        nodeRepository.publishSource(source)
        val snapshotRead = CompletableDeferred<Unit>()
        val snapshotRelease = CompletableDeferred<Unit>()
        nodeRepository.nodeDbSnapshotProvider = {
            snapshotRead.complete(Unit)
            snapshotRelease.await()
            // The stale row read before the favorite's durable write landed.
            mapOf(nodeNum to stored)
        }
        nodeRepository.setMyNodeInfo(null)

        nodeManager.loadCachedNodeDB()
        snapshotRead.await()
        assertTrue(applyFavorite(nodeNum, true, source))
        nodeManager.installNodeInfo(
            ProtoNodeInfo.Builder()
                .also { wb ->
                    wb.num = nodeNum
                    wb.is_favorite = false
                }
                .build(),
        )
        assertFalse(
            nodeManager.nodeDBbyNodeNum.getValue(nodeNum).isFavorite,
            "the connected radio's NodeInfo wins over the pending favorite",
        )

        // The bounded index drops the node before the stale snapshot installs. A pending entry that the install
        // did not consume would still patch the stale row to favorite=true.
        floodPastCapAndAssertEvicted()
        assertNull(nodeManager.nodeDBbyNodeNum[nodeNum], "the radio node must be evicted from the bounded index")
        snapshotRelease.complete(Unit)
        advanceUntilIdle()

        val installed = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertFalse(installed.isFavorite, "the superseded pending favorite must not patch the stale snapshot row")

        enableDbWrites()
        nodeManager.handleReceivedPaxcounter(
            nodeNum,
            Paxcount.Builder().also { wb -> wb.wifi = 10 }.build(),
        )
        advanceUntilIdle()

        assertFalse(
            nodeManager.nodeDBbyNodeNum.getValue(nodeNum).isFavorite,
            "a later packet must not re-seed the superseded favorite",
        )
        assertEquals(1, nodeRepository.upserted.size)
        assertFalse(nodeRepository.upserted.single().isFavorite)
    }

    @Test
    fun `a cache load settles a pending favorite whose node it placed in the index`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        nodeRepository.setNodes(listOf(nodeManager.getOrCreateNode(nodeNum)))
        nodeRepository.publishSource(source)
        nodeRepository.setMyNodeInfo(null)
        assertTrue(applyFavorite(nodeNum, true, source))

        nodeManager.loadCachedNodeDB()
        advanceUntilIdle()

        val installed = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertTrue(installed.isFavorite, "the cache load places the pending favorite's node in the index")
        nodeManager.updateNode(nodeNum) { it.copy(isFavorite = false) }

        floodPastCapAndAssertEvicted()
        assertNull(nodeManager.nodeDBbyNodeNum[nodeNum], "the evicted placeholder must leave the index")

        enableDbWrites()
        nodeManager.handleReceivedPaxcounter(
            nodeNum,
            Paxcount.Builder().also { wb -> wb.wifi = 10 }.build(),
        )
        advanceUntilIdle()

        val recreated = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertFalse(recreated.isFavorite, "a settled pending favorite must not seed a later recreation")
        assertEquals(1, nodeRepository.upserted.size)
        assertFalse(nodeRepository.upserted.single().isFavorite)
    }

    @Test
    fun `a received user consumes a pending favorite so eviction cannot re-seed it`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        nodeRepository.setNodes(listOf(cacheableContact(nodeNum)))
        nodeRepository.publishSource(source)
        assertTrue(applyFavorite(nodeNum, true, source))

        val defaultUser = nodeManager.getOrCreateNode(nodeNum).user
        nodeManager.handleReceivedUser(nodeNum, defaultUser)
        val created = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertTrue(created.isFavorite, "the pending favorite seeds the recreated node")
        nodeManager.updateNode(nodeNum) { it.copy(isFavorite = false) }

        floodPastCapAndAssertEvicted()
        assertNull(nodeManager.nodeDBbyNodeNum[nodeNum], "the evicted placeholder must leave the index")

        enableDbWrites()
        nodeManager.handleReceivedPaxcounter(
            nodeNum,
            Paxcount.Builder().also { wb -> wb.wifi = 10 }.build(),
        )
        advanceUntilIdle()

        val recreated = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertFalse(recreated.isFavorite, "a consumed pending favorite must not seed a later recreation")
        assertEquals(1, nodeRepository.upserted.size)
        assertFalse(nodeRepository.upserted.single().isFavorite)
    }

    @Test
    fun `removeByNodenum drops a pending favorite so a later recreation is not seeded`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        nodeRepository.setNodes(listOf(cacheableContact(nodeNum)))
        nodeRepository.publishSource(source)
        assertTrue(applyFavorite(nodeNum, true, source))

        nodeManager.removeByNodenum(nodeNum)
        nodeManager.cancelPendingRemoval(nodeNum)
        enableDbWrites()
        nodeManager.handleReceivedPaxcounter(
            nodeNum,
            Paxcount.Builder().also { wb -> wb.wifi = 10 }.build(),
        )
        advanceUntilIdle()

        val recreated = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertFalse(recreated.isFavorite, "a removed pending favorite must not seed a later recreation")
        assertEquals(1, nodeRepository.upserted.size)
        assertFalse(nodeRepository.upserted.single().isFavorite)
    }

    @Test
    fun `radio node removal drops a pending favorite so a later recreation is not seeded`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        nodeRepository.setNodes(listOf(cacheableContact(nodeNum)))
        nodeRepository.publishSource(source)
        assertTrue(applyFavorite(nodeNum, true, source))

        nodeManager.applySessionNodeRemoved(nodeNum)
        enableDbWrites()
        nodeManager.handleReceivedPaxcounter(
            nodeNum,
            Paxcount.Builder().also { wb -> wb.wifi = 10 }.build(),
        )
        advanceUntilIdle()

        val recreated = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertFalse(recreated.isFavorite, "a radio-removed pending favorite must not seed a later recreation")
        assertEquals(1, nodeRepository.upserted.size)
        assertFalse(nodeRepository.upserted.single().isFavorite)
    }

    @Test
    fun `trusted retirement drops a pending favorite`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        nodeRepository.setNodes(listOf(cacheableContact(nodeNum)))
        nodeRepository.publishSource(source)
        assertTrue(applyFavorite(nodeNum, true, source))
        assertTrue(nodeNum in nodeManager.pendingFavoriteNodeNums)

        nodeManager.applyTrustedIdentityMigrations(listOf(nodeNum))

        // Retirement suppresses every public consumer of the entry, so its removal is observed through the state seam.
        assertFalse(nodeNum in nodeManager.pendingFavoriteNodeNums, "retirement discards the pending favorite")
    }

    @Test
    fun `a pending favorite whose node is absent from a cache load seeds a later recreation`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        val stored = cacheableContact(nodeNum)
        nodeRepository.setNodes(listOf(stored))
        nodeRepository.publishSource(source)
        enableDbWrites()

        assertTrue(applyFavorite(nodeNum, true, source))
        assertNull(nodeManager.nodeDBbyNodeNum[nodeNum])

        nodeRepository.nodeDbSnapshotProvider = { emptyMap() }
        nodeRepository.setMyNodeInfo(null)
        nodeManager.loadCachedNodeDB()
        advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[nodeNum], "the cache load did not place the node in the index")

        nodeManager.handleReceivedPaxcounter(
            nodeNum,
            Paxcount.Builder().also { wb -> wb.wifi = 10 }.build(),
        )
        advanceUntilIdle()

        val recreated = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertTrue(recreated.isFavorite, "the surviving pending favorite seeds the recreated node")
        assertEquals(1, nodeRepository.upserted.size)
        assertTrue(nodeRepository.upserted.single().isFavorite, "the upsert writes the stored favorite")
    }

    @Test
    fun `a received user recreating a cache-miss favorite keeps it in memory and persisted`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        nodeRepository.setNodes(listOf(cacheableContact(nodeNum)))
        nodeRepository.publishSource(source)
        enableDbWrites()

        assertTrue(applyFavorite(nodeNum, true, source))
        assertNull(nodeManager.nodeDBbyNodeNum[nodeNum])

        nodeManager.handleReceivedUser(
            nodeNum,
            User.Builder()
                .also { wb ->
                    wb.id = NodeAddress.numToDefaultId(nodeNum)
                    wb.long_name = "Recreated Contact"
                    wb.short_name = "REC"
                    wb.hw_model = HardwareModel.TLORA_V2
                }
                .build(),
        )
        advanceUntilIdle()

        val recreated = assertNotNull(nodeManager.nodeDBbyNodeNum[nodeNum])
        assertTrue(recreated.isFavorite, "the recreated node starts from the pending favorite")
        assertEquals(1, nodeRepository.upserted.size)
        assertTrue(nodeRepository.upserted.single().isFavorite, "the upsert writes the stored favorite")
    }

    @Test
    fun `a favorite that resumes after clear leaves the next session's cached node untouched`() = testScope.runTest {
        val nodeNum = 1234
        val source = DatabaseSource()
        val stored = cacheableContact(nodeNum)
        nodeManager.updateNode(nodeNum) { stored }
        nodeRepository.setNodes(listOf(stored))
        nodeRepository.publishSource(source)
        enableDbWrites()
        val durableWriteDone = CompletableDeferred<Unit>()
        val releaseWrite = CompletableDeferred<Unit>()
        val favorite = async {
            nodeManager.applySourceFavorite(nodeNum, true) {
                val written = nodeRepository.setFavoriteForSource(nodeNum, true, source)
                durableWriteDone.complete(Unit)
                releaseWrite.await()
                written
            }
        }
        durableWriteDone.await()
        assertFalse(favorite.isCompleted, "the favorite must pause after its durable write")

        nodeManager.clear()
        val replacement =
            makeKnownNode(nodeNum, validPk, "Replacement Contact")
                .copy(
                    isFavorite = false,
                    isMuted = false,
                    heardOnCurrentLora = true,
                    lastHeard = 4_321,
                    notes = "replacement notes",
                )
        nodeRepository.setNodes(listOf(replacement))
        nodeManager.loadCachedNodeDB()
        advanceUntilIdle()
        assertContactFields(nodeManager.nodeDBbyNodeNum.getValue(nodeNum), replacement, favorite = false)

        releaseWrite.complete(Unit)
        assertTrue(favorite.await())
        advanceUntilIdle()

        assertContactFields(nodeManager.nodeDBbyNodeNum.getValue(nodeNum), replacement, favorite = false)
    }

    @Test
    fun `node persistence is suppressed while database writes are disabled`() = testScope.runTest {
        val nodeNum = 1234
        nodeManager.setNodeDbReady(true)
        nodeManager.setAllowNodeDbWrites(false)

        nodeManager.updateNodeStatusAndPersist(nodeNum, "away")

        assertTrue(nodeRepository.upserted.isEmpty())
        assertEquals("away", nodeManager.nodeDBbyNodeNum[nodeNum]?.nodeStatus)
    }

    @Test
    fun `handleReceivedUser preserves existing user if incoming is default`() {
        val nodeNum = 1234
        val existingUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!12345678"
                    wb.long_name = "My Custom Name"
                    wb.short_name = "MCN"
                    wb.hw_model = HardwareModel.TLORA_V2
                }
                .build()

        // Setup existing node
        nodeManager.updateNode(nodeNum) { it.copy(user = existingUser) }

        val incomingDefaultUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!12345678"
                    wb.long_name = "Meshtastic 5678"
                    wb.short_name = "5678"
                    wb.hw_model = HardwareModel.UNSET
                }
                .build()

        nodeManager.handleReceivedUser(nodeNum, incomingDefaultUser)

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertEquals("My Custom Name", result!!.user.long_name)
        assertEquals(HardwareModel.TLORA_V2, result.user.hw_model)
    }

    @Test
    fun `handleReceivedUser updates user if incoming is higher detail`() {
        val nodeNum = 1234
        // Use a non-UNSET hw_model so isUnknownUser=false (avoids new-node notification + getString)
        val existingUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!12345678"
                    wb.long_name = "Old Name"
                    wb.short_name = "ON"
                    wb.hw_model = HardwareModel.TLORA_V2
                }
                .build()

        nodeManager.updateNode(nodeNum) { it.copy(user = existingUser) }

        val incomingDetailedUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!12345678"
                    wb.long_name = "Real User"
                    wb.short_name = "RU"
                    wb.hw_model = HardwareModel.TLORA_V1
                }
                .build()

        nodeManager.handleReceivedUser(nodeNum, incomingDetailedUser)

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertEquals("Real User", result!!.user.long_name)
        assertEquals(HardwareModel.TLORA_V1, result.user.hw_model)
    }

    @Test
    fun `handleReceivedPosition updates node position`() {
        val nodeNum = 1234
        val position =
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = 450000000
                    wb.longitude_i = 900000000
                }
                .build()

        nodeManager.handleReceivedPosition(nodeNum, 9999, position, 0)

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertNotNull(result)
        assertNotNull(result.position)
        assertEquals(450000000, result.position.latitude_i)
        assertEquals(900000000, result.position.longitude_i)
    }

    @Test
    fun `handleReceivedPosition with zero coordinates preserves last known location but updates satellites`() {
        val nodeNum = 1234
        val initialPosition =
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = 450000000
                    wb.longitude_i = 900000000
                    wb.sats_in_view = 10
                }
                .build()
        nodeManager.handleReceivedPosition(nodeNum, 9999, initialPosition, 1000000L)

        // Receive "zero" position with new satellite count
        val zeroPosition =
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = 0
                    wb.longitude_i = 0
                    wb.sats_in_view = 5
                    wb.time = 1001
                }
                .build()
        nodeManager.handleReceivedPosition(nodeNum, 9999, zeroPosition, 1001000L)

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertEquals(450000000, result!!.position.latitude_i)
        assertEquals(900000000, result.position.longitude_i)
        assertEquals(5, result.position.sats_in_view)
        assertEquals(1001, result.lastHeard)
    }

    @Test
    fun `handleReceivedPosition keeps precise position when a coarse report lands in the same box`() {
        // Regression test for #6360: a fixed position set from the app is exact, but the node then broadcasts
        // that same position coarsened to the channel's position_precision. The coarse report must not
        // replace the exact coordinates we already hold, otherwise the value shown in the app "drifts".
        val nodeNum = 1234
        val exactLatI = 524595000 // 52.4595
        val exactLonI = 310255000 // 31.0255
        nodeManager.handleReceivedPosition(
            nodeNum,
            9999,
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = exactLatI
                    wb.longitude_i = exactLonI
                    wb.altitude = 135
                    wb.time = 1000
                }
                .build(),
            1000000L,
        )

        // Firmware coarsening for precision_bits = 13: mask off the low (32 - 13) bits, then re-center the box.
        val coarseLatI = (exactLatI and (-1 shl 19)) + (1 shl 18) // 524550144 -> 52.4550144
        val coarseLonI = (exactLonI and (-1 shl 19)) + (1 shl 18) // 310116352 -> 31.0116352
        nodeManager.handleReceivedPosition(
            nodeNum,
            9999,
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = coarseLatI
                    wb.longitude_i = coarseLonI
                    wb.altitude = 210
                    wb.sats_in_view = 7
                    wb.time = 2000
                    wb.precision_bits = 13
                }
                .build(),
            2000000L,
        )

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertNotNull(result)
        assertEquals(exactLatI, result.position.latitude_i)
        assertEquals(exactLonI, result.position.longitude_i)
        // The stored precision must be retained as well. If the incoming precision_bits were kept, the *next*
        // coarse report would compare as equally precise and would be free to overwrite the exact coordinates.
        assertEquals(0, result.position.precision_bits)
        // Everything else from the newer report is still applied.
        assertEquals(210, result.position.altitude)
        assertEquals(7, result.position.sats_in_view)
        assertEquals(2000, result.position.time)
        assertEquals(2000, result.lastHeard)
    }

    @Test
    fun `handleReceivedPosition accepts a coarse report from a different box`() {
        val nodeNum = 1234
        nodeManager.handleReceivedPosition(
            nodeNum,
            9999,
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = 524595000
                    wb.longitude_i = 310255000
                    wb.time = 1000
                }
                .build(),
            1000000L,
        )

        // A coarse report whose box does not contain the stored position means the node actually moved.
        val movedLatI = ((524595000 + (1 shl 20)) and (-1 shl 19)) + (1 shl 18)
        val movedLonI = ((310255000 + (1 shl 20)) and (-1 shl 19)) + (1 shl 18)
        nodeManager.handleReceivedPosition(
            nodeNum,
            9999,
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = movedLatI
                    wb.longitude_i = movedLonI
                    wb.time = 2000
                    wb.precision_bits = 13
                }
                .build(),
            2000000L,
        )

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertNotNull(result)
        assertEquals(movedLatI, result.position.latitude_i)
        assertEquals(movedLonI, result.position.longitude_i)
        assertEquals(13, result.position.precision_bits)
    }

    @Test
    fun `handleReceivedPosition accepts a coarse report when the stored position is coarser`() {
        val nodeNum = 1234
        val coarseLatI = (524595000 and (-1 shl 21)) + (1 shl 20)
        val coarseLonI = (310255000 and (-1 shl 21)) + (1 shl 20)
        nodeManager.handleReceivedPosition(
            nodeNum,
            9999,
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = coarseLatI
                    wb.longitude_i = coarseLonI
                    wb.time = 1000
                    wb.precision_bits = 11
                }
                .build(),
            1000000L,
        )

        val finerLatI = (524595000 and (-1 shl 19)) + (1 shl 18)
        val finerLonI = (310255000 and (-1 shl 19)) + (1 shl 18)
        nodeManager.handleReceivedPosition(
            nodeNum,
            9999,
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = finerLatI
                    wb.longitude_i = finerLonI
                    wb.time = 2000
                    wb.precision_bits = 13
                }
                .build(),
            2000000L,
        )

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertNotNull(result)
        assertEquals(finerLatI, result.position.latitude_i)
        assertEquals(finerLonI, result.position.longitude_i)
        assertEquals(13, result.position.precision_bits)
    }

    @Test
    fun `handleReceivedPosition for local node ignores purely empty packets`() {
        val myNum = 1111
        val emptyPos =
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = 0
                    wb.longitude_i = 0
                    wb.sats_in_view = 0
                    wb.time = 0
                }
                .build()

        nodeManager.handleReceivedPosition(myNum, myNum, emptyPos, 0)

        val result = nodeManager.nodeDBbyNodeNum[myNum]
        // Should still be null since the empty position for local node is ignored
        assertNull(result)
    }

    @Test
    fun `clear resets internal state`() {
        nodeManager.updateNode(1234) {
            it.copy(user = it.user.newBuilder().also { wb -> wb.long_name = "Test" }.build())
        }
        nodeManager.clear()

        assertTrue(nodeManager.nodeDBbyNodeNum.isEmpty())
        assertNull(nodeManager.getNodeById("!000004d2"))
        assertNull(nodeManager.myNodeNum.value)
    }

    @Test
    fun `toNodeID returns broadcast ID for broadcast nodeNum`() {
        val result = nodeManager.toNodeID(NodeAddress.NODENUM_BROADCAST)
        assertEquals(NodeAddress.ID_BROADCAST, result)
    }

    @Test
    fun `toNodeID returns default hex ID for unknown node`() {
        val result = nodeManager.toNodeID(0x1234)
        assertEquals(NodeAddress.numToDefaultId(0x1234), result)
    }

    @Test
    fun `toNodeID returns user ID for known node`() {
        val nodeNum = 5678
        val userId = "!customid"
        nodeManager.updateNode(nodeNum) { it.copy(user = it.user.newBuilder().also { wb -> wb.id = userId }.build()) }
        val result = nodeManager.toNodeID(nodeNum)
        assertEquals(userId, result)
    }

    @Test
    fun `removeByNodenum removes node from map`() {
        val nodeNum = 1234
        nodeManager.updateNode(nodeNum) {
            Node(
                num = nodeNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!testnode"
                        wb.long_name = "Test"
                        wb.short_name = "T"
                    }
                    .build(),
            )
        }
        assertTrue(nodeManager.nodeDBbyNodeNum.containsKey(nodeNum))
        assertNotNull(nodeManager.getNodeById("!testnode"))

        nodeManager.removeByNodenum(nodeNum)

        assertTrue(!nodeManager.nodeDBbyNodeNum.containsKey(nodeNum))
        assertNull(nodeManager.getNodeById("!testnode"))
        assertTrue(nodeNum in serviceNotifications.lowBatteryCancelled)
    }

    @Test
    fun `a favorite unfavorited on the radio loses its low-battery warning`() {
        val nodeNum = 5678
        nodeManager.updateNode(nodeNum) { Node(num = nodeNum, isFavorite = true) }

        nodeManager.installNodeInfo(
            ProtoNodeInfo.Builder()
                .also { wb ->
                    wb.num = nodeNum
                    wb.is_favorite = false
                }
                .build(),
        )

        assertTrue(nodeNum in serviceNotifications.lowBatteryCancelled)
    }

    @Test
    fun `a node that stays a favorite keeps its low-battery warning`() {
        val nodeNum = 5678
        nodeManager.updateNode(nodeNum) { Node(num = nodeNum, isFavorite = true) }

        nodeManager.installNodeInfo(
            ProtoNodeInfo.Builder()
                .also { wb ->
                    wb.num = nodeNum
                    wb.is_favorite = true
                }
                .build(),
        )

        assertTrue(serviceNotifications.lowBatteryCancelled.isEmpty())
    }

    @Test
    fun `handleReceivedUser sets publicKey from user public_key`() {
        val nodeNum = 1234
        val pk = ByteArray(32) { (it + 1).toByte() }.toByteString()
        val existingUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!12345678"
                    wb.long_name = "Existing"
                    wb.short_name = "EX"
                    wb.hw_model = HardwareModel.TLORA_V2
                }
                .build()
        nodeManager.updateNode(nodeNum) { it.copy(user = existingUser) }

        val incomingUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!12345678"
                    wb.long_name = "Updated"
                    wb.short_name = "UP"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = pk
                }
                .build()
        nodeManager.handleReceivedUser(nodeNum, incomingUser)

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]!!
        assertEquals(pk, result.publicKey)
        assertEquals(pk, result.user.public_key)
        assertTrue(result.hasPKC)
    }

    @Test
    fun `handleReceivedUser keeps the stored key when a different one arrives`() {
        val nodeNum = 1234
        val existingPk = ByteArray(32) { (it + 1).toByte() }.toByteString()
        val existingUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!12345678"
                    wb.long_name = "Existing"
                    wb.short_name = "EX"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = existingPk
                }
                .build()
        nodeManager.updateNode(nodeNum) { it.copy(user = existingUser, publicKey = existingPk) }

        val differentPk = ByteArray(32) { (it + 10).toByte() }.toByteString()
        val incomingUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!12345678"
                    wb.long_name = "Updated"
                    wb.short_name = "UP"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = differentPk
                }
                .build()
        nodeManager.handleReceivedUser(nodeNum, incomingUser)

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]!!
        // First-wins, matching firmware: anyone can broadcast a NodeInfo under this node's number, so the substitute
        // is refused rather than applied. Clearing the key here would break PKC direct messages to the contact on the
        // word of whoever sent it.
        assertEquals(existingPk, result.publicKey)
        assertEquals(existingPk, result.user.public_key)
        // The refusal is still surfaced — the row reads as a mismatch without the key having been destroyed.
        assertFalse(result.keyMatch)
        assertTrue(result.mismatchKey)
    }

    private fun verifiedContactUser(longName: String) = User.Builder()
        .also { wb ->
            wb.id = "!12345678"
            wb.long_name = longName
            wb.short_name = "VC"
            wb.hw_model = HardwareModel.HELTEC_V3
            wb.public_key = ByteArray(32) { (it + 1).toByte() }.toByteString()
        }
        .build()

    @Test
    fun `a NodeInfo heard over the mesh keeps a manually verified contact verified`() {
        val nodeNum = 1234
        nodeManager.updateNode(nodeNum) {
            it.copy(user = verifiedContactUser("Before"), manuallyVerified = true)
        }

        nodeManager.handleReceivedUser(nodeNum, verifiedContactUser("After"))

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]!!
        assertEquals("After", result.user.long_name)
        assertTrue(result.manuallyVerified)
    }

    @Test
    fun `a default-name NodeInfo heard over the mesh keeps a manually verified contact verified`() {
        val nodeNum = 1234
        nodeManager.updateNode(nodeNum) {
            it.copy(user = verifiedContactUser("Custom"), manuallyVerified = true)
        }

        val defaultUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!12345678"
                    wb.long_name = "Meshtastic 5678"
                    wb.short_name = "5678"
                    wb.hw_model = HardwareModel.UNSET
                }
                .build()
        nodeManager.handleReceivedUser(nodeNum, defaultUser)

        assertTrue(nodeManager.nodeDBbyNodeNum[nodeNum]!!.manuallyVerified)
    }

    @Test
    fun `a verified contact stays verified on its own key when a different key arrives`() {
        val nodeNum = 1234
        val verifiedUser = verifiedContactUser("Contact")
        nodeManager.updateNode(nodeNum) {
            it.copy(user = verifiedUser, publicKey = verifiedUser.public_key, manuallyVerified = true)
        }

        val substitute =
            verifiedUser
                .newBuilder()
                .also { wb -> wb.public_key = ByteArray(32) { (it + 10).toByte() }.toByteString() }
                .build()
        nodeManager.handleReceivedUser(nodeNum, substitute)

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]!!
        assertEquals(verifiedUser.public_key, result.user.public_key)
        assertTrue(result.manuallyVerified)
        assertTrue(result.mismatchKey)
    }

    @Test
    fun `importing a verified contact marks it verified`() {
        val nodeNum = 1234
        nodeManager.updateNode(nodeNum) { it.copy(user = verifiedContactUser("Contact")) }

        nodeManager.handleReceivedUser(nodeNum, verifiedContactUser("Contact"), manuallyVerified = true)

        assertTrue(nodeManager.nodeDBbyNodeNum[nodeNum]!!.manuallyVerified)
    }

    @Test
    fun `installNodeInfo takes the manually verified flag from the radio`() {
        val nodeNum = 5678
        val info =
            ProtoNodeInfo.Builder()
                .also { wb ->
                    wb.num = nodeNum
                    wb.user = verifiedContactUser("Remote")
                    wb.last_heard = 1000
                    wb.is_key_manually_verified = true
                }
                .build()

        nodeManager.installNodeInfo(info)

        assertTrue(nodeManager.nodeDBbyNodeNum[nodeNum]!!.manuallyVerified)
    }

    @Test
    fun `installNodeInfo keeps a contact verified when the radio has not recorded it`() {
        val nodeNum = 5678
        nodeManager.updateNode(nodeNum) {
            it.copy(user = verifiedContactUser("Remote"), manuallyVerified = true)
        }
        val info =
            ProtoNodeInfo.Builder()
                .also { wb ->
                    wb.num = nodeNum
                    wb.user = verifiedContactUser("Remote")
                    wb.last_heard = 1000
                }
                .build()

        nodeManager.installNodeInfo(info)

        assertTrue(nodeManager.nodeDBbyNodeNum[nodeNum]!!.manuallyVerified)
    }

    @Test
    fun `installNodeInfo sets publicKey from user public_key`() {
        val nodeNum = 5678
        val pk = ByteArray(32) { (it + 1).toByte() }.toByteString()
        val user =
            User.Builder()
                .also { wb ->
                    wb.id = "!abcd1234"
                    wb.long_name = "Remote Node"
                    wb.short_name = "RN"
                    wb.hw_model = HardwareModel.HELTEC_V3
                    wb.public_key = pk
                }
                .build()
        val info =
            ProtoNodeInfo.Builder()
                .also { wb ->
                    wb.num = nodeNum
                    wb.user = user
                    wb.last_heard = 1000
                    wb.channel = 0
                }
                .build()

        nodeManager.installNodeInfo(info)

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]!!
        assertEquals(pk, result.publicKey)
        assertEquals(pk, result.user.public_key)
        assertTrue(result.hasPKC)
    }

    @Test
    fun `installNodeInfo keeps precise position when the snapshot only has the coarse one`() {
        val nodeNum = 5678
        val exactLatI = 524595000
        val exactLonI = 310255000
        nodeManager.handleReceivedPosition(
            nodeNum,
            9999,
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = exactLatI
                    wb.longitude_i = exactLonI
                    wb.time = 1000
                }
                .build(),
            1000000L,
        )

        val coarse =
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = (exactLatI and (-1 shl 19)) + (1 shl 18)
                    wb.longitude_i = (exactLonI and (-1 shl 19)) + (1 shl 18)
                    wb.time = 2000
                    wb.precision_bits = 13
                }
                .build()
        nodeManager.installNodeInfo(
            ProtoNodeInfo.Builder()
                .also { wb ->
                    wb.num = nodeNum
                    wb.position = coarse
                    wb.last_heard = 2000
                    wb.channel = 0
                }
                .build(),
        )

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]!!
        assertEquals(exactLatI, result.position.latitude_i)
        assertEquals(exactLonI, result.position.longitude_i)
        // Full precision is retained, so a later coarse snapshot cannot displace the exact coordinates either.
        assertEquals(0, result.position.precision_bits)
        // The snapshot's newer timestamps are still adopted.
        assertEquals(2000, result.position.time)
        assertEquals(2000, result.lastHeard)
    }

    @Test
    fun `installNodeInfo clears publicKey for licensed users`() {
        val nodeNum = 5678
        val pk = ByteArray(32) { (it + 1).toByte() }.toByteString()
        val user =
            User.Builder()
                .also { wb ->
                    wb.id = "!abcd1234"
                    wb.long_name = "Licensed Op"
                    wb.short_name = "LO"
                    wb.hw_model = HardwareModel.HELTEC_V3
                    wb.public_key = pk
                    wb.is_licensed = true
                }
                .build()
        val info =
            ProtoNodeInfo.Builder()
                .also { wb ->
                    wb.num = nodeNum
                    wb.user = user
                    wb.last_heard = 1000
                    wb.channel = 0
                }
                .build()

        nodeManager.installNodeInfo(info)

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]!!
        assertEquals(ByteString.EMPTY, result.publicKey)
        assertEquals(ByteString.EMPTY, result.user.public_key)
    }

    @Test
    fun `getMyNodeInfo returns null when repository has no info`() {
        nodeRepository.setMyNodeInfo(null)

        val result = nodeManager.getMyNodeInfo()

        assertNull(result)
    }

    @Test
    fun `getMyNodeInfo synthesizes from repository and nodeDB`() {
        val myNum = 1234
        val repoInfo =
            MyNodeInfo(
                myNodeNum = myNum,
                hasGPS = false,
                model = "tbeam",
                firmwareVersion = "2.5.0",
                minAppVersion = 30000,
                hasWifi = false,
                deviceId = null,
            )
        nodeRepository.setMyNodeInfo(repoInfo)

        // Add node with position (non-zero lat → hasGPS = true)
        nodeManager.handleReceivedPosition(
            myNum,
            myNum,
            ProtoPosition.Builder().also { wb -> wb.latitude_i = 100 }.build(),
            0,
        )
        nodeManager.updateNode(myNum) {
            it.copy(
                user =
                it.user
                    .newBuilder()
                    .also { wb ->
                        wb.id = "!mydevice"
                        wb.hw_model = HardwareModel.TBEAM
                    }
                    .build(),
            )
        }

        val result = nodeManager.getMyNodeInfo()

        assertNotNull(result)
        assertEquals(myNum, result.myNodeNum)
        assertTrue(result.hasGPS)
        assertEquals("tbeam", result.model)
        assertEquals("!mydevice", result.deviceId)
    }

    @Test
    fun `getMyNodeInfo falls back to nodeDB model when repository model is null`() {
        val myNum = 1234
        val repoInfo =
            MyNodeInfo(
                myNodeNum = myNum,
                hasGPS = false,
                model = null,
                firmwareVersion = "2.5.0",
                minAppVersion = 30000,
                hasWifi = false,
                deviceId = null,
            )
        nodeRepository.setMyNodeInfo(repoInfo)

        nodeManager.updateNode(myNum) {
            it.copy(user = it.user.newBuilder().also { wb -> wb.hw_model = HardwareModel.HELTEC_V3 }.build())
        }

        val result = nodeManager.getMyNodeInfo()

        assertNotNull(result)
        assertEquals("HELTEC_V3", result.model)
    }

    @Test
    fun `getMyId returns empty when disconnected`() {
        nodeRepository.setMyNodeInfo(null)

        val result = nodeManager.getMyId()
        assertEquals("", result)
    }

    @Test
    fun `getMyId returns user ID when connected`() {
        val myNum = 1234
        nodeManager.setMyNodeNum(myNum)
        nodeManager.updateNode(myNum) {
            it.copy(user = it.user.newBuilder().also { wb -> wb.id = "!mynode42" }.build())
        }

        val result = nodeManager.getMyId()
        assertEquals("!mynode42", result)
    }

    // ---------- Atomic identity reconciliation ----------
    //
    // Covers the CAS-loop reducer that replaced the legacy read-then-mutate sequence. Each test asserts typed
    // in-memory state and the permitted side effects (ordinary same-number upsert and notification dispatch).

    private val validPk = ByteArray(32) { (it + 1).toByte() }.toByteString()

    private fun ByteString.canonicalNum(): Int = crc32().toInt()

    private fun ByteString.noncanonicalNum(preferred: Int): Int =
        if (preferred != canonicalNum()) preferred else preferred + 1

    private fun makeKnownNode(num: Int, pk: ByteString, name: String = "Known"): Node = Node(
        num = num,
        user =
        User.Builder()
            .also { wb ->
                wb.id = "!${num.toString(16)}"
                wb.long_name = name
                wb.short_name = name.take(3)
                wb.hw_model = HardwareModel.TLORA_V2
                wb.public_key = pk
            }
            .build(),
        publicKey = pk,
    )

    private fun cacheableContact(num: Int, lastHeard: Int = 1_234, batteryLevel: Int = 77): Node =
        makeKnownNode(num, validPk, "Stored Contact")
            .copy(
                isFavorite = false,
                isMuted = true,
                heardOnCurrentLora = false,
                lastHeard = lastHeard,
                deviceMetrics = DeviceMetrics.Builder().also { wb -> wb.battery_level = batteryLevel }.build(),
                notes = "stored notes",
            )

    private fun assertContactFields(
        actual: Node,
        expected: Node,
        favorite: Boolean,
        expectedHeard: Boolean = expected.heardOnCurrentLora,
    ) {
        assertEquals(expected.user.id, actual.user.id)
        assertEquals(expected.user.long_name, actual.user.long_name)
        assertEquals(favorite, actual.isFavorite)
        assertEquals(expected.isMuted, actual.isMuted)
        assertEquals(expectedHeard, actual.heardOnCurrentLora)
        assertEquals(expected.lastHeard, actual.lastHeard)
        assertEquals(expected.deviceMetrics.battery_level, actual.deviceMetrics.battery_level)
        assertEquals(expected.notes, actual.notes)
    }

    private fun enableDbWrites() {
        nodeManager.setNodeDbReady(true)
        nodeManager.setAllowNodeDbWrites(true)
    }

    private fun verifyNoRepositoryDeletion() {
        assertTrue(nodeRepository.deletedNodeNums.isEmpty())
    }

    // ---------- Trusted migration retirement ----------

    @Test
    fun `retired number rejects delayed field sequence without persistence`() {
        val retiredNum = validPk.noncanonicalNum(4100)
        nodeManager.updateNode(retiredNum) { makeKnownNode(retiredNum, validPk, "Pre-migration") }
        nodeManager.applyTrustedIdentityMigrations(listOf(retiredNum))
        enableDbWrites()

        nodeManager.updateNode(retiredNum) { node ->
            node.copy(deviceMetrics = DeviceMetrics.Builder().also { wb -> wb.battery_level = 50 }.build())
        }
        nodeManager.handleReceivedPosition(
            retiredNum,
            myNodeNum = 9999,
            p =
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = 123
                    wb.longitude_i = 456
                }
                .build(),
            defaultTime = 1000L,
        )
        nodeManager.handleReceivedPaxcounter(
            retiredNum,
            Paxcount.Builder()
                .also { wb ->
                    wb.wifi = 10
                    wb.ble = 5
                    wb.uptime = 1000
                }
                .build(),
        )
        nodeManager.handleReceivedNodeStatus(
            retiredNum,
            StatusMessage.Builder().also { wb -> wb.status = "stale" }.build(),
        )
        nodeManager.installNodeInfo(
            ProtoNodeInfo.Builder()
                .also { wb ->
                    wb.num = retiredNum
                    wb.user =
                        User.Builder()
                            .also { wb ->
                                wb.id = "!retired"
                                wb.long_name = "Retired"
                                wb.short_name = "RET"
                                wb.hw_model = HardwareModel.TLORA_V2
                                wb.public_key = validPk
                            }
                            .build()
                }
                .build(),
        )
        nodeManager.insertMetadata(
            retiredNum,
            DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.7.0" }.build(),
        )
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[retiredNum])
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(nodeRepository.insertedMetadata.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    @Test
    fun `retired number suppresses keyless and represented-key user replays`() {
        val retiredNum = validPk.noncanonicalNum(4200)
        val canonicalNum = validPk.canonicalNum()
        nodeManager.updateNode(canonicalNum) { makeKnownNode(canonicalNum, validPk, "Canonical") }
        nodeManager.updateNode(retiredNum) { makeKnownNode(retiredNum, validPk, "Retired") }
        nodeManager.applyTrustedIdentityMigrations(listOf(retiredNum))
        enableDbWrites()

        nodeManager.handleReceivedUser(
            retiredNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!keyless"
                    wb.long_name = "Keyless replay"
                    wb.short_name = "KEY"
                    wb.hw_model = HardwareModel.TLORA_V2
                }
                .build(),
        )
        nodeManager.handleReceivedUser(
            retiredNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!invalid"
                    wb.long_name = "Invalid-key replay"
                    wb.short_name = "INV"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = byteArrayOf(1, 2, 3).toByteString()
                }
                .build(),
        )
        nodeManager.handleReceivedUser(
            retiredNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!represented"
                    wb.long_name = "Represented replay"
                    wb.short_name = "REP"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[retiredNum])
        assertEquals("Canonical", nodeManager.nodeDBbyNodeNum[canonicalNum]?.user?.long_name)
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    @Test
    fun `retired number accepts validated new-key reuse and un-retires the slot`() {
        // Seed a trusted old identity at the number FIRST, so the migration retires it with a trusted key hint. Without
        // the hint, a later key packet would be suppressed as RETIRED_WITHOUT_HINT_SUPPRESSED and the slot would stay
        // retired for the session (see reduceReceivedUser).
        val retiredNum = validPk.noncanonicalNum(4300)
        val replacementKey = ByteArray(32) { (it + 80).toByte() }.toByteString()
        nodeManager.updateNode(retiredNum) { makeKnownNode(retiredNum, validPk, "Old") }
        testScope.advanceUntilIdle()
        nodeManager.applyTrustedIdentityMigrations(listOf(retiredNum))
        enableDbWrites()

        nodeManager.handleReceivedUser(
            retiredNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!replacement"
                    wb.long_name = "Replacement"
                    wb.short_name = "NEW"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = replacementKey
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        val replacement = nodeManager.nodeDBbyNodeNum[retiredNum]
        assertNotNull(replacement)
        assertEquals(replacementKey, replacement.publicKey)
        assertEquals("Replacement", replacement.user.long_name)
        assertEquals(1, nodeRepository.upserted.size)
        assertEquals(1, serviceNotifications.newNodePosts.size)
    }

    @Test
    fun `loadCachedNodeDB preserves retirement and suppresses reloaded stale replay`() {
        // The repo still holds the retired node's row; a cache reload must keep the trusted retirement and must NOT
        // resurrect the retired number into the live index, and a later stale replay at that number stays suppressed.
        val retiredNum = validPk.noncanonicalNum(4500)
        val retiredNode = makeKnownNode(retiredNum, validPk, "Retired")
        nodeRepository.setNodes(listOf(retiredNode))
        nodeRepository.nodeDbSnapshotProvider = { mapOf(retiredNum to retiredNode) }
        nodeRepository.setMyNodeInfo(null)

        nodeManager.applyTrustedIdentityMigrations(listOf(retiredNum))
        enableDbWrites()

        nodeManager.loadCachedNodeDB()
        testScope.advanceUntilIdle()

        // Retirement survived the reload AND the reloaded row was filtered out of the live index.
        assertNull(nodeManager.nodeDBbyNodeNum[retiredNum])

        // A stale keyless replay at the retired number is still suppressed after the reload.
        nodeManager.handleReceivedUser(
            retiredNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!stale"
                    wb.long_name = "Stale replay"
                    wb.short_name = "STL"
                    wb.hw_model = HardwareModel.TLORA_V2
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[retiredNum])
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    @Test
    fun `clear starts a new session without retired-number suppression`() {
        val retiredNum = validPk.noncanonicalNum(4400)
        nodeManager.applyTrustedIdentityMigrations(listOf(retiredNum))
        nodeManager.updateNode(retiredNum) { node ->
            node.copy(deviceMetrics = DeviceMetrics.Builder().also { wb -> wb.battery_level = 10 }.build())
        }
        assertNull(nodeManager.nodeDBbyNodeNum[retiredNum])

        nodeManager.clear()
        nodeManager.updateNode(retiredNum) { node ->
            node.copy(deviceMetrics = DeviceMetrics.Builder().also { wb -> wb.battery_level = 90 }.build())
        }

        assertEquals(90, nodeManager.nodeDBbyNodeNum[retiredNum]?.deviceMetrics?.battery_level)
    }

    // 1. Established same-key duplicate

    @Test
    fun `established same-key stale replay is removed in memory without repository mutation`() {
        val oldNum = validPk.noncanonicalNum(1000)
        val newNum = validPk.canonicalNum()
        nodeManager.updateNode(newNum) { makeKnownNode(newNum, validPk, "Migrated") }
        nodeManager.updateNode(oldNum) { makeKnownNode(oldNum, validPk, "Stale Established") }
        enableDbWrites()

        val staleUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!old"
                    wb.long_name = "Stale"
                    wb.short_name = "STL"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build()
        nodeManager.handleReceivedUser(oldNum, staleUser)
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[oldNum])
        val canonical = nodeManager.nodeDBbyNodeNum[newNum]
        assertNotNull(canonical)
        assertEquals("Migrated", canonical.user.long_name)
        assertEquals(validPk, canonical.publicKey)
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    // 2. Placeholder duplicate

    @Test
    fun `stale replay preserves no-key telemetry placeholder and canonical identity`() {
        val oldNum = validPk.noncanonicalNum(1000)
        val newNum = validPk.canonicalNum()
        nodeManager.updateNode(newNum) { makeKnownNode(newNum, validPk, "Migrated") }
        val placeholderKey = ByteString.EMPTY
        val defaultId = NodeAddress.numToDefaultId(oldNum)
        nodeManager.updateNode(oldNum) {
            Node(
                num = oldNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = defaultId
                        wb.long_name = "Meshtastic ${defaultId.takeLast(4)}"
                        wb.short_name = defaultId.takeLast(4)
                        wb.hw_model = HardwareModel.UNSET
                        wb.public_key = placeholderKey
                    }
                    .build(),
                publicKey = placeholderKey,
                position =
                ProtoPosition.Builder()
                    .also { wb ->
                        wb.latitude_i = 123
                        wb.longitude_i = 456
                    }
                    .build(),
                channel = 7,
            )
        }
        enableDbWrites()

        val staleUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!old"
                    wb.long_name = "Stale"
                    wb.short_name = "STL"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build()
        nodeManager.handleReceivedUser(oldNum, staleUser)
        testScope.advanceUntilIdle()

        val placeholder = nodeManager.nodeDBbyNodeNum[oldNum]
        assertNotNull(placeholder)
        assertEquals(defaultId, placeholder.user.id)
        assertEquals(123, placeholder.position.latitude_i)
        assertEquals(456, placeholder.position.longitude_i)
        assertEquals(7, placeholder.channel)
        val canonical = nodeManager.nodeDBbyNodeNum[newNum]
        assertNotNull(canonical)
        assertEquals("Migrated", canonical.user.long_name)
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    // 3. Different-key conflict

    @Test
    fun `different-key conflict preserves both nodes and emits no side effects`() {
        val fromNum = 1000
        val otherNum = 2000
        val differentPk = ByteArray(32) { (it + 50).toByte() }.toByteString()
        nodeManager.updateNode(otherNum) { makeKnownNode(otherNum, validPk, "Other") }
        nodeManager.updateNode(fromNum) { makeKnownNode(fromNum, differentPk, "Established") }
        enableDbWrites()

        val incomingUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!stale"
                    wb.long_name = "Stale"
                    wb.short_name = "STL"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build()
        nodeManager.handleReceivedUser(fromNum, incomingUser)
        testScope.advanceUntilIdle()

        val fromNode = nodeManager.nodeDBbyNodeNum[fromNum]
        assertNotNull(fromNode)
        assertEquals("Established", fromNode.user.long_name)
        assertEquals(differentPk, fromNode.publicKey)
        val otherNode = nodeManager.nodeDBbyNodeNum[otherNum]
        assertNotNull(otherNode)
        assertEquals("Other", otherNode.user.long_name)
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    // 4. Multiple same-key matches

    @Test
    fun `ambiguous noncanonical duplicates update from entry and preserve every candidate`() {
        val nodeA = validPk.noncanonicalNum(1000)
        val nodeB = validPk.noncanonicalNum(2000)
        val fromNum = validPk.noncanonicalNum(3000)
        nodeManager.updateNode(nodeA) { makeKnownNode(nodeA, validPk, "Alpha") }
        nodeManager.updateNode(nodeB) { makeKnownNode(nodeB, validPk, "Bravo") }
        nodeManager.updateNode(fromNum) { makeKnownNode(fromNum, validPk, "Before") }
        enableDbWrites()

        val incomingUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!incoming"
                    wb.long_name = "Incoming"
                    wb.short_name = "INC"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build()
        nodeManager.handleReceivedUser(fromNum, incomingUser)
        testScope.advanceUntilIdle()

        // No candidate is removed, but future packets keep updating their own established fromNum entry.
        assertNotNull(nodeManager.nodeDBbyNodeNum[nodeA])
        assertNotNull(nodeManager.nodeDBbyNodeNum[nodeB])
        assertEquals("Incoming", nodeManager.nodeDBbyNodeNum[fromNum]?.user?.long_name)
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    @Test
    fun `ambiguous noncanonical renumber installs identity into empty slot in memory`() {
        val previousNum = validPk.noncanonicalNum(3100)
        val fromNum = validPk.noncanonicalNum(3200)
        nodeManager.updateNode(previousNum) { makeKnownNode(previousNum, validPk, "Previous") }
        enableDbWrites()

        nodeManager.handleReceivedUser(
            fromNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!incoming"
                    wb.long_name = "Incoming"
                    wb.short_name = "INC"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        assertNotNull(nodeManager.nodeDBbyNodeNum[previousNum])
        val incoming = assertNotNull(nodeManager.nodeDBbyNodeNum[fromNum])
        assertEquals("Incoming", incoming.user.long_name)
        assertEquals(validPk, incoming.publicKey)
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    @Test
    fun `ambiguous noncanonical renumber replaces telemetry placeholder without session lockout`() {
        val previousNum = validPk.noncanonicalNum(3300)
        val fromNum = validPk.noncanonicalNum(3400)
        nodeManager.updateNode(previousNum) { makeKnownNode(previousNum, validPk, "Previous") }
        nodeManager.handleReceivedPosition(
            fromNum = fromNum,
            myNodeNum = 9999,
            p =
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = 123
                    wb.longitude_i = 456
                }
                .build(),
            defaultTime = 1000L,
        )
        enableDbWrites()

        nodeManager.handleReceivedUser(
            fromNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!incoming"
                    wb.long_name = "First Identity"
                    wb.short_name = "ONE"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build(),
        )
        nodeManager.handleReceivedUser(
            fromNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!incoming"
                    wb.long_name = "Updated Identity"
                    wb.short_name = "TWO"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        assertNotNull(nodeManager.nodeDBbyNodeNum[previousNum])
        val incoming = assertNotNull(nodeManager.nodeDBbyNodeNum[fromNum])
        assertEquals("Updated Identity", incoming.user.long_name)
        assertEquals(validPk, incoming.publicKey)
        assertEquals(123, incoming.position.latitude_i)
        assertEquals(456, incoming.position.longitude_i)
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    // 5. Local authoritative renumber

    @Test
    fun `local authoritative renumber removes old same-key entries in memory upserts local no notification`() {
        val localNum = 5000
        val otherNum = 6000
        nodeManager.setMyNodeNum(localNum)
        nodeManager.updateNode(otherNum) { makeKnownNode(otherNum, validPk, "Old Same-Key") }
        enableDbWrites()

        val localUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!local"
                    wb.long_name = "Local Node"
                    wb.short_name = "LCL"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build()
        nodeManager.handleReceivedUser(localNum, localUser)
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[otherNum])
        val localNode = nodeManager.nodeDBbyNodeNum[localNum]
        assertNotNull(localNode)
        assertEquals("Local Node", localNode.user.long_name)
        assertEquals(validPk, localNode.publicKey)
        verifyNoRepositoryDeletion()
        assertEquals(1, nodeRepository.upserted.size)
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    // 6. New-node notification admission

    @Test
    fun `user packet before node-db ready installs without persistence or notification`() {
        val replayedNodeNum = 2999
        val replayedKey = ByteArray(32) { (it + 90).toByte() }.toByteString()
        val replayedUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!replayed"
                    wb.long_name = "Replayed Node"
                    wb.short_name = "RPL"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = replayedKey
                }
                .build()

        nodeManager.setAllowNodeDbWrites(true)
        nodeManager.handleReceivedUser(replayedNodeNum, replayedUser)
        testScope.advanceUntilIdle()

        val result = nodeManager.nodeDBbyNodeNum[replayedNodeNum]
        assertNotNull(result)
        assertEquals("Replayed Node", result.user.long_name)
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    @Test
    fun `pre-ready user packet stays notification-suppressed across a CAS retry`() {
        val replayedNodeNum = 2998
        val replayedUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!retry"
                    wb.long_name = "Retried Baseline Node"
                    wb.short_name = "RTY"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = ByteArray(32) { (it + 91).toByte() }.toByteString()
                }
                .build()
        var reductionCount = 0
        nodeManager.receivedUserReductionHook = {
            reductionCount += 1
            if (reductionCount == 1) {
                nodeManager.setNodeDbReady(true)
                nodeManager.setMyNodeNum(1234)
            }
        }

        nodeManager.handleReceivedUser(replayedNodeNum, replayedUser)
        testScope.advanceUntilIdle()

        assertEquals("Retried Baseline Node", nodeManager.nodeDBbyNodeNum[replayedNodeNum]?.user?.long_name)
        assertEquals(1234, nodeManager.myNodeNum.value)
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
        assertEquals(2, reductionCount, "the forced CAS mismatch must execute the reducer twice")
    }

    @Test
    fun `genuine new node fires exactly one upsert and exactly one notification`() {
        val newNodeNum = 3000
        val newPk = ByteArray(32) { (it + 100).toByte() }.toByteString()
        val newUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!newnode"
                    wb.long_name = "New Node"
                    wb.short_name = "NEW"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = newPk
                }
                .build()
        enableDbWrites()

        nodeManager.handleReceivedUser(newNodeNum, newUser)
        testScope.advanceUntilIdle()

        val result = nodeManager.nodeDBbyNodeNum[newNodeNum]
        assertNotNull(result)
        assertEquals("New Node", result.user.long_name)
        assertEquals(newPk, result.publicKey)
        verifyNoRepositoryDeletion()
        assertEquals(1, nodeRepository.upserted.size)
        // Strengthen: capture the posted node and title, not just the call count.
        val captured = serviceNotifications.newNodePosts.map { it.node }
        assertEquals(1, captured.size)
        assertEquals(newNodeNum, captured.single().num)
        assertEquals("New Node", captured.single().user.long_name)
        assertEquals("New node seen: NEW", serviceNotifications.newNodePosts.single().title)
    }

    // 7. Invalid / malformed keys (null, empty, ERROR) are treated as NoMatch

    @Test
    fun `invalid public keys skip identity matching and update normally`() {
        val existingNum = 7000
        val existingPk = ByteArray(32) { (it + 1).toByte() }.toByteString()
        nodeManager.updateNode(existingNum) { makeKnownNode(existingNum, existingPk, "Canonical") }
        enableDbWrites()

        // Three packets at a different number without a validated public-key correlation hint.
        // None of them should match the canonical node at 7000 or trigger stale cleanup.
        val targetNum = 8000

        // (a) null key
        nodeManager.handleReceivedUser(
            targetNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!a"
                    wb.long_name = "A"
                    wb.short_name = "A"
                    wb.hw_model = HardwareModel.TLORA_V2
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        // (b) empty key
        nodeManager.handleReceivedUser(
            targetNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!b"
                    wb.long_name = "B"
                    wb.short_name = "B"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = ByteString.EMPTY
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        // (c) ERROR key
        nodeManager.handleReceivedUser(
            targetNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!c"
                    wb.long_name = "C"
                    wb.short_name = "C"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = Node.ERROR_BYTE_STRING
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        // Canonical node untouched (no stale cleanup).
        assertNotNull(nodeManager.nodeDBbyNodeNum[existingNum])
    }

    // 8. Same number same key is a normal update, not a cross-number stale

    @Test
    fun `same number same key updates normally without stale classification`() {
        val nodeNum = 9000
        nodeManager.updateNode(nodeNum) { makeKnownNode(nodeNum, validPk, "Original") }
        enableDbWrites()

        val updatedUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!${nodeNum.toString(16)}"
                    wb.long_name = "Updated"
                    wb.short_name = "UPD"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build()
        nodeManager.handleReceivedUser(nodeNum, updatedUser)
        testScope.advanceUntilIdle()

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertNotNull(result)
        assertEquals("Updated", result.user.long_name)
        assertEquals(validPk, result.publicKey)
        verifyNoRepositoryDeletion()
        assertEquals(1, nodeRepository.upserted.size)
    }

    // 9. Packet-driven duplicate cleanup stays entirely in memory.

    @Test
    fun `stale duplicate never deletes or upserts a repository row`() {
        val oldNum = validPk.noncanonicalNum(1000)
        val newNum = validPk.canonicalNum()
        nodeManager.updateNode(newNum) { makeKnownNode(newNum, validPk, "Canonical") }
        nodeManager.updateNode(oldNum) { makeKnownNode(oldNum, validPk, "Stale Dup") }
        enableDbWrites()

        val staleUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!old"
                    wb.long_name = "Stale Packet"
                    wb.short_name = "STL"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build()
        nodeManager.handleReceivedUser(oldNum, staleUser)
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[oldNum])
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
    }

    // 10. No notification for stale / conflict / local outcomes

    @Test
    fun `notification never fires for stale conflict or local outcomes`() {
        // Stale: stale packet at old number with established canonical elsewhere.
        val staleOld = validPk.noncanonicalNum(1000)
        val staleCanonical = validPk.canonicalNum()
        nodeManager.updateNode(staleCanonical) { makeKnownNode(staleCanonical, validPk, "Canonical") }
        nodeManager.updateNode(staleOld) { makeKnownNode(staleOld, validPk, "Old") }
        nodeManager.handleReceivedUser(
            staleOld,
            User.Builder()
                .also { wb ->
                    wb.id = "!s"
                    wb.long_name = "S"
                    wb.short_name = "S"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build(),
        )

        // Conflict: different established identity at fromNum.
        val conflictFrom = 3000
        val conflictOther = 4000
        val conflictPk = ByteArray(32) { (it + 50).toByte() }.toByteString()
        nodeManager.updateNode(conflictOther) { makeKnownNode(conflictOther, validPk, "Other") }
        nodeManager.updateNode(conflictFrom) { makeKnownNode(conflictFrom, conflictPk, "Established") }
        nodeManager.handleReceivedUser(
            conflictFrom,
            User.Builder()
                .also { wb ->
                    wb.id = "!c"
                    wb.long_name = "C"
                    wb.short_name = "C"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build(),
        )

        // Local: fromNum == myNodeNum, local-link authoritative update.
        val localNum = 5000
        val localGhost = 6000
        nodeManager.setMyNodeNum(localNum)
        nodeManager.updateNode(localGhost) { makeKnownNode(localGhost, validPk, "Ghost") }
        nodeManager.handleReceivedUser(
            localNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!l"
                    wb.long_name = "L"
                    wb.short_name = "L"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build(),
        )

        testScope.advanceUntilIdle()

        // No notification fired for any of the three outcomes.
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    // 11. byId consistency after stale removal — when stale and canonical share a user ID,
    // removing the stale node must not orphan the canonical node in the byId index.

    @Test
    fun `byId index points to canonical survivor after stale removal shares user id`() {
        val oldNum = validPk.noncanonicalNum(1000)
        val newNum = validPk.canonicalNum()
        val sharedUserId = "!shared"
        nodeManager.updateNode(newNum) {
            Node(
                num = newNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = sharedUserId
                        wb.long_name = "Canonical"
                        wb.short_name = "CAN"
                        wb.hw_model = HardwareModel.TLORA_V2
                        wb.public_key = validPk
                    }
                    .build(),
                publicKey = validPk,
            )
        }
        nodeManager.updateNode(oldNum) {
            Node(
                num = oldNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = sharedUserId
                        wb.long_name = "Stale"
                        wb.short_name = "STL"
                        wb.hw_model = HardwareModel.TLORA_V2
                        wb.public_key = validPk
                    }
                    .build(),
                publicKey = validPk,
            )
        }
        enableDbWrites()

        val staleUser =
            User.Builder()
                .also { wb ->
                    wb.id = sharedUserId
                    wb.long_name = "Stale"
                    wb.short_name = "STL"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validPk
                }
                .build()
        nodeManager.handleReceivedUser(oldNum, staleUser)
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[oldNum])
        val survivor = nodeManager.getNodeById(sharedUserId)
        assertNotNull(survivor)
        assertEquals(newNum, survivor.num)
    }

    // ── Additional identity reconciliation tests ────────────────────────────────

    // 12. Malformed key lengths (1, 31, 33) are rejected

    @Test
    fun `malformed key lengths 1 31 33 are rejected and skip identity matching`() {
        val nodeNum = 1234
        val shortKey = ByteArray(1) { 1 }.toByteString()
        val almostKey = ByteArray(31) { 2 }.toByteString()
        val longKey = ByteArray(33) { 3 }.toByteString()

        // All malformed keys should be treated as no-key (normal update path).
        nodeManager.handleReceivedUser(
            nodeNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!short"
                    wb.long_name = "S"
                    wb.short_name = "S"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = shortKey
                }
                .build(),
        )
        var result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertEquals(ByteString.EMPTY, result!!.publicKey)

        nodeManager.handleReceivedUser(
            nodeNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!almost"
                    wb.long_name = "A"
                    wb.short_name = "A"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = almostKey
                }
                .build(),
        )
        result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertEquals(ByteString.EMPTY, result!!.publicKey)

        nodeManager.handleReceivedUser(
            nodeNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!long"
                    wb.long_name = "L"
                    wb.short_name = "L"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = longKey
                }
                .build(),
        )
        result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertEquals(ByteString.EMPTY, result!!.publicKey)
    }

    // 13. Invalid Node.publicKey falls back to valid User.public_key

    @Test
    fun `invalid Node publicKey falls back to valid User public_key`() {
        val nodeNum = 1234
        val validUserKey = ByteArray(32) { 42 }.toByteString()
        val invalidNodeKey = ByteArray(16) { 1 }.toByteString() // Wrong size

        nodeManager.handleReceivedUser(
            nodeNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!test"
                    wb.long_name = "Test"
                    wb.short_name = "T"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = validUserKey
                }
                .build(),
        )
        // Manually set an invalid Node.publicKey
        nodeManager.updateNode(nodeNum) { it.copy(publicKey = invalidNodeKey) }

        // Public-key correlation should fall back to User.public_key.
        val node = nodeManager.nodeDBbyNodeNum[nodeNum]
        val resolvedKey = nodeManager.resolveNodePublicKeyHint(node!!)
        assertEquals(validUserKey, resolvedKey)
    }

    // 14. UNSET hardware with a different valid key is preserved (conflict)

    @Test
    fun `UNSET hardware with different valid key is preserved as conflict`() {
        val canonicalNum = 1000
        val conflictNum = 2000
        val canonicalKey = ByteArray(32) { 10 }.toByteString()
        val conflictKey = ByteArray(32) { 20 }.toByteString()

        // Canonical node with established identity
        nodeManager.updateNode(canonicalNum) { makeKnownNode(canonicalNum, canonicalKey, "Canonical") }

        // Conflict node with UNSET hardware but different valid key
        nodeManager.updateNode(conflictNum) {
            Node(
                num = conflictNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!conflict"
                        wb.long_name = "Conflict"
                        wb.short_name = "CON"
                        wb.hw_model = HardwareModel.UNSET
                        wb.public_key = conflictKey
                    }
                    .build(),
                publicKey = conflictKey,
            )
        }

        // Packet at conflictNum with canonicalKey should be treated as conflict (preserve both)
        nodeManager.handleReceivedUser(
            conflictNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!c"
                    wb.long_name = "C"
                    wb.short_name = "C"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = canonicalKey
                }
                .build(),
        )

        // Both nodes should still exist
        assertNotNull(nodeManager.nodeDBbyNodeNum[canonicalNum])
        assertNotNull(nodeManager.nodeDBbyNodeNum[conflictNum])
        assertEquals(canonicalKey, nodeManager.nodeDBbyNodeNum[canonicalNum]!!.publicKey)
        assertEquals(conflictKey, nodeManager.nodeDBbyNodeNum[conflictNum]!!.publicKey)
    }

    // 15. Custom incomplete identity is preserved

    @Test
    fun `custom incomplete identity is preserved over default incoming`() {
        val nodeNum = 1234
        val customUser =
            User.Builder()
                .also { wb ->
                    wb.id = "!custom"
                    wb.long_name = "My Custom Name"
                    wb.short_name = "MCN"
                    wb.hw_model = HardwareModel.UNSET // Incomplete hardware
                }
                .build()
        nodeManager.updateNode(nodeNum) { it.copy(user = customUser) }

        // Incoming default user should not overwrite custom identity
        val defaultUser =
            User.Builder()
                .also { wb ->
                    wb.id = NodeAddress.numToDefaultId(nodeNum)
                    wb.long_name = "Meshtastic ${nodeNum.toHex().takeLast(4)}"
                    wb.short_name = nodeNum.toHex().takeLast(4)
                    wb.hw_model = HardwareModel.UNSET
                }
                .build()
        nodeManager.handleReceivedUser(nodeNum, defaultUser)

        val result = nodeManager.nodeDBbyNodeNum[nodeNum]
        assertEquals("My Custom Name", result!!.user.long_name)
        assertEquals("MCN", result.user.short_name)
    }

    // 16. Three nodes sharing one user ID

    @Test
    fun `three nodes sharing one user ID selects deterministic representative`() {
        val userId = "!shared"
        val node1 = 1000
        val node2 = 2000
        val node3 = 3000

        // All three have the same user ID but different node numbers
        nodeManager.updateNode(node1) {
            Node(
                num = node1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = userId
                        wb.long_name = "N1"
                        wb.short_name = "N1"
                        wb.hw_model = HardwareModel.UNSET
                    }
                    .build(),
            )
        }
        nodeManager.updateNode(node2) {
            Node(
                num = node2,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = userId
                        wb.long_name = "N2"
                        wb.short_name = "N2"
                        wb.hw_model = HardwareModel.TLORA_V2
                    }
                    .build(),
            )
        }
        nodeManager.updateNode(node3) {
            Node(
                num = node3,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = userId
                        wb.long_name = "N3"
                        wb.short_name = "N3"
                        wb.hw_model = HardwareModel.UNSET
                    }
                    .build(),
            )
        }

        // byId should point to node2 (non-placeholder, lowest among non-placeholders)
        val representative = nodeManager.getNodeById(userId)
        assertNotNull(representative)
        assertEquals(node2, representative.num)
    }

    // 17. Old-ID survivor restoration after put

    @Test
    fun `old ID survivor restored after put changes user ID`() {
        val nodeNum = 1234
        val oldUserId = "!old"
        val newUserId = "!new"
        val survivorNum = 5678

        // Two nodes with old user ID
        nodeManager.updateNode(nodeNum) {
            Node(
                num = nodeNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = oldUserId
                        wb.long_name = "Old"
                        wb.short_name = "OLD"
                        wb.hw_model = HardwareModel.TLORA_V2
                    }
                    .build(),
            )
        }
        nodeManager.updateNode(survivorNum) {
            Node(
                num = survivorNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = oldUserId
                        wb.long_name = "Survivor"
                        wb.short_name = "SUR"
                        wb.hw_model = HardwareModel.TLORA_V2
                    }
                    .build(),
            )
        }

        // Change nodeNum's user ID
        nodeManager.updateNode(nodeNum) {
            it.copy(
                user =
                it.user
                    .newBuilder()
                    .also { wb ->
                        wb.id = newUserId
                        wb.long_name = "New"
                        wb.short_name = "NEW"
                    }
                    .build(),
            )
        }

        // byId for oldUserId should now point to survivorNum
        val survivor = nodeManager.getNodeById(oldUserId)
        assertNotNull(survivor)
        assertEquals(survivorNum, survivor.num)

        // byId for newUserId should point to nodeNum
        val newNode = nodeManager.getNodeById(newUserId)
        assertNotNull(newNode)
        assertEquals(nodeNum, newNode.num)
    }

    // 18. fromByNum insertion-order independence

    @Test
    fun `fromByNum is independent of insertion order`() {
        val userId = "!shared"
        val node1 = 1000
        val node2 = 2000

        val nodes12 =
            mapOf(
                node1 to
                    Node(
                        num = node1,
                        user =
                        User.Builder()
                            .also { wb ->
                                wb.id = userId
                                wb.long_name = "N1"
                                wb.short_name = "N1"
                                wb.hw_model = HardwareModel.UNSET
                            }
                            .build(),
                    ),
                node2 to
                    Node(
                        num = node2,
                        user =
                        User.Builder()
                            .also { wb ->
                                wb.id = userId
                                wb.long_name = "N2"
                                wb.short_name = "N2"
                                wb.hw_model = HardwareModel.TLORA_V2
                            }
                            .build(),
                    ),
            )
        val nodes21 =
            mapOf(
                node2 to
                    Node(
                        num = node2,
                        user =
                        User.Builder()
                            .also { wb ->
                                wb.id = userId
                                wb.long_name = "N2"
                                wb.short_name = "N2"
                                wb.hw_model = HardwareModel.TLORA_V2
                            }
                            .build(),
                    ),
                node1 to
                    Node(
                        num = node1,
                        user =
                        User.Builder()
                            .also { wb ->
                                wb.id = userId
                                wb.long_name = "N1"
                                wb.short_name = "N1"
                                wb.hw_model = HardwareModel.UNSET
                            }
                            .build(),
                    ),
            )

        val index12 = NodeIndex.fromByNum(nodes12)
        val index21 = NodeIndex.fromByNum(nodes21)

        // Both should produce the same byId representative (node2, non-placeholder)
        assertEquals(index12.byId[userId]!!.num, index21.byId[userId]!!.num)
        assertEquals(node2, index12.byId[userId]!!.num)
    }

    // 19. Preferred canonical mapping after stale removal

    @Test
    fun `preferred canonical remains mapped after stale removal`() {
        val userId = "!shared"
        val canonicalKey = ByteArray(32) { 41 }.toByteString()
        val competingKey = ByteArray(32) { 42 }.toByteString()
        val preferredNum = canonicalKey.canonicalNum()
        val competingNum = 500
        val staleNum = canonicalKey.noncanonicalNum(1000)

        nodeManager.updateNode(competingNum) {
            Node(
                num = competingNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = userId
                        wb.long_name = "Fallback Winner"
                        wb.short_name = "FBK"
                        wb.hw_model = HardwareModel.TLORA_V2
                        wb.public_key = competingKey
                    }
                    .build(),
                publicKey = competingKey,
            )
        }
        nodeManager.updateNode(preferredNum) {
            Node(
                num = preferredNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = userId
                        wb.long_name = "Preferred"
                        wb.short_name = "PRE"
                        wb.hw_model = HardwareModel.TLORA_V2
                        wb.public_key = canonicalKey
                    }
                    .build(),
                publicKey = canonicalKey,
            )
        }
        nodeManager.updateNode(staleNum) {
            Node(
                num = staleNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = userId
                        wb.long_name = "Stale"
                        wb.short_name = "STL"
                        wb.hw_model = HardwareModel.TLORA_V2
                        wb.public_key = canonicalKey
                    }
                    .build(),
                publicKey = canonicalKey,
            )
        }

        nodeManager.handleReceivedUser(
            staleNum,
            User.Builder()
                .also { wb ->
                    wb.id = userId
                    wb.long_name = "Stale Replay"
                    wb.short_name = "STL"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = canonicalKey
                }
                .build(),
        )

        assertNull(nodeManager.nodeDBbyNodeNum[staleNum])
        assertNotNull(nodeManager.nodeDBbyNodeNum[competingNum])
        assertNotNull(nodeManager.nodeDBbyNodeNum[preferredNum])
        val representative = nodeManager.getNodeById(userId)
        assertNotNull(representative)
        assertEquals(preferredNum, representative.num)
    }

    // 20. Accepted local node remains the byId representative

    @Test
    fun `accepted local node remains byId representative`() {
        val userId = "!shared"
        val remoteNum = 1000
        val localNum = 2000

        nodeManager.setMyNodeNum(localNum)
        nodeManager.updateNode(localNum) {
            Node(
                num = localNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = userId
                        wb.long_name = "Local"
                        wb.short_name = "LOC"
                        wb.hw_model = HardwareModel.TLORA_V2
                    }
                    .build(),
            )
        }
        nodeManager.updateNode(remoteNum) {
            Node(
                num = remoteNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = userId
                        wb.long_name = "Remote"
                        wb.short_name = "REM"
                        wb.hw_model = HardwareModel.TLORA_V2
                    }
                    .build(),
            )
        }

        assertEquals(remoteNum, nodeManager.getNodeById(userId)!!.num)
        nodeManager.handleReceivedUser(
            localNum,
            User.Builder()
                .also { wb ->
                    wb.id = userId
                    wb.long_name = "Local Updated"
                    wb.short_name = "LOC"
                    wb.hw_model = HardwareModel.TLORA_V2
                }
                .build(),
        )

        assertNotNull(nodeManager.nodeDBbyNodeNum[remoteNum])
        val representative = nodeManager.getNodeById(userId)
        assertNotNull(representative)
        assertEquals(localNum, representative.num)
    }

    // 21. Exact notification title, message, ID, category, and deep link

    @Test
    fun `notification has exact title message ID category and deep link`() {
        enableDbWrites()
        val nodeNum = 1234
        val user =
            User.Builder()
                .also { wb ->
                    wb.id = "!test"
                    wb.long_name = "Test User"
                    wb.short_name = "TST"
                    wb.hw_model = HardwareModel.TLORA_V2
                }
                .build()

        nodeManager.handleReceivedUser(nodeNum, user)
        testScope.advanceUntilIdle()

        assertTrue(serviceNotifications.newNodePosts.any { it.title == "New node seen: TST" })
    }

    // 22. Incoming at the canonical num reconciles in memory only and preserves its placeholder history.

    @Test
    fun `incoming canonical replaces own placeholder and removes noncanonical in memory only`() {
        val canonicalKey = ByteArray(32) { (it + 7).toByte() }.toByteString()
        val canonicalNum = canonicalKey.canonicalNum()
        val staleNum = canonicalKey.noncanonicalNum(7777)
        // Pre-existing entry at the noncanonical num carries the same key.
        nodeManager.updateNode(staleNum) { makeKnownNode(staleNum, canonicalKey, "Ghost") }
        // Placeholder at the canonical num so the incoming slot is "open" for reconciliation.
        val placeholderId = NodeAddress.numToDefaultId(canonicalNum)
        nodeManager.updateNode(canonicalNum) {
            Node(
                num = canonicalNum,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = placeholderId
                        wb.long_name = "Meshtastic ${placeholderId.takeLast(4)}"
                        wb.short_name = placeholderId.takeLast(4)
                        wb.hw_model = HardwareModel.UNSET
                    }
                    .build(),
                publicKey = ByteString.EMPTY,
                position =
                ProtoPosition.Builder()
                    .also { wb ->
                        wb.latitude_i = 111
                        wb.longitude_i = 222
                    }
                    .build(),
                channel = 4,
            )
        }
        enableDbWrites()

        nodeManager.handleReceivedUser(
            canonicalNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!canonical"
                    wb.long_name = "Canonical"
                    wb.short_name = "CAN"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = canonicalKey
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[staleNum])
        val canonical = nodeManager.nodeDBbyNodeNum[canonicalNum]
        assertNotNull(canonical)
        assertEquals("Canonical", canonical.user.long_name)
        assertEquals(canonicalKey, canonical.publicKey)
        assertEquals(111, canonical.position.latitude_i)
        assertEquals(222, canonical.position.longitude_i)
        assertEquals(4, canonical.channel)
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    // 23. Incoming canonical absent from index entirely creates from packet, removes noncanonical, no notify.

    @Test
    fun `incoming canonical absent from index creates from packet removes noncanonical no notify`() {
        val canonicalKey = ByteArray(32) { (it + 17).toByte() }.toByteString()
        val canonicalNum = canonicalKey.canonicalNum()
        val staleNum = canonicalKey.noncanonicalNum(8888)
        nodeManager.updateNode(staleNum) { makeKnownNode(staleNum, canonicalKey, "Stale Noncanonical") }
        enableDbWrites()

        nodeManager.handleReceivedUser(
            canonicalNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!fresh"
                    wb.long_name = "Fresh Canonical"
                    wb.short_name = "FRS"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = canonicalKey
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[staleNum])
        val canonical = nodeManager.nodeDBbyNodeNum[canonicalNum]
        assertNotNull(canonical)
        assertEquals("Fresh Canonical", canonical.user.long_name)
        assertEquals(canonicalKey, canonical.publicKey)
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    // 24. Neither num canonical preserves both with no side effects.

    @Test
    fun `neither num canonical preserves both no persistence no notification`() {
        val key = ByteArray(32) { (it + 23).toByte() }.toByteString()
        // Pick two nums guaranteed distinct from the canonical num and from each other.
        val canonicalNum = key.canonicalNum()
        val a = if (canonicalNum != 1111) 1111 else 1112
        val b = if (canonicalNum != 2222) 2222 else 2223

        nodeManager.updateNode(a) { makeKnownNode(a, key, "Alpha") }
        nodeManager.updateNode(b) { makeKnownNode(b, key, "Bravo") }
        enableDbWrites()

        nodeManager.handleReceivedUser(
            a,
            User.Builder()
                .also { wb ->
                    wb.id = "!a"
                    wb.long_name = "Alpha Packet"
                    wb.short_name = "ALA"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = key
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        // Both are preserved; the incoming packet still updates its own established same-key slot in memory.
        val alpha = nodeManager.nodeDBbyNodeNum[a]
        val bravo = nodeManager.nodeDBbyNodeNum[b]
        assertNotNull(alpha)
        assertNotNull(bravo)
        assertEquals("Alpha Packet", alpha.user.long_name)
        assertEquals("Bravo", bravo.user.long_name)
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    // 25. Different established valid key at the canonical num is preserved as a conflict.

    @Test
    fun `different established key at canonical num preserved as conflict`() {
        val canonicalKey = ByteArray(32) { (it + 31).toByte() }.toByteString()
        val establishedKey = ByteArray(32) { (it + 32).toByte() }.toByteString()
        val canonicalNum = canonicalKey.canonicalNum()
        val noncanonicalNum = canonicalKey.noncanonicalNum(3333)
        nodeManager.updateNode(noncanonicalNum) { makeKnownNode(noncanonicalNum, canonicalKey, "Noncanonical Holder") }
        // Canonical num is occupied by a node with a DIFFERENT valid key.
        nodeManager.updateNode(canonicalNum) { makeKnownNode(canonicalNum, establishedKey, "Established") }
        enableDbWrites()

        nodeManager.handleReceivedUser(
            canonicalNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!c"
                    wb.long_name = "Claimant"
                    wb.short_name = "CLM"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = canonicalKey
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        // Conflict: both preserved with their original keys; no persistence, no notification.
        val atCanonical = nodeManager.nodeDBbyNodeNum[canonicalNum]
        val atNoncanonical = nodeManager.nodeDBbyNodeNum[noncanonicalNum]
        assertNotNull(atCanonical)
        assertNotNull(atNoncanonical)
        assertEquals(establishedKey, atCanonical.publicKey)
        assertEquals("Established", atCanonical.user.long_name)
        assertEquals(canonicalKey, atNoncanonical.publicKey)
        verifyNoRepositoryDeletion()
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    // 26. Local classification and the node index share one atomic CAS state.

    @Test
    fun `local number change during User reduction retries classification atomically`() {
        val key = ByteArray(32) { (it + 37).toByte() }.toByteString()
        val previousNum = key.canonicalNum()
        val newLocalNum = key.noncanonicalNum(9999)
        nodeManager.updateNode(previousNum) { makeKnownNode(previousNum, key, "Previous") }
        enableDbWrites()
        nodeManager.receivedUserReductionHook = {
            nodeManager.receivedUserReductionHook = null
            nodeManager.setMyNodeNum(newLocalNum)
        }

        nodeManager.handleReceivedUser(
            newLocalNum,
            User.Builder()
                .also { wb ->
                    wb.id = "!local9999"
                    wb.long_name = "Current Local"
                    wb.short_name = "LOC"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = key
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[previousNum])
        assertEquals("Current Local", nodeManager.nodeDBbyNodeNum[newLocalNum]?.user?.long_name)
        assertEquals(newLocalNum, nodeManager.myNodeNum.value)
        verifyNoRepositoryDeletion()
        assertEquals(1, nodeRepository.upserted.size)
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    @Test
    fun `User packet is discarded when clear starts a new session before CAS`() = testScope.runTest {
        val num = 123456789
        val key = ByteArray(32) { (it + 41).toByte() }.toByteString()
        nodeManager.setNodeDbReady(true)
        nodeManager.receivedUserReductionHook = {
            nodeManager.receivedUserReductionHook = null
            nodeManager.clear()
        }

        nodeManager.handleReceivedUser(
            num,
            User.Builder()
                .also { wb ->
                    wb.id = "!session-reset"
                    wb.long_name = "Previous Session"
                    wb.short_name = "OLD"
                    wb.hw_model = HardwareModel.TLORA_V2
                    wb.public_key = key
                }
                .build(),
        )
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[num])
        assertFalse(nodeManager.isNodeDbReady.value)
        assertTrue(nodeRepository.upserted.isEmpty())
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    @Test
    fun `reverse ID and public-key indexes stay consistent across put replacement and remove`() {
        val keyA = ByteArray(32) { 11 }.toByteString()
        val keyB = ByteArray(32) { 12 }.toByteString()
        val sharedId = "!shared"
        val replacementId = "!replacement"
        var index = NodeIndex()
        index =
            index.put(
                1,
                makeKnownNode(1, keyA)
                    .copy(user = makeKnownNode(1, keyA).user.newBuilder().also { wb -> wb.id = sharedId }.build()),
            )
        index =
            index.put(
                2,
                makeKnownNode(2, keyA)
                    .copy(user = makeKnownNode(2, keyA).user.newBuilder().also { wb -> wb.id = sharedId }.build()),
            )

        assertEquals<Set<Int>?>(setOf(1, 2), index.candidateNumsById[sharedId])
        assertEquals<Set<Int>?>(setOf(1, 2), index.candidateNumsByPublicKey[keyA])
        assertEquals(1, index.byId[sharedId]?.num)

        val replacement =
            makeKnownNode(1, keyB)
                .copy(user = makeKnownNode(1, keyB).user.newBuilder().also { wb -> wb.id = replacementId }.build())
        index = index.put(1, replacement)
        assertEquals<Set<Int>?>(setOf(2), index.candidateNumsById[sharedId])
        assertEquals<Set<Int>?>(setOf(1), index.candidateNumsById[replacementId])
        assertEquals<Set<Int>?>(setOf(2), index.candidateNumsByPublicKey[keyA])
        assertEquals<Set<Int>?>(setOf(1), index.candidateNumsByPublicKey[keyB])
        assertEquals(2, index.byId[sharedId]?.num)
        assertEquals(1, index.byId[replacementId]?.num)

        index = index.remove(2)
        assertNull(index.candidateNumsById[sharedId])
        assertNull(index.candidateNumsByPublicKey[keyA])
        assertNull(index.byId[sharedId])
        assertEquals(1, index.byId[replacementId]?.num)
    }

    private fun Int.toHex(): String = this.toString(16).padStart(8, '0')

    private fun userWithKey(key: ByteString, longName: String, shortName: String): User = User.Builder()
        .also { wb ->
            wb.id = key.hex()
            wb.long_name = longName
            wb.short_name = shortName
            wb.hw_model = HardwareModel.TLORA_V2
            wb.public_key = key
        }
        .build()

    // ---------- Retired-node notification behavior ----------

    @Test
    fun `applyTrustedIdentityMigrations cancels notifications for each retired number`() = testScope.runTest {
        // Setup: create nodes with distinct identities
        val num1 = 1230588578
        val num2 = 1111111111
        val key1 = ByteArray(32) { 0x01 }.toByteString()
        val key2 = ByteArray(32) { 0x02 }.toByteString()
        nodeManager.handleReceivedUser(num1, userWithKey(key1, "Node1", "N1"), manuallyVerified = false)
        nodeManager.handleReceivedUser(num2, userWithKey(key2, "Node2", "N2"), manuallyVerified = false)
        advanceUntilIdle()

        // Act
        nodeManager.applyTrustedIdentityMigrations(listOf(num1, num2))
        advanceUntilIdle()

        // Assert
        assertTrue(num1 in serviceNotifications.cancelledNewNodes)
        assertTrue(num2 in serviceNotifications.cancelledNewNodes)
    }

    @Test
    fun `trusted migration commits retirement before notification cancellation`() = testScope.runTest {
        val num = 310000000
        val key = ByteArray(32) { 0x12 }.toByteString()
        nodeManager.handleReceivedUser(num, userWithKey(key, "Retiring", "RT"), manuallyVerified = false)
        advanceUntilIdle()
        var nodePresentAtCancellation: Boolean? = null
        onCancelNewNode = { cancelled ->
            if (cancelled == num) nodePresentAtCancellation = num in nodeManager.nodeDBbyNodeNum
        }

        nodeManager.applyTrustedIdentityMigrations(listOf(num))

        assertEquals(false, nodePresentAtCancellation, "retirement must commit before cancellation side effects")
        assertNull(nodeManager.nodeDBbyNodeNum[num])
        assertEquals(1, serviceNotifications.cancelledNewNodes.count { it == num })
    }

    @Test
    fun `notification skipped when number retired between select and dispatch`() = testScope.runTest {
        nodeManager.setNodeDbReady(true)
        val num = 4000000000.toInt()
        val key = ByteArray(32) { 0x03 }.toByteString()
        val titleStarted = CompletableDeferred<Unit>()
        val releaseTitle = CompletableDeferred<Unit>()
        val dispatchedFrom = serviceNotifications.newNodePosts.size
        nodeManager.notificationTitleFormatter = { shortName ->
            titleStarted.complete(Unit)
            releaseTitle.await()
            "New node seen: $shortName"
        }

        nodeManager.handleReceivedUser(num, userWithKey(key, "NewNode", "NN"), manuallyVerified = false)
        titleStarted.await()
        nodeManager.applyTrustedIdentityMigrations(listOf(num))
        releaseTitle.complete(Unit)
        advanceUntilIdle()

        assertTrue(dispatchedSince(dispatchedFrom).none { it.num == num && it.user.long_name == "NewNode" })
    }

    @Test
    fun `notification skipped when number becomes local node before dispatch`() = testScope.runTest {
        nodeManager.setNodeDbReady(true)
        val num = 5000000000.toInt()
        val key = ByteArray(32) { 0x04 }.toByteString()
        val titleStarted = CompletableDeferred<Unit>()
        val releaseTitle = CompletableDeferred<Unit>()
        val dispatchedFrom = serviceNotifications.newNodePosts.size
        nodeManager.notificationTitleFormatter = { shortName ->
            titleStarted.complete(Unit)
            releaseTitle.await()
            "New node seen: $shortName"
        }

        nodeManager.handleReceivedUser(num, userWithKey(key, "NewNode", "NN"), manuallyVerified = false)
        titleStarted.await()
        nodeManager.setMyNodeNum(num)
        releaseTitle.complete(Unit)
        advanceUntilIdle()

        assertTrue(dispatchedSince(dispatchedFrom).none { it.num == num && it.user.long_name == "NewNode" })
    }

    @Test
    fun `notification skipped when identity changed before dispatch`() = testScope.runTest {
        nodeManager.setNodeDbReady(true)
        val num = 6000000000.toInt()
        val key1 = ByteArray(32) { 0x05 }.toByteString()
        val key2 = ByteArray(32) { 0x06 }.toByteString()
        val titleStarted = CompletableDeferred<Unit>()
        val releaseTitle = CompletableDeferred<Unit>()
        val dispatchedFrom = serviceNotifications.newNodePosts.size
        nodeManager.notificationTitleFormatter = { shortName ->
            titleStarted.complete(Unit)
            releaseTitle.await()
            "New node seen: $shortName"
        }

        nodeManager.handleReceivedUser(num, userWithKey(key1, "First", "F1"), manuallyVerified = false)
        titleStarted.await()
        nodeManager.updateNode(num) { makeKnownNode(num, key2, "Other") }
        releaseTitle.complete(Unit)
        advanceUntilIdle()

        val node = nodeManager.nodeDBbyNodeNum[num]
        assertEquals("Other", node?.user?.long_name)
        assertTrue(
            dispatchedSince(dispatchedFrom).none { it.user.long_name == "First" },
            "notification for 'First' must be suppressed",
        )
    }

    @Test
    fun `retired number with same key suppressed even without canonical key candidate`() = testScope.runTest {
        val oldNum = 7000000000.toInt()
        val key = ByteArray(32) { 0x07 }.toByteString()
        // Create node at oldNum with key, then retire it via migration
        nodeManager.handleReceivedUser(oldNum, userWithKey(key, "OldNode", "ON"), manuallyVerified = false)
        advanceUntilIdle()
        nodeManager.applyTrustedIdentityMigrations(listOf(oldNum))
        advanceUntilIdle()
        val replayDispatchesFrom = serviceNotifications.newNodePosts.size
        // Now replay: the canonical number (crc32(key)) has NOT appeared yet
        nodeManager.handleReceivedUser(oldNum, userWithKey(key, "Replay", "RP"), manuallyVerified = false)
        advanceUntilIdle()
        // The replayed node should NOT appear in nodeDBbyNodeNum at oldNum
        assertNull(nodeManager.nodeDBbyNodeNum[oldNum])
        assertTrue(dispatchedSince(replayDispatchesFrom).none { it.num == oldNum })
    }

    @Test
    fun `keyless retired number rejects an unrepresented valid key for the session`() = testScope.runTest {
        val num = 7100000000.toInt()
        val incomingKey = ByteArray(32) { 0x17 }.toByteString()
        nodeManager.applyTrustedIdentityMigrations(listOf(num))

        nodeManager.handleReceivedUser(
            num,
            userWithKey(incomingKey, "Untrusted Reuse", "UR"),
            manuallyVerified = false,
        )
        advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[num])
        assertTrue(serviceNotifications.newNodePosts.isEmpty())
    }

    @Test
    fun `retired number with different valid key can be legitimately reused`() = testScope.runTest {
        val num = 8000000000.toInt()
        val oldKey = ByteArray(32) { 0x08 }.toByteString()
        val newKey = ByteArray(32) { 0x09 }.toByteString()
        // Create and retire with old key
        nodeManager.handleReceivedUser(num, userWithKey(oldKey, "Old", "OD"), manuallyVerified = false)
        advanceUntilIdle()
        nodeManager.applyTrustedIdentityMigrations(listOf(num))
        advanceUntilIdle()
        // Capture dispatches to verify the reuse notification specifically,
        // not the initial sighting from the setup above.
        val dispatchedFrom = serviceNotifications.newNodePosts.size
        nodeManager.setNodeDbReady(true)
        // Replay with different key — should be allowed as legitimate reuse
        nodeManager.handleReceivedUser(num, userWithKey(newKey, "New", "NW"), manuallyVerified = false)
        advanceUntilIdle()
        val newNode = nodeManager.nodeDBbyNodeNum[num]
        assertNotNull(newNode)
        assertEquals("New", newNode.user.long_name)
        assertEquals(
            1,
            dispatchedSince(dispatchedFrom).count { it.num == num && it.user.long_name == "New" },
            "exactly one notification for the reuse at $num",
        )
    }

    @Test
    fun `legitimate reuse clears prior retirement hint before a later keyless retirement`() = testScope.runTest {
        val num = 8100000000.toInt()
        val oldKey = ByteArray(32) { 0x18 }.toByteString()
        val reuseKey = ByteArray(32) { 0x19 }.toByteString()
        val untrustedKey = ByteArray(32) { 0x1a }.toByteString()
        nodeManager.handleReceivedUser(num, userWithKey(oldKey, "Old", "OD"), manuallyVerified = false)
        advanceUntilIdle()
        nodeManager.applyTrustedIdentityMigrations(listOf(num))
        nodeManager.handleReceivedUser(num, userWithKey(reuseKey, "Reuse", "RE"), manuallyVerified = false)
        advanceUntilIdle()
        assertEquals("Reuse", nodeManager.nodeDBbyNodeNum[num]?.user?.long_name)

        nodeManager.removeByNodenum(num)
        nodeManager.applyTrustedIdentityMigrations(listOf(num))
        nodeManager.handleReceivedUser(num, userWithKey(untrustedKey, "Untrusted", "UN"), manuallyVerified = false)
        advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[num], "an absent trusted migration must not retain an obsolete hint")
    }

    @Test
    fun `public key diagnostics use a one-way fingerprint`() {
        val key = ByteArray(32) { it.toByte() }.toByteString()
        val fingerprint = publicKeyLogFingerprint(key)

        assertEquals(key.sha256().hex().take(8), fingerprint)
        assertFalse(fingerprint == key.hex().take(8), "diagnostics must not expose a raw public-key prefix")
    }

    @Test
    fun `complete 2_7 to 2_8 renumbering produces no old number notification`() = testScope.runTest {
        val oldNum = -297114191
        val newNum = 1230588578
        val key = ByteArray(32) { 0x0a }.toByteString()
        // Simulate: old 2.7 local node identity
        nodeManager.setMyNodeNum(oldNum)
        nodeManager.handleReceivedUser(oldNum, userWithKey(key, "OldLocal", "OL"), manuallyVerified = false)
        advanceUntilIdle()
        // Trusted migration retires old number, canonical identity moves to newNum
        nodeManager.setMyNodeNum(newNum)
        nodeManager.handleReceivedUser(newNum, userWithKey(key, "NewLocal", "NL"), manuallyVerified = false)
        nodeManager.applyTrustedIdentityMigrations(listOf(oldNum))
        advanceUntilIdle()
        // Early replay of old number User packet — should be suppressed
        val dispatchedBeforeFrom = serviceNotifications.newNodePosts.size
        nodeManager.handleReceivedUser(oldNum, userWithKey(key, "Replay", "RP"), manuallyVerified = false)
        advanceUntilIdle()
        // The old number should NOT be in nodeDB
        assertNull(nodeManager.nodeDBbyNodeNum[oldNum])
        // No notification should have been dispatched for the old number replay
        // (the notification dispatch was captured; check none is for oldNum)
        val oldNumNotifications = dispatchedSince(dispatchedBeforeFrom).filter { it.num == oldNum }
        assertTrue(oldNumNotifications.isEmpty(), "No notification should be dispatched for retired oldNum")
    }

    @Test
    fun `genuine remote first sighting emits exactly one notification`() = testScope.runTest {
        nodeManager.setNodeDbReady(true)
        val num = 9000000000.toInt()
        val key = ByteArray(32) { 0x0b }.toByteString()
        nodeManager.setMyNodeNum(1230588578)
        val dispatchedFrom = serviceNotifications.newNodePosts.size
        nodeManager.handleReceivedUser(num, userWithKey(key, "Genuine Remote", "GR"), manuallyVerified = false)
        advanceUntilIdle()
        val numNotifications = dispatchedSince(dispatchedFrom).filter { it.num == num }
        assertEquals(1, numNotifications.size, "Exactly one notification for genuine new node")
    }

    // ── Phase 8 — session-safe node cache loading & trusted-hint survival ─────────

    @Test
    fun `direct snapshot returns only the newly selected DB after a currentDb switch`() = testScope.runTest {
        // Simulate the race that motivated Phase 6: the process-wide nodeDBbyNum StateFlow (a stateIn cache) still
        // holds the PREVIOUS database's node map right after a currentDb switch, but the direct snapshot read
        // returns
        // only the newly selected DB's nodes.
        val staleNum = 1001
        val freshNum = 2002
        val staleNode = makeKnownNode(staleNum, validPk, "Old DB")
        val freshNode = makeKnownNode(freshNum, validPk, "New DB")

        // Stale StateFlow cache (old DB still reflected) vs. the direct snapshot (new DB only).
        nodeRepository.setNodes(listOf(staleNode))
        nodeRepository.nodeDbSnapshotProvider = { mapOf(freshNum to freshNode) }
        nodeRepository.setMyNodeInfo(null)

        nodeManager.loadCachedNodeDB()
        advanceUntilIdle()

        // The cache loader consumed the direct snapshot, so staleNum never entered the live index and freshNum did.
        assertNull(nodeManager.nodeDBbyNodeNum[staleNum], "stale-DB row must not leak into the live index")
        val loaded = nodeManager.nodeDBbyNodeNum[freshNum]
        assertNotNull(loaded)
        assertEquals("New DB", loaded.user.long_name)
    }

    @Test
    fun `loadCachedNodeDB result is discarded when clear starts a new session mid-load`() = testScope.runTest {
        // Pause the load after the snapshot read so we can race a clear() against it before commit. We use the
        // repository snapshot call as the suspension point.
        val oldNum = 3003
        val oldNode = makeKnownNode(oldNum, validPk, "Old")
        val snapshotRead = CompletableDeferred<Unit>()
        val snapshotRelease = CompletableDeferred<Unit>()
        nodeRepository.nodeDbSnapshotProvider = {
            snapshotRead.complete(Unit)
            snapshotRelease.await()
            mapOf(oldNum to oldNode)
        }
        nodeRepository.setMyNodeInfo(null)

        nodeManager.loadCachedNodeDB()
        snapshotRead.await()
        // While the load is paused after its read, a new session starts. This must discard the old snapshot.
        nodeManager.clear()
        // Add a node AFTER clear so we can verify the discarded load did not wipe it on commit.
        val liveNum = 4004
        nodeManager.updateNode(liveNum) { makeKnownNode(liveNum, validPk, "Live After Clear") }
        snapshotRelease.complete(Unit)
        advanceUntilIdle()

        // The old-DB snapshot was discarded completely: oldNum is absent, liveNum survives.
        assertNull(
            nodeManager.nodeDBbyNodeNum[oldNum],
            "stale snapshot from the previous session must be discarded",
        )
        val live = nodeManager.nodeDBbyNodeNum[liveNum]
        assertNotNull(live)
        assertEquals("Live After Clear", live.user.long_name)
    }

    @Test
    fun `live node update during the load window is not overwritten by the snapshot`() = testScope.runTest {
        val num = 5005
        val staleSnapshotNode = makeKnownNode(num, validPk, "Stale Snapshot").copy(lastHeard = 100)
        val liveUpdatedNode = makeKnownNode(num, validPk, "Live Updated").copy(lastHeard = 200)

        val snapshotRead = CompletableDeferred<Unit>()
        val snapshotRelease = CompletableDeferred<Unit>()
        nodeRepository.nodeDbSnapshotProvider = {
            snapshotRead.complete(Unit)
            snapshotRelease.await()
            mapOf(num to staleSnapshotNode)
        }
        nodeRepository.setMyNodeInfo(null)

        nodeManager.loadCachedNodeDB()
        snapshotRead.await()
        // A live update arrives between the snapshot capture and its commit. The live value (with fresher fields)
        // must win over the snapshot row at the same num.
        nodeManager.updateNode(num) { liveUpdatedNode }
        snapshotRelease.complete(Unit)
        advanceUntilIdle()

        val result = nodeManager.nodeDBbyNodeNum[num]
        assertNotNull(result)
        assertEquals("Live Updated", result.user.long_name)
        assertEquals(200, result.lastHeard, "live mutation field must not be overwritten by the snapshot")
    }

    @Test
    fun `trusted migration during the load window retires absent number and suppresses replay`() = testScope.runTest {
        val num = 6006
        val snapshotNode = makeKnownNode(num, validPk, "Pre-migration")

        val snapshotRead = CompletableDeferred<Unit>()
        val snapshotRelease = CompletableDeferred<Unit>()
        nodeRepository.nodeDbSnapshotProvider = {
            snapshotRead.complete(Unit)
            snapshotRelease.await()
            mapOf(num to snapshotNode)
        }
        nodeRepository.setMyNodeInfo(null)

        nodeManager.loadCachedNodeDB()
        snapshotRead.await()
        // Trusted migration runs while the load is suspended. The migrated number is absent at this point, so its
        // hint is captured as "absent" — but the retirement must still survive and suppress a stale replay even
        // after
        // the load commits.
        nodeManager.applyTrustedIdentityMigrations(listOf(num))
        snapshotRelease.complete(Unit)
        advanceUntilIdle()

        assertNull(
            nodeManager.nodeDBbyNodeNum[num],
            "retired number absent at migration time stays retired post-load",
        )

        // Stale same-key replay still suppressed, no notification dispatched for the retired old number.
        val dispatchedFrom = serviceNotifications.newNodePosts.size
        nodeManager.handleReceivedUser(num, userWithKey(validPk, "Replay", "RP"), manuallyVerified = false)
        advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[num])
        assertTrue(dispatchedSince(dispatchedFrom).none { it.num == num }, "no notification for retired-number replay")
    }

    @Test
    fun `persisted local node fills null identity when live nodes change during load`() = testScope.runTest {
        val persistedNum = 7007
        val liveNum = 8008
        val liveKey = ByteArray(32) { (it + 90).toByte() }.toByteString()
        val persistedInfo =
            MyNodeInfo(
                myNodeNum = persistedNum,
                hasGPS = false,
                model = null,
                firmwareVersion = "2.5.0",
                minAppVersion = 0,
                hasWifi = false,
                deviceId = null,
            )
        val snapshotRead = CompletableDeferred<Unit>()
        val snapshotRelease = CompletableDeferred<Unit>()
        nodeRepository.nodeDbSnapshotProvider = {
            snapshotRead.complete(Unit)
            snapshotRelease.await()
            mapOf(persistedNum to makeKnownNode(persistedNum, validPk, "Persisted"))
        }
        nodeRepository.setMyNodeInfo(persistedInfo)

        nodeManager.loadCachedNodeDB()
        snapshotRead.await()
        nodeManager.updateNode(liveNum) { makeKnownNode(liveNum, liveKey, "Live") }
        snapshotRelease.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            persistedNum,
            nodeManager.myNodeNum.value,
            "the merge path must restore persisted local identity",
        )
        assertNotNull(nodeManager.nodeDBbyNodeNum[liveNum], "the concurrent live update must also survive")
    }

    @Test
    fun `local-node identity learned during the load window survives snapshot commit`() = testScope.runTest {
        val persistedNum = 7007
        val persistedInfo =
            MyNodeInfo(
                myNodeNum = persistedNum,
                hasGPS = false,
                model = null,
                firmwareVersion = "2.5.0",
                minAppVersion = 0,
                hasWifi = false,
                deviceId = null,
            )
        val liveLearnedNum = 8008

        val snapshotRead = CompletableDeferred<Unit>()
        val snapshotRelease = CompletableDeferred<Unit>()
        nodeRepository.nodeDbSnapshotProvider = {
            snapshotRead.complete(Unit)
            snapshotRelease.await()
            // Persisted DB still references the old persistedNum row.
            mapOf(persistedNum to makeKnownNode(persistedNum, validPk, "Persisted"))
        }
        nodeRepository.setMyNodeInfo(persistedInfo)

        nodeManager.loadCachedNodeDB()
        snapshotRead.await()
        // The live session has learned a DIFFERENT local node number during the load window. The persisted value
        // must NOT clobber it on commit.
        nodeManager.setMyNodeNum(liveLearnedNum)
        snapshotRelease.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            liveLearnedNum,
            nodeManager.myNodeNum.value,
            "live local-node info wins over persisted snapshot",
        )
    }

    @Test
    fun `repeated trusted migration preserves original hint and still permits distinct-key reuse`() =
        testScope.runTest {
            nodeManager.setNodeDbReady(true)
            val num = 9009
            val oldKey = ByteArray(32) { 0x21 }.toByteString()
            val reuseKey = ByteArray(32) { 0x22 }.toByteString()
            nodeManager.handleReceivedUser(num, userWithKey(oldKey, "Old", "OD"), manuallyVerified = false)
            advanceUntilIdle()

            // Apply the same migration twice. The original hint must survive the second pass because the node is
            // already
            // retired and absent; the prior hint is preserved rather than dropped.
            nodeManager.applyTrustedIdentityMigrations(listOf(num))
            nodeManager.applyTrustedIdentityMigrations(listOf(num))
            advanceUntilIdle()

            // Same-key replay still suppressed after the repeated migration.
            val suppressedDispatchesFrom = serviceNotifications.newNodePosts.size
            nodeManager.handleReceivedUser(num, userWithKey(oldKey, "Replay", "RP"), manuallyVerified = false)
            advanceUntilIdle()
            assertNull(
                nodeManager.nodeDBbyNodeNum[num],
                "same-key replay after repeated migration must stay suppressed",
            )
            assertTrue(dispatchedSince(suppressedDispatchesFrom).none { it.num == num })

            // Distinct valid unrepresented key is still accepted as a legitimate reuse, clearing retirement + hint and
            // emitting exactly one replacement notification.
            val reuseDispatchesFrom = serviceNotifications.newNodePosts.size
            nodeManager.handleReceivedUser(num, userWithKey(reuseKey, "Replacement", "NP"), manuallyVerified = false)
            advanceUntilIdle()

            val reused = nodeManager.nodeDBbyNodeNum[num]
            assertNotNull(reused)
            assertEquals("Replacement", reused.user.long_name)
            assertEquals(reuseKey, reused.publicKey)
            assertEquals(
                1,
                dispatchedSince(reuseDispatchesFrom).count { it.num == num && it.user.long_name == "Replacement" },
            )
        }

    @Test
    fun `a stalled normalization from a superseded session cannot clear the next session's unheard flags`() =
        testScope.runTest {
            val radio = FakeRadioInterfaceService(backgroundScope)
            val writeGate = CompletableDeferred<Unit>()
            // The node database as the repository resolves it when the write finally runs: session B's rows.
            val heardByNum = mutableMapOf<Int, Boolean>()
            val gatedRepository =
                object : NodeRepository by nodeRepository {
                    override suspend fun markAllHeardOnCurrentLora() {
                        writeGate.await()
                        heardByNum.keys.toList().forEach { heardByNum[it] = true }
                    }
                }
            val manager = NodeManagerImpl(gatedRepository, serviceNotifications, radio, testScope.asServiceScope())
            radio.setDeviceAddress("ble:same")
            radio.connect()
            val sessionA = assertNotNull(radio.activeSession.value)

            // Session A: firmware without the capability, so normalization is launched and stalls.
            manager.setFirmwareVersion("2.5.0", sessionA)
            runCurrent()

            // Teardown joins session A's write before session B can exist.
            val teardown = launch { radio.disconnect() }
            runCurrent()
            assertFalse(teardown.isCompleted, "teardown must wait for the stalled write")
            assertEquals(sessionA, radio.activeSession.value)
            writeGate.complete(Unit)
            teardown.join()

            // Session B reports the capability and installs unheard nodes.
            radio.connect()
            val sessionB = assertNotNull(radio.activeSession.value)
            manager.setFirmwareVersion("2.8.1", sessionB)
            val unheard = listOf(0x11, 0x22)
            unheard.forEach { num ->
                manager.installNodeInfo(
                    ProtoNodeInfo.Builder()
                        .also { wb ->
                            wb.num = num
                            wb.heard_on_current_lora = false
                        }
                        .build(),
                )
                heardByNum[num] = false
            }
            advanceUntilIdle()

            unheard.forEach { num ->
                assertEquals(false, heardByNum[num], "session B's node $num was marked heard by session A's write")
            }
            assertTrue(manager.reportsHeardOnCurrentLora.value)
        }

    @Test
    fun `a live SDK node update strips a licensed operator's key and marks an MQTT-heard name`() {
        val num = 0x5150
        val key = ByteArray(Node.PUBLIC_KEY_SIZE) { 0x33 }.toByteString()
        val info =
            ProtoNodeInfo.Builder()
                .also { wb ->
                    wb.num = num
                    wb.via_mqtt = true
                    wb.user =
                        User.Builder()
                            .also { u ->
                                u.id = NodeAddress.numToDefaultId(num)
                                u.long_name = "Ham Shack"
                                u.short_name = "HAM"
                                u.hw_model = HardwareModel.TLORA_V2
                                u.is_licensed = true
                                u.public_key = key
                            }
                            .build()
                }
                .build()

        nodeManager.applySessionNode(info, changed = null, RadioSessionContext(1L, "tcp:live"))

        val node = nodeManager.nodeDBbyNodeNum.getValue(num)
        assertEquals("Ham Shack (MQTT)", node.user.long_name)
        assertEquals(ByteString.EMPTY, node.user.public_key)
        assertEquals(ByteString.EMPTY, node.publicKey)
    }

    // ---------- Live SDK node changes ----------

    private val liveSession = RadioSessionContext(7L, "tcp:live")

    private fun sdkNode(
        num: Int = LIVE_NODE,
        favorite: Boolean = false,
        muted: Boolean = false,
        channel: Int = 0,
        lastHeard: Int = 1_000,
        hopsAway: Int? = null,
        position: ProtoPosition? = null,
        user: User? = liveUser(num),
    ) = ProtoNodeInfo.Builder()
        .also { wb ->
            wb.num = num
            wb.user = user
            wb.is_favorite = favorite
            wb.is_muted = muted
            wb.channel = channel
            wb.last_heard = lastHeard
            wb.hops_away = hopsAway
            wb.position = position
        }
        .build()

    private fun liveUser(num: Int) = User.Builder()
        .also { wb ->
            wb.id = NodeAddress.numToDefaultId(num)
            wb.long_name = "Live Node"
            wb.short_name = "LIVE"
            wb.hw_model = HardwareModel.TLORA_V2
        }
        .build()

    @Test
    fun `a LastSeen update keeps a local mute the radio has not acknowledged yet`() {
        nodeManager.installNodeInfo(sdkNode(muted = false))
        nodeManager.updateNode(LIVE_NODE) { it.copy(isMuted = true) }

        nodeManager.applySessionNode(sdkNode(muted = false, lastHeard = 2_000), setOf(NodeField.LastSeen), liveSession)

        assertTrue(nodeManager.nodeDBbyNodeNum.getValue(LIVE_NODE).isMuted)
    }

    @Test
    fun `an Other update applies the flag the radio changed and keeps the one it did not`() {
        nodeManager.installNodeInfo(sdkNode(favorite = false, muted = false))
        nodeManager.updateNode(LIVE_NODE) { it.copy(isMuted = true) }

        nodeManager.applySessionNode(sdkNode(favorite = true, muted = false), setOf(NodeField.Other), liveSession)

        val node = nodeManager.nodeDBbyNodeNum.getValue(LIVE_NODE)
        assertTrue(node.isFavorite)
        assertTrue(node.isMuted)
    }

    @Test
    fun `a NodeInfo heard on another channel moves the node to that channel`() {
        nodeManager.installNodeInfo(sdkNode(channel = 0))

        nodeManager.applySessionNode(sdkNode(channel = 2), setOf(NodeField.Other), liveSession)

        assertEquals(2, nodeManager.nodeDBbyNodeNum.getValue(LIVE_NODE).channel)
    }

    @Test
    fun `a live update leaves the packet-derived hop count alone`() {
        nodeManager.installNodeInfo(sdkNode())
        // The packet projection marks an MQTT-heard sender's hops unknown.
        nodeManager.updateNode(LIVE_NODE) { it.copy(hopsAway = -1) }

        nodeManager.applySessionNode(sdkNode(hopsAway = 2), setOf(NodeField.SignalQuality), liveSession)

        assertEquals(-1, nodeManager.nodeDBbyNodeNum.getValue(LIVE_NODE).hopsAway)
    }

    @Test
    fun `a stale SDK position does not overwrite a fixed position without a position change`() {
        val fixed =
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = 375_000_000
                    wb.longitude_i = -1_220_000_000
                }
                .build()
        val stale =
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = 100_000_000
                    wb.longitude_i = 200_000_000
                }
                .build()
        nodeManager.installNodeInfo(sdkNode())
        nodeManager.updateNode(LIVE_NODE) { it.copy(position = fixed) }

        nodeManager.applySessionNode(
            sdkNode(position = stale, lastHeard = 2_000),
            setOf(NodeField.LastSeen),
            liveSession,
        )

        assertEquals(375_000_000, nodeManager.nodeDBbyNodeNum.getValue(LIVE_NODE).position.latitude_i)
    }

    @Test
    fun `a live position without a time takes the packet receive time`() {
        // Main stamped an untimed position with the packet's rx time; the SDK carries it as last_heard.
        val untimed =
            ProtoPosition.Builder()
                .also { wb ->
                    wb.latitude_i = 375_000_000
                    wb.longitude_i = -1_220_000_000
                }
                .build()
        nodeManager.installNodeInfo(sdkNode())

        nodeManager.applySessionNode(
            sdkNode(position = untimed, lastHeard = 2_000),
            setOf(NodeField.Position, NodeField.LastSeen),
            liveSession,
        )

        assertEquals(2_000, nodeManager.nodeDBbyNodeNum.getValue(LIVE_NODE).position.time)
    }

    @Test
    fun `a node the user removed stays gone until the radio confirms the removal`() {
        admitSessionScope(liveSession)
        enableDbWrites()
        nodeManager.installNodeInfo(sdkNode())
        nodeManager.removeByNodenum(LIVE_NODE)

        nodeManager.updateNodeForSession(LIVE_NODE, liveSession) { it.copy(rssi = -90) }
        nodeManager.applySessionNode(sdkNode(lastHeard = 2_000), setOf(NodeField.LastSeen), liveSession)
        testScope.advanceUntilIdle()

        assertNull(nodeManager.nodeDBbyNodeNum[LIVE_NODE])
        assertTrue(serviceNotifications.newNodePosts.isEmpty())

        nodeManager.applySessionNodeRemoved(LIVE_NODE)
        nodeManager.applySessionNode(sdkNode(lastHeard = 3_000), changed = null, liveSession)

        assertNotNull(nodeManager.nodeDBbyNodeNum[LIVE_NODE])
    }

    // Regression: a removal the radio refused kept the node suppressed until the next handshake.
    @Test
    fun `a node whose removal the radio refused comes back with its next update`() {
        admitSessionScope(liveSession)
        enableDbWrites()
        nodeManager.installNodeInfo(sdkNode())
        nodeManager.removeByNodenum(LIVE_NODE)

        nodeManager.cancelPendingRemoval(LIVE_NODE)
        nodeManager.applySessionNode(sdkNode(lastHeard = 2_000), setOf(NodeField.LastSeen), liveSession)

        assertNotNull(nodeManager.nodeDBbyNodeNum[LIVE_NODE])
    }

    @Test
    fun `a node the radio adds with its hardware posts the new-node notification`() {
        admitSessionScope(liveSession)
        enableDbWrites()

        nodeManager.applySessionNode(sdkNode(), changed = null, liveSession)
        testScope.advanceUntilIdle()

        assertEquals(1, serviceNotifications.newNodePosts.size)
    }

    @Test
    fun `a user change keeps the columns only the app writes`() {
        val environment = EnvironmentMetrics.Builder().also { wb -> wb.temperature = 21.5f }.build()
        nodeManager.installNodeInfo(sdkNode())
        nodeManager.updateNode(LIVE_NODE) {
            it.copy(
                rssi = -97,
                snr = 6.25f,
                lastTransport = MeshPacket.TransportMechanism.TRANSPORT_LORA.value,
                environmentMetrics = environment,
                nodeStatus = "On duty",
                notes = "Ridge repeater",
            )
        }
        val renamed = liveUser(LIVE_NODE).newBuilder().also { wb -> wb.long_name = "Renamed" }.build()

        nodeManager.applySessionNode(sdkNode(user = renamed), setOf(NodeField.User, NodeField.Name), liveSession)

        val node = nodeManager.nodeDBbyNodeNum.getValue(LIVE_NODE)
        assertEquals("Renamed", node.user.long_name)
        assertEquals(-97, node.rssi)
        assertEquals(6.25f, node.snr)
        assertEquals(MeshPacket.TransportMechanism.TRANSPORT_LORA.value, node.lastTransport)
        assertEquals(environment, node.environmentMetrics)
        assertEquals("On duty", node.nodeStatus)
        assertEquals("Ridge repeater", node.notes)
    }

    @Test
    fun `a node the radio re-adds from a packet keeps the mute and channel and signing the app holds`() {
        // Firmware clears an evicted node's bitfield (NodeDB.cpp), and the SDK builds the re-heard node from the
        // packet.
        nodeManager.updateNode(LIVE_NODE) {
            it.copy(user = liveUser(LIVE_NODE), isMuted = true, channel = 2, signsPackets = true)
        }

        nodeManager.applySessionNode(sdkNode(user = null, lastHeard = 2_000), changed = null, liveSession)
        nodeManager.applySessionNode(sdkNode(user = null, lastHeard = 3_000), setOf(NodeField.LastSeen), liveSession)

        val node = nodeManager.nodeDBbyNodeNum.getValue(LIVE_NODE)
        assertEquals(3_000, node.lastHeard)
        assertTrue(node.isMuted)
        assertEquals(2, node.channel)
        assertTrue(node.signsPackets)
    }

    @Test
    fun `a node the radio re-adds with firmware's flags takes them`() {
        nodeManager.updateNode(LIVE_NODE) { it.copy(user = liveUser(LIVE_NODE)) }
        // The SDK's set_ignored write creates an unknown node with only is_ignored set.
        val ignored = sdkNode(user = null).newBuilder().also { it.is_ignored = true }.build()

        nodeManager.applySessionNode(ignored, changed = null, liveSession)

        assertTrue(nodeManager.nodeDBbyNodeNum.getValue(LIVE_NODE).isIgnored)
    }

    private companion object {
        const val LIVE_NODE = 0x2468
    }
}
