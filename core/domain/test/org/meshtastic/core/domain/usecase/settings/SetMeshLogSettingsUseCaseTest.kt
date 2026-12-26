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
package org.meshtastic.core.domain.usecase.settings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.repository.MeshLogPrefs
import org.meshtastic.core.repository.MeshLogRetention
import org.meshtastic.core.testing.packet.FakeMeshLogRepository
import org.meshtastic.core.testing.platform.FakeApplicationCoroutineScope
import org.meshtastic.core.testing.prefs.FakeMeshLogPrefs
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class SetMeshLogSettingsUseCaseTest {

    private lateinit var meshLogRepository: FakeMeshLogRepository
    private lateinit var meshLogPrefs: FakeMeshLogPrefs
    private lateinit var useCase: SetMeshLogSettingsUseCase

    @BeforeTest
    fun setUp() {
        meshLogRepository = FakeMeshLogRepository()
        meshLogPrefs = FakeMeshLogPrefs()
        useCase =
            SetMeshLogSettingsUseCase(
                meshLogRepository,
                meshLogPrefs,
                FakeApplicationCoroutineScope(UnconfinedTestDispatcher()),
            )
    }

    @Test
    fun `setRetentionDays prune keeps running after the caller is cancelled`() = runTest {
        val now = nowMillis
        meshLogRepository.setLogs(
            listOf(MeshLog("recent", "TEXT", now, ""), MeshLog("stale", "TEXT", now - 8.days.inWholeMilliseconds, "")),
        )
        val pruneStarted = CompletableDeferred<Unit>()
        val releasePrune = CompletableDeferred<Unit>()
        meshLogRepository.beforeDeleteLogsOlderThan = {
            pruneStarted.complete(Unit)
            releasePrune.await()
        }
        val appScopedUseCase =
            SetMeshLogSettingsUseCase(
                meshLogRepository,
                meshLogPrefs,
                FakeApplicationCoroutineScope(StandardTestDispatcher(testScheduler)),
            )
        val caller = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))

        caller.launch { appScopedUseCase.setRetentionDays(7) }
        runCurrent()
        assertTrue(pruneStarted.isCompleted, "the prune must be in flight when the caller goes away")
        caller.cancel()
        releasePrune.complete(Unit)
        runCurrent()

        assertEquals(listOf("recent"), meshLogRepository.currentLogs.map { it.uuid })
    }

    @Test
    fun `setRetentionDays clamps value and deletes old logs`() = runTest {
        useCase.setRetentionDays(500) // Max is 365
        assertEquals(365, meshLogPrefs.retentionDays.value)
        assertEquals(365, meshLogRepository.lastDeletedOlderThan)
    }

    @Test
    fun `setRetentionDays one hour keeps the last hour instead of every log`() = runTest {
        val now = nowMillis
        meshLogRepository.setLogs(
            listOf(
                MeshLog("recent", "TEXT", now - 30.minutes.inWholeMilliseconds, ""),
                MeshLog("stale", "TEXT", now - 2.hours.inWholeMilliseconds, ""),
            ),
        )

        useCase.setRetentionDays(MeshLogRetention.ONE_HOUR)

        assertEquals(MeshLogRetention.ONE_HOUR, meshLogPrefs.retentionDays.value)
        assertEquals(listOf("recent"), meshLogRepository.currentLogs.map { it.uuid })
    }

    @Test
    fun `setRetentionDays never keeps every log`() = runTest {
        val now = nowMillis
        meshLogRepository.setLogs(
            listOf(
                MeshLog("ancient", "TEXT", now - 400.days.inWholeMilliseconds, ""),
                MeshLog("recent", "TEXT", now, ""),
            ),
        )

        useCase.setRetentionDays(MeshLogRetention.KEEP_FOREVER)

        assertEquals(MeshLogRetention.KEEP_FOREVER, meshLogPrefs.retentionDays.value)
        assertEquals(listOf("ancient", "recent"), meshLogRepository.currentLogs.map { it.uuid })
    }

    @Test
    fun `setLoggingEnabled true trims to the one hour sentinel`() = runTest {
        val now = nowMillis
        meshLogPrefs.setRetentionDays(MeshLogRetention.ONE_HOUR)
        meshLogRepository.setLogs(
            listOf(
                MeshLog("recent", "TEXT", now - 30.minutes.inWholeMilliseconds, ""),
                MeshLog("stale", "TEXT", now - 2.hours.inWholeMilliseconds, ""),
            ),
        )

        useCase.setLoggingEnabled(true)

        assertEquals(listOf("recent"), meshLogRepository.currentLogs.map { it.uuid })
    }

    @Test
    fun `setLoggingEnabled false deletes all logs`() = runTest {
        useCase.setLoggingEnabled(false)
        assertEquals(false, meshLogPrefs.loggingEnabled.value)
        assertEquals(true, meshLogRepository.deleteAllCalled)
    }

    @Test
    fun `a packet logged before the preference reads disabled is cleared too`() = runTest {
        val storedEnabled = MutableStateFlow(true)
        val slowPrefs =
            object : MeshLogPrefs by meshLogPrefs {
                override val loggingEnabled = storedEnabled

                override fun setLoggingEnabled(enabled: Boolean) = Unit
            }
        val slowPrefsUseCase =
            SetMeshLogSettingsUseCase(
                meshLogRepository,
                slowPrefs,
                FakeApplicationCoroutineScope(StandardTestDispatcher(testScheduler)),
            )

        slowPrefsUseCase.setLoggingEnabled(false)
        runCurrent()
        meshLogRepository.insert(MeshLog("late", "Packet", nowMillis, ""))
        storedEnabled.value = false
        runCurrent()

        assertEquals(emptyList(), meshLogRepository.currentLogs.map { it.uuid })
    }

    @Test
    fun `setLoggingEnabled true deletes logs older than retention`() = runTest {
        meshLogPrefs.setRetentionDays(15)
        useCase.setLoggingEnabled(true)
        assertEquals(true, meshLogPrefs.loggingEnabled.value)
        assertEquals(15, meshLogRepository.lastDeletedOlderThan)
    }
}
