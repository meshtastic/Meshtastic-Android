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
package org.meshtastic.core.data.repository

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.common.util.Exceptions
import org.meshtastic.core.data.datasource.FakeNodeInfoReadDataSource
import org.meshtastic.core.data.datasource.FakeNodeInfoWriteDataSource
import org.meshtastic.core.data.datasource.NodeInfoReadDataSource
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.NodeEntity
import org.meshtastic.core.database.entity.NodeWithRelations
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.testing.node.FakeLocalStatsDataSource
import org.meshtastic.proto.User
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

abstract class CommonNodeRepositoryTest {

    protected lateinit var lifecycleOwner: LifecycleOwner
    protected lateinit var readDataSource: FakeNodeInfoReadDataSource
    protected lateinit var writeDataSource: FakeNodeInfoWriteDataSource
    protected lateinit var localStatsDataSource: FakeLocalStatsDataSource
    private val testDispatcher = UnconfinedTestDispatcher()
    private val dispatchers = CoroutineDispatchers(main = testDispatcher, io = testDispatcher, default = testDispatcher)

    protected lateinit var repository: NodeRepositoryImpl

    @BeforeTest
    fun setupRepo() {
        Dispatchers.setMain(testDispatcher)
        lifecycleOwner =
            object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this)
            }
        (lifecycleOwner.lifecycle as LifecycleRegistry).handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        readDataSource = FakeNodeInfoReadDataSource()
        writeDataSource = FakeNodeInfoWriteDataSource()
        localStatsDataSource = FakeLocalStatsDataSource()

        repository =
            NodeRepositoryImpl(
                lifecycleOwner.lifecycle,
                readDataSource,
                writeDataSource,
                dispatchers,
                localStatsDataSource,
            )
    }

    @AfterTest
    fun tearDown() {
        // Essential to stop background jobs in NodeRepositoryImpl
        (lifecycleOwner.lifecycle as LifecycleRegistry).handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        Dispatchers.resetMain()
    }

    private fun createMyNodeEntity(nodeNum: Int) = MyNodeEntity(
        myNodeNum = nodeNum,
        model = "model",
        firmwareVersion = "1.0",
        minAppVersion = 0,
        hasWifi = false,
    )

    @Test
    fun `effectiveLogNodeId maps local node number to NODE_NUM_LOCAL`() = runTest(testDispatcher) {
        val myNodeNum = 12345
        readDataSource.myNodeInfo.value = createMyNodeEntity(myNodeNum)

        val result = repository.effectiveLogNodeId(myNodeNum).filter { it == MeshLog.NODE_NUM_LOCAL }.first()

        assertEquals(MeshLog.NODE_NUM_LOCAL, result)
    }

    @Test
    fun `effectiveLogNodeId preserves remote node numbers`() = runTest(testDispatcher) {
        val myNodeNum = 12345
        val remoteNodeNum = 67890
        readDataSource.myNodeInfo.value = createMyNodeEntity(myNodeNum)

        val result = repository.effectiveLogNodeId(remoteNodeNum).first()

        assertEquals(remoteNodeNum, result)
    }

    private fun nodeTable(vararg names: Pair<Int, String>) = names.associate { (num, name) ->
        num to NodeWithRelations(NodeEntity(num, User.Builder().also { it.long_name = name }.build()), null)
    }

    @Test
    fun `readers of the whole node list do not each query the database`() = runTest(testDispatcher) {
        readDataSource.nodeDb.value = nodeTable(2 to "Ours", 7 to "Ridge", 5 to "Valley")

        assertEquals(listOf(2, 7, 5), repository.getNodes().first().map { it.num })
        assertEquals(listOf(7), repository.getNodes(filter = "ridge").first().map { it.num })
        assertEquals(0, readDataSource.getNodesQueries)
    }

    @Test
    fun `the whole node list waits for the first load and follows a change of order alone`() = runTest(testDispatcher) {
        val table = MutableSharedFlow<Map<Int, NodeWithRelations>>()
        val source =
            object : NodeInfoReadDataSource by readDataSource {
                override fun nodeDBbyNumFlow(): Flow<Map<Int, NodeWithRelations>> = table
            }
        val repository =
            NodeRepositoryImpl(lifecycleOwner.lifecycle, source, writeDataSource, dispatchers, localStatsDataSource)
        val seen = mutableListOf<List<Int>>()
        backgroundScope.launch { repository.getNodes().collect { nodes -> seen += nodes.map { it.num } } }

        table.emit(nodeTable(1 to "One", 2 to "Two"))
        table.emit(nodeTable(2 to "Two", 1 to "One"))

        assertEquals(listOf(listOf(1, 2), listOf(2, 1)), seen)
    }

    @Test
    fun `a failing startup name backfill is reported instead of escaping the process scope`() =
        runTest(testDispatcher) {
            val failure = IllegalStateException("withDb callback did not finish")
            val reported = mutableListOf<Throwable>()
            val previousReporter = Exceptions.reporter
            Exceptions.reporter = { throwable, _, _ -> reported += throwable }
            try {
                val failingWriteDataSource = FakeNodeInfoWriteDataSource().apply { backfillFailure = failure }

                NodeRepositoryImpl(
                    lifecycleOwner.lifecycle,
                    readDataSource,
                    failingWriteDataSource,
                    dispatchers,
                    localStatsDataSource,
                )

                // Coroutine stack-trace recovery may report a copy, so compare what was reported, not identity.
                assertEquals(listOf(failure.message), reported.map { it.message })
            } finally {
                Exceptions.reporter = previousReporter
            }
        }
}
