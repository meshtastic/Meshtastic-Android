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
package org.meshtastic.feature.messaging.ui.contact

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.ContactSettings
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.prefs.FakeRadioPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The toolbar derives pin and mute state from the conversations currently selected, so it has to follow the selection
 * as rows are long-pressed rather than the list as it stood when the selection was last empty.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class ContactsSelectionToolbarTest {

    private val channelKey = ContactKey.broadcast(0).value
    private val nodeRepository = FakeNodeRepository()
    private val packetRepository = FakePacketRepository()
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val connectionStateProvider = FakeServiceRepository()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        nodeRepository.setMyNodeInfo(TestDataFactory.createMyNodeInfo())
        radioConfigRepository.setChannelSet(
            ChannelSet.Builder().settings(listOf(ChannelSettings.Builder().name(CHANNEL_NAME).build())).build(),
        )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun ComposeUiTest.showContacts(settings: ContactSettings) {
        packetRepository.seedContactSettings(settings)
        val viewModel =
            ContactsViewModel(
                savedStateHandle = SavedStateHandle(),
                nodeRepository = nodeRepository,
                packetRepository = packetRepository,
                snackbarManager = SnackbarManager(),
                radioConfigRepository = radioConfigRepository,
                connectionStateProvider = connectionStateProvider,
                radioPrefs = FakeRadioPrefs(),
            )
        setContent {
            MaterialTheme {
                ContactsScreen(
                    onNavigateToShare = {},
                    onHandleDeepLink = { _, _ -> },
                    viewModel = viewModel,
                    onClickNodeChip = {},
                    onNavigateToMessages = {},
                    onNavigateToNodeDetails = {},
                    onNavigateToFilterSettings = {},
                    scrollToTopEvents = null,
                    activeContactKey = null,
                )
            }
        }
        onNodeWithText(CHANNEL_NAME).performTouchInput { longClick() }
        waitForIdle()
    }

    @Test
    fun selectingAPinnedConversationChecksThePinToggleAndUnpinsOnTap() = runComposeUiTest {
        showContacts(ContactSettings(contactKey = channelKey, pinned = true))

        // The label stays "Pin" and the checked state carries pinned, so a screen reader never hears "Unpin, checked".
        onNodeWithContentDescription("Pin").assertExists()
        onNode(isToggleable()).assertIsOn().performClick()
        waitUntil { packetRepository.pinWrites.isNotEmpty() }
        assertEquals(listOf(false), packetRepository.pinWrites)
    }

    @Test
    fun selectingAnUnpinnedConversationLeavesThePinToggleUncheckedAndPinsOnTap() = runComposeUiTest {
        showContacts(ContactSettings(contactKey = channelKey, pinned = false))

        onNodeWithContentDescription("Pin").assertExists()
        onNode(isToggleable()).assertIsOff().performClick()
        waitUntil { packetRepository.pinWrites.isNotEmpty() }
        assertEquals(listOf(true), packetRepository.pinWrites)
    }

    @Test
    fun selectingAnUnmutedConversationOffersMute() = runComposeUiTest {
        showContacts(ContactSettings(contactKey = channelKey))

        onNodeWithContentDescription("Mute selected").assertExists()
        onNodeWithContentDescription("Pin").assertExists()
    }

    private companion object {
        const val CHANNEL_NAME = "Ops"
    }
}
