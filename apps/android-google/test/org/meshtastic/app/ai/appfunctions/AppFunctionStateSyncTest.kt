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

import androidx.appfunctions.AppFunctionManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.meshtastic.app.ai.appfunctions.AppFunctionStateSync.Companion.pendingWrites
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.testing.prefs.FakeAppFunctionsPrefs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppFunctionStateSyncTest {

    private val desired =
        listOf(AppFunctionStateSync.SEND_MESSAGE_ID to true, AppFunctionStateSync.GET_NODE_LIST_ID to false)

    private fun createSync(manager: AppFunctionManagerClient): AppFunctionStateSync {
        val dispatcher = StandardTestDispatcher()
        return AppFunctionStateSync(
            manager = manager,
            prefs = FakeAppFunctionsPrefs(),
            dispatchers = CoroutineDispatchers(dispatcher, dispatcher, dispatcher),
        )
    }

    @Test
    fun `unreadable system state writes every toggle`() {
        assertEquals(desired, pendingWrites(desired, actual = null))
    }

    @Test
    fun `matching system state writes nothing`() {
        val actual = mapOf(AppFunctionStateSync.SEND_MESSAGE_ID to true, AppFunctionStateSync.GET_NODE_LIST_ID to false)

        assertEquals(emptyList(), pendingWrites(desired, actual))
    }

    @Test
    fun `only drifted toggles are written`() {
        val actual = mapOf(AppFunctionStateSync.SEND_MESSAGE_ID to true, AppFunctionStateSync.GET_NODE_LIST_ID to true)

        assertEquals(listOf(AppFunctionStateSync.GET_NODE_LIST_ID to false), pendingWrites(desired, actual))
    }

    /** A function the system has not indexed yet is absent from the read-back, so it must still be written. */
    @Test
    fun `unindexed toggles are written`() {
        val actual = mapOf(AppFunctionStateSync.SEND_MESSAGE_ID to true)

        assertEquals(listOf(AppFunctionStateSync.GET_NODE_LIST_ID to false), pendingWrites(desired, actual))
    }

    @Test
    fun `syncStates skips reads and writes when manager is unavailable`() = runTest {
        val manager = FakeAppFunctionManagerClient(isAvailable = false)
        val sync = createSync(manager)

        sync.syncStates(desired)

        assertEquals(0, manager.readCount)
        assertTrue(manager.writes.isEmpty())
    }

    @Test
    fun `syncStates writes nothing when read-back matches`() = runTest {
        val manager =
            FakeAppFunctionManagerClient(
                initialStates =
                mapOf(AppFunctionStateSync.SEND_MESSAGE_ID to true, AppFunctionStateSync.GET_NODE_LIST_ID to false),
            )
        val sync = createSync(manager)

        sync.syncStates(desired)

        assertEquals(1, manager.readCount)
        assertTrue(manager.writes.isEmpty())
    }

    @Test
    fun `syncStates writes only drifted ids with platform state constants and stops once converged`() = runTest {
        val toggles =
            listOf(
                AppFunctionStateSync.SEND_MESSAGE_ID to true,
                AppFunctionStateSync.GET_NODE_LIST_ID to false,
                AppFunctionStateSync.GET_MESH_STATUS_ID to true,
            )
        val manager =
            FakeAppFunctionManagerClient(
                initialStates =
                mapOf(
                    AppFunctionStateSync.SEND_MESSAGE_ID to true,
                    AppFunctionStateSync.GET_NODE_LIST_ID to true,
                    AppFunctionStateSync.GET_MESH_STATUS_ID to false,
                ),
            )
        val sync = createSync(manager)

        sync.syncStates(toggles)

        assertEquals(
            listOf(
                AppFunctionStateSync.GET_NODE_LIST_ID to AppFunctionManager.APP_FUNCTION_STATE_DISABLED,
                AppFunctionStateSync.GET_MESH_STATUS_ID to AppFunctionManager.APP_FUNCTION_STATE_ENABLED,
            ),
            manager.writes,
        )
        assertEquals(2, manager.readCount)
    }

    @Test
    fun `syncStates writes every id when read-back is unavailable`() = runTest {
        val manager = FakeAppFunctionManagerClient(readUnavailable = true)
        val sync = createSync(manager)

        sync.syncStates(desired)

        val expectedPass =
            listOf(
                AppFunctionStateSync.SEND_MESSAGE_ID to AppFunctionManager.APP_FUNCTION_STATE_ENABLED,
                AppFunctionStateSync.GET_NODE_LIST_ID to AppFunctionManager.APP_FUNCTION_STATE_DISABLED,
            )
        assertEquals(expectedPass + expectedPass + expectedPass, manager.writes)
        assertEquals(3, manager.readCount)
    }

    @Test
    fun `syncStates retries unindexed function and stops once state converges`() = runTest {
        val manager =
            FakeAppFunctionManagerClient(
                initialStates = mapOf(AppFunctionStateSync.SEND_MESSAGE_ID to true),
                failWriteAttemptsRemaining = mutableMapOf(AppFunctionStateSync.GET_NODE_LIST_ID to 1),
            )
        val sync = createSync(manager)

        sync.syncStates(desired)

        assertEquals(
            listOf(
                AppFunctionStateSync.GET_NODE_LIST_ID to AppFunctionManager.APP_FUNCTION_STATE_DISABLED,
                AppFunctionStateSync.GET_NODE_LIST_ID to AppFunctionManager.APP_FUNCTION_STATE_DISABLED,
            ),
            manager.writes,
        )
        assertEquals(3, manager.readCount)
        assertEquals(false, manager.currentStates[AppFunctionStateSync.GET_NODE_LIST_ID])
    }

    @Test
    fun `syncStates caps retries when writes keep failing`() = runTest {
        val manager =
            FakeAppFunctionManagerClient(
                initialStates = mapOf(AppFunctionStateSync.SEND_MESSAGE_ID to true),
                failWriteAttemptsRemaining = mutableMapOf(AppFunctionStateSync.GET_NODE_LIST_ID to 5),
            )
        val sync = createSync(manager)

        sync.syncStates(desired)

        assertEquals(3, manager.readCount)
        assertEquals(3, manager.writes.size)
        assertEquals(null, manager.currentStates[AppFunctionStateSync.GET_NODE_LIST_ID])
    }

    @Test
    fun `toggle ids match the generated function ids`() {
        assertEquals(MeshtasticAppFunctionService.FUNCTION_ID_SEND_MESSAGE, AppFunctionStateSync.SEND_MESSAGE_ID)
        assertEquals(MeshtasticAppFunctionService.FUNCTION_ID_GET_MESH_STATUS, AppFunctionStateSync.GET_MESH_STATUS_ID)
        assertEquals(MeshtasticAppFunctionService.FUNCTION_ID_GET_NODE_LIST, AppFunctionStateSync.GET_NODE_LIST_ID)
        assertEquals(
            MeshtasticAppFunctionService.FUNCTION_ID_GET_CHANNEL_INFO,
            AppFunctionStateSync.GET_CHANNEL_INFO_ID,
        )
        assertEquals(
            MeshtasticAppFunctionService.FUNCTION_ID_GET_DEVICE_STATUS,
            AppFunctionStateSync.GET_DEVICE_STATUS_ID,
        )
        assertEquals(
            MeshtasticAppFunctionService.FUNCTION_ID_GET_NODE_DETAILS,
            AppFunctionStateSync.GET_NODE_DETAILS_ID,
        )
        assertEquals(
            MeshtasticAppFunctionService.FUNCTION_ID_GET_MESH_METRICS,
            AppFunctionStateSync.GET_MESH_METRICS_ID,
        )
        assertEquals(
            MeshtasticAppFunctionService.FUNCTION_ID_GET_RECENT_MESSAGES,
            AppFunctionStateSync.GET_RECENT_MESSAGES_ID,
        )
        assertEquals(
            MeshtasticAppFunctionService.FUNCTION_ID_GET_UNREAD_SUMMARY,
            AppFunctionStateSync.GET_UNREAD_SUMMARY_ID,
        )
    }

    private class FakeAppFunctionManagerClient(
        override val isAvailable: Boolean = true,
        initialStates: Map<String, Boolean> = emptyMap(),
        private val readUnavailable: Boolean = false,
        private val failWriteAttemptsRemaining: MutableMap<String, Int> = mutableMapOf(),
    ) : AppFunctionManagerClient {
        val currentStates: MutableMap<String, Boolean> = initialStates.toMutableMap()
        val writes: MutableList<Pair<String, Int>> = mutableListOf()
        var readCount: Int = 0
            private set

        override suspend fun getAppFunctionStates(functionIds: List<String>): Map<String, Boolean>? {
            readCount++
            if (readUnavailable) return null
            return currentStates.filterKeys { it in functionIds }
        }

        override suspend fun setAppFunctionEnabled(functionId: String, state: Int) {
            writes += functionId to state
            val remaining = failWriteAttemptsRemaining[functionId] ?: 0
            if (remaining > 0) {
                failWriteAttemptsRemaining[functionId] = remaining - 1
                throw IllegalArgumentException("Function $functionId not indexed yet")
            }
            currentStates[functionId] = state == AppFunctionManager.APP_FUNCTION_STATE_ENABLED
        }
    }
}
