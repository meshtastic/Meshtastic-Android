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
package org.meshtastic.feature.messaging

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.repository.ActiveConversationTracker
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.TransparentModeController
import org.meshtastic.core.testing.message.FakeMessagingController
import org.meshtastic.core.testing.message.FakeQuickChatActionRepository
import org.meshtastic.core.testing.message.FakeSendMessageUseCase
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.prefs.FakeCustomEmojiPrefs
import org.meshtastic.core.testing.prefs.FakeFilterPrefs
import org.meshtastic.core.testing.prefs.FakeHomoglyphPrefs
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.core.ui.util.SnackbarManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MessageViewModelResendTest {

    private val packetRepository = FakePacketRepository()
    private val sendMessageUseCase = FakeSendMessageUseCase()
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val quickChatActionRepository = FakeQuickChatActionRepository()
    private val connectionStateProvider = FakeServiceRepository()
    private val customEmojiPrefs = FakeCustomEmojiPrefs()
    private val homoglyphPrefs = FakeHomoglyphPrefs()
    private val uiPrefs = FakeUiPrefs()
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var viewModel: MessageViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        uiPrefs.showQuickChat.value = false

        viewModel =
            MessageViewModel(
                savedStateHandle = SavedStateHandle(mapOf("contactKey" to LIVE_CONTACT)),
                nodeRepository = FakeNodeRepository(),
                radioConfigRepository = radioConfigRepository,
                quickChatActionRepository = quickChatActionRepository,
                connectionStateProvider = connectionStateProvider,
                messagingController = FakeMessagingController(),
                packetRepository = packetRepository,
                sendMessageUseCase = sendMessageUseCase,
                customEmojiPrefs = customEmojiPrefs,
                homoglyphEncodingPrefs = homoglyphPrefs,
                filterPrefs = FakeFilterPrefs(),
                uiPrefs = uiPrefs,
                meshNotificationManager = FakeMeshNotificationManager(),
                activeConversationTracker = ActiveConversationTracker(),
                messageTranslationService = FakeMessageTranslationService(),
                snackbarManager = SnackbarManager(),
                transparentModeController =
                TransparentModeController(
                    FakeRadioConfigRepository(),
                    FakeServiceRepository(),
                    FakeRadioController(),
                    FakeNodeManager(),
                    TestScope(),
                ),
            )
    }

    @AfterTest
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `resend asks the use case to resend the stored row in place`() = runTest {
        packetRepository.seedPacket(PersistedPacketId(myNodeNum = 1, uuid = 42L), LIVE_CONTACT, sentPacket())

        viewModel.resendMessage(uuid = 42L, contactKey = LIVE_CONTACT, packetRepository.currentMessageSource.first())
        advanceUntilIdle()

        assertEquals(
            listOf(FakeSendMessageUseCase.Resent(42L, LIVE_CONTACT, packetRepository.currentMessageSource.first())),
            sendMessageUseCase.resent,
        )
        assertTrue(sendMessageUseCase.sent.isEmpty())
        assertTrue(packetRepository.deleteMessagesCalls.isEmpty())
    }

    @Test
    fun `resend forwards the row's own database token to the use case`() = runTest {
        packetRepository.seedPacket(PersistedPacketId(myNodeNum = 1, uuid = 42L), LIVE_CONTACT, sentPacket())
        // The row was displayed under the token captured here; the call must carry exactly it, even though the
        // repository has since published a different token a re-resolving call would pick up instead.
        val rowToken = packetRepository.currentMessageSource.first()
        packetRepository.publishMessageSource(DatabaseSource())

        viewModel.resendMessage(uuid = 42L, contactKey = LIVE_CONTACT, source = rowToken)
        advanceUntilIdle()

        assertEquals(
            listOf(FakeSendMessageUseCase.Resent(uuid = 42L, contactKey = LIVE_CONTACT, source = rowToken)),
            sendMessageUseCase.resent,
        )
    }

    @Test
    fun `resend whose use case throws does not delete the original`() = runTest {
        packetRepository.seedPacket(PersistedPacketId(myNodeNum = 1, uuid = 42L), LIVE_CONTACT, sentPacket())
        sendMessageUseCase.resendFailure = IllegalStateException("queue refused the message")

        viewModel.resendMessage(uuid = 42L, contactKey = LIVE_CONTACT, packetRepository.currentMessageSource.first())
        advanceUntilIdle()

        assertTrue(packetRepository.deleteMessagesCalls.isEmpty())
        // The exact original row survives: a size check alone could hide a replacement under a colliding uuid.
        assertEquals(listOf(42L), packetRepository.storedPackets.map { it.id.uuid })
    }

    private fun sentPacket() = DataPacket(to = LIVE_CONTACT, bytes = null, dataType = 1, id = 5)

    private companion object {
        const val LIVE_CONTACT = "0!12345678"
    }
}
