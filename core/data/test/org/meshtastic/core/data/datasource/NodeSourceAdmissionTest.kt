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
package org.meshtastic.core.data.datasource

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.entity.NodeEntity
import org.meshtastic.core.database.getInMemoryDatabaseBuilder
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.testing.database.FakeDatabaseProvider
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NodeSourceAdmissionTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val dispatchers = CoroutineDispatchers(main = dispatcher, io = dispatcher, default = dispatcher)

    @Test
    fun `source-bound node lookup and favorite write refuse a replaced database`() = runTest(dispatcher) {
        val provider = FakeDatabaseProvider()
        val dbA = provider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        val sourceA = dbA.source
        try {
            seed(dbA, label = "A")
            seed(dbB, label = "B")
            val read = SwitchingNodeInfoReadDataSource(provider)
            val write = SwitchingNodeInfoWriteDataSource(provider, dispatchers)

            val contactA = assertNotNull(read.getNodeForSource(CONTACT, sourceA))
            assertEquals(CONTACT, contactA.node.user.id)
            assertEquals("Contact A", contactA.node.user.long_name)
            assertFalse(write.setFavoriteForSource(DEST_NUM + 1, true, sourceA))
            assertTrue(write.setFavoriteForSource(DEST_NUM, true, sourceA))
            val storedA = storedNode(dbA)
            assertTrue(storedA.node.isFavorite)
            assertTrue(storedA.node.isMuted)
            assertEquals(111, storedA.node.lastHeard)
            assertEquals(71, storedA.node.deviceTelemetry.device_metrics?.battery_level)
            assertEquals("Notes A", storedA.node.notes)
            assertFalse(storedNode(dbB).node.isFavorite)

            provider.switchTo(dbB)

            assertNull(read.getNodeForSource(CONTACT, sourceA))
            val contactB = assertNotNull(read.getNodeForSource(CONTACT, dbB.source))
            assertEquals(CONTACT, contactB.node.user.id)
            assertEquals("Contact B", contactB.node.user.long_name)
            assertFalse(write.setFavoriteForSource(DEST_NUM, true, sourceA))
            assertTrue(storedNode(dbA).node.isFavorite)
            val storedB = storedNode(dbB)
            assertFalse(storedB.node.isFavorite)
            assertTrue(storedB.node.isMuted)
            assertEquals(222, storedB.node.lastHeard)
            assertEquals(72, storedB.node.deviceTelemetry.device_metrics?.battery_level)
            assertEquals("Notes B", storedB.node.notes)
        } finally {
            dbA.close()
            dbB.close()
        }
    }

    @Test
    fun `source-bound node lookup returns the source contact only while it owns the database`() = runTest(dispatcher) {
        val provider = FakeDatabaseProvider()
        val dbA = provider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        val sourceA = dbA.source
        try {
            seed(dbA, label = "A")
            seed(dbB, label = "B")
            val read = SwitchingNodeInfoReadDataSource(provider)

            val contactA = assertNotNull(read.getNodeForSource(CONTACT, sourceA))
            assertEquals(CONTACT, contactA.node.user.id)
            assertEquals("Contact A", contactA.node.user.long_name)
            provider.switchTo(dbB)
            assertNull(read.getNodeForSource(CONTACT, sourceA))
            val contactB = assertNotNull(read.getNodeForSource(CONTACT, dbB.source))
            assertEquals(CONTACT, contactB.node.user.id)
            assertEquals("Contact B", contactB.node.user.long_name)
        } finally {
            dbA.close()
            dbB.close()
        }
    }

    private suspend fun seed(database: MeshtasticDatabase, label: String) {
        database
            .nodeInfoDao()
            .upsert(
                NodeEntity(
                    num = DEST_NUM,
                    user =
                    User.Builder()
                        .also { wb ->
                            wb.id = CONTACT
                            wb.long_name = "Contact $label"
                            wb.short_name = "C$label"
                        }
                        .build(),
                    lastHeard = if (label == "A") 111 else 222,
                    isMuted = true,
                    deviceTelemetry =
                    Telemetry.Builder()
                        .also { wb ->
                            wb.device_metrics =
                                DeviceMetrics.Builder()
                                    .also { metrics -> metrics.battery_level = if (label == "A") 71 else 72 }
                                    .build()
                        }
                        .build(),
                    notes = "Notes $label",
                ),
            )
    }

    private suspend fun storedNode(db: MeshtasticDatabase) = assertNotNull(db.nodeInfoDao().getNodeByNum(DEST_NUM))

    private companion object {
        const val DEST_NUM = 12345
        const val CONTACT = "!dest"
    }
}
