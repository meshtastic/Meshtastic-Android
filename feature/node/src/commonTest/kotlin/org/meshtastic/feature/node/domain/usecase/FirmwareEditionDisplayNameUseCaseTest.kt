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
package org.meshtastic.feature.node.domain.usecase

import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.model.EventFirmwareEdition
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.testing.FakeDeviceHardwareRepository
import org.meshtastic.core.testing.FakeFirmwareReleaseRepository
import org.meshtastic.core.testing.FakeLocaleUnitsProvider
import org.meshtastic.core.testing.FakeMeshLogRepository
import org.meshtastic.core.testing.FakeNodeRepository
import org.meshtastic.core.testing.FakeRadioConfigRepository
import org.meshtastic.feature.node.detail.NodeRequestActions
import org.meshtastic.proto.FirmwareEdition
import org.meshtastic.proto.MyNodeInfo
import kotlin.test.Test
import kotlin.test.assertEquals

/** The firmware edition row shows the event display name, and the enum name when no event metadata is known. */
@OptIn(ExperimentalCoroutinesApi::class)
class FirmwareEditionDisplayNameUseCaseTest {

    private val nodeRequestActions =
        mock<NodeRequestActions>(MockMode.autofill).also {
            every { it.lastTracerouteTime } returns MutableStateFlow(null)
            every { it.lastRequestNeighborTimes } returns MutableStateFlow(emptyMap())
        }

    private val eventFirmware =
        FixedEventFirmwareRepository(mapOf("DEFCON" to EventFirmwareEdition(displayName = EVENT_NAME)))

    private fun useCase(): CommonGetNodeDetailsUseCase {
        val meshLogs = FakeMeshLogRepository()
        val withEdition =
            object : MeshLogRepository by meshLogs {
                override fun getMyNodeInfo(): Flow<MyNodeInfo?> =
                    flowOf(MyNodeInfo.Builder().also { it.firmware_edition = FirmwareEdition.DEFCON }.build())
            }
        return CommonGetNodeDetailsUseCase(
            nodeRepository = FakeNodeRepository().apply { setOurNode(Node(num = 1)) },
            meshLogRepository = withEdition,
            radioConfigRepository = FakeRadioConfigRepository(),
            deviceHardwareRepository = FakeDeviceHardwareRepository(),
            deviceLinkRepository = mock(MockMode.autofill),
            deviceModelRepository = mock(MockMode.autofill),
            firmwareReleaseRepository = FakeFirmwareReleaseRepository(),
            nodeRequestActions = nodeRequestActions,
            localeUnitsProvider = FakeLocaleUnitsProvider(),
            eventFirmwareRepository = eventFirmware,
        )
    }

    @Test
    fun `the edition row follows the manifest and falls back to the enum name`() = runTest {
        val shown = mutableListOf<String?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            useCase().invoke(1).collect { shown += it.metricsState.firmwareEditionDisplayName }
        }
        advanceUntilIdle()
        assertEquals(EVENT_NAME, shown.last())

        eventFirmware.publish(emptyMap())
        advanceUntilIdle()

        assertEquals("DEFCON", shown.last())
    }
}

private const val EVENT_NAME = "DEF CON 34"
