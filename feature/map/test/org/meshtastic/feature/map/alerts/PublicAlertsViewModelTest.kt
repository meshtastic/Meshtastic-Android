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
package org.meshtastic.feature.map.alerts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.core.model.alert.AlertSender
import org.meshtastic.core.model.alert.AlertSenderDecision
import org.meshtastic.core.repository.AlertSenderRequest
import org.meshtastic.core.repository.PublicAlertRepository
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.proto.User
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val UNKNOWN_SENDER = 0x1234
private const val KNOWN_SENDER = 0x5678

@OptIn(ExperimentalCoroutinesApi::class)
class PublicAlertsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun senderNames_nodeMissingFromDatabase_showsItsDefaultId() = runTest {
        val accepted = AlertSender(nodeNum = UNKNOWN_SENDER, decision = AlertSenderDecision.Accepted)
        val viewModel = viewModelWith(senders = listOf(accepted))

        val name = viewModel.senderNames.first { it.isNotEmpty() }[UNKNOWN_SENDER]
        assertEquals(AlertSenderName(longName = "!00001234", shortName = ""), name)
    }

    @Test
    fun senderNames_nodeInDatabase_showsItsLongAndShortName() = runTest {
        val nodes = FakeNodeRepository().apply { setNodes(listOf(node(KNOWN_SENDER, "TEST Ridge", "TRN"))) }
        val viewModel =
            PublicAlertsViewModel(
                repository =
                FakePublicAlertRepository(
                    listOf(AlertSender(nodeNum = KNOWN_SENDER, decision = AlertSenderDecision.Accepted)),
                ),
                nodeRepository = nodes,
            )

        val name = viewModel.senderNames.first { it.isNotEmpty() }[KNOWN_SENDER]
        assertEquals(AlertSenderName(longName = "TEST Ridge", shortName = "TRN"), name)
    }

    private fun viewModelWith(senders: List<AlertSender>) = PublicAlertsViewModel(
        repository = FakePublicAlertRepository(senders),
        nodeRepository = FakeNodeRepository(),
    )

    private fun node(num: Int, longName: String, shortName: String) = Node(
        num = num,
        user =
        User.Builder()
            .also { wb ->
                wb.id = "!test"
                wb.long_name = longName
                wb.short_name = shortName
            }
            .build(),
    )

    private class FakePublicAlertRepository(initialSenders: List<AlertSender>) : PublicAlertRepository {
        override val alerts = MutableStateFlow<List<AlertGroup>>(emptyList())
        override val requests = MutableStateFlow<List<AlertSenderRequest>>(emptyList())
        override val senders = MutableStateFlow(initialSenders)

        override fun accept(nodeNum: Int, allowUnverifiedEmergency: Boolean) = Unit

        override fun ignore(nodeNum: Int) = Unit

        override fun forget(nodeNum: Int) = Unit

        override fun setAllowUnverifiedEmergency(nodeNum: Int, allowed: Boolean) = Unit

        override suspend fun hasAlertForText(senderNum: Int, packetId: Int): Boolean = false
    }
}
