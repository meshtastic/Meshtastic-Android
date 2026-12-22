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

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.model.SignalSample
import org.meshtastic.core.model.SignalSurveySession
import org.meshtastic.core.repository.SignalSurveyBlocker
import org.meshtastic.core.repository.SignalSurveyRepository
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.support.TestDataFactory
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundLocationUseTest {
    private val nodes = FakeNodeRepository()
    private val prefs = FakeUiPrefs().apply { setShouldProvideNodeLocation(NODE, false) }
    private val survey = FakeSurvey()

    @Test
    fun followsTheSharingSwitchOfTheConnectedNode() = runTest(UnconfinedTestDispatcher()) {
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch { BackgroundLocationUse(nodes, prefs, survey).active.collect(seen::add) }

        nodes.setMyNodeInfo(nodeInfo())
        prefs.setShouldProvideNodeLocation(NODE, true)
        prefs.setShouldProvideNodeLocation(NODE, false)

        assertEquals(listOf(false, true, false), seen)
    }

    @Test
    fun staysOnForASurveyWithSharingOff() = runTest(UnconfinedTestDispatcher()) {
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch { BackgroundLocationUse(nodes, prefs, survey).active.collect(seen::add) }

        survey.recording.value = true
        nodes.setMyNodeInfo(nodeInfo())

        assertEquals(listOf(false, true), seen)
    }

    @Test
    fun aReloadingNodeDatabaseDoesNotTurnSharingOff() = runTest(UnconfinedTestDispatcher()) {
        val seen = mutableListOf<Boolean>()
        prefs.setShouldProvideNodeLocation(NODE, true)
        nodes.setMyNodeInfo(nodeInfo())
        backgroundScope.launch { BackgroundLocationUse(nodes, prefs, survey).active.collect(seen::add) }

        nodes.setMyNodeInfo(null)

        assertEquals(true, seen.last())
    }

    private fun nodeInfo() = TestDataFactory.createMyNodeInfo(myNodeNum = NODE)

    private class FakeSurvey : SignalSurveyRepository {
        override val recording = MutableStateFlow(false)
        override val activeSessionId = MutableStateFlow<Long?>(null)
        override val blocker = MutableStateFlow<SignalSurveyBlocker?>(null)
        override val sessions: Flow<List<SignalSurveySession>> = emptyFlow()

        override fun start() = Unit

        override fun stop() = Unit

        override fun samples(sessionId: Long): Flow<List<SignalSample>> = emptyFlow()

        override suspend fun samplesOnce(sessionId: Long): List<SignalSample> = emptyList()

        override suspend fun delete(sessionId: Long) = Unit
    }

    private companion object {
        const val NODE = 42
    }
}
