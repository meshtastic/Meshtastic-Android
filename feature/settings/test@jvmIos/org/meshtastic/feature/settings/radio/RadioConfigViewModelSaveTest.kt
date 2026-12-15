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
package org.meshtastic.feature.settings.radio

import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.Position
import org.meshtastic.core.model.util.MalformedMeshtasticUrlException
import org.meshtastic.core.repository.AdminController
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.transparent_mode_unsupported
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.feature.settings.radio.component.LoraSaveTransparentMode
import org.meshtastic.feature.settings.radio.component.saveLora
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceProfile
import org.meshtastic.proto.HamParameters
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.ModuleConfig.MeshBeaconConfig
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RadioConfigViewModelSaveTest : RadioConfigViewModelTestBase() {
    @Test
    fun `a follow-up to a local save runs only after the write has its answer`() = runTest {
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        val events = mutableListOf<String>()
        adminController.onSetLocalConfigOn = { _, _ ->
            events += "write answered"
            AdminResult.Success(Unit)
        }
        viewModel = createViewModel()

        viewModel.setLocalConfig(Config.Builder().build(), SAVE_SESSION) { events += "follow-up" }
        runCurrent()

        assertEquals(listOf("write answered", "follow-up"), events)
        assertTrue(adminController.callsTo(AdminController::setLocalConfigOn).any { it[0] == SAVE_SESSION })
    }

    @Test
    fun `a local save the session refuses runs no follow-up`() = runTest {
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        adminController.onSetLocalConfigOn = { _, _ -> AdminResult.NodeUnreachable }
        viewModel = createViewModel()
        var followUps = 0

        viewModel.setLocalConfig(Config.Builder().build(), SAVE_SESSION) { followUps++ }
        runCurrent()

        assertEquals(0, followUps)
    }

    private class CountingTransparentMode(private val events: MutableList<String>) : LoraSaveTransparentMode {
        var session: RadioSessionContext? = SAVE_SESSION
        val readBack = CompletableDeferred<Boolean?>()
        val turnOffs = mutableListOf<RadioSessionContext>()
        val confirms = mutableListOf<RadioSessionContext>()

        override fun connectedSession(): RadioSessionContext? = session

        override fun turnOff(savedOn: RadioSessionContext) {
            turnOffs += savedOn
            events += "turn off"
        }

        override suspend fun confirmTurnedOnByUser(savedOn: RadioSessionContext): Boolean? {
            confirms += savedOn
            events += "read back"
            return readBack.await()
        }
    }

    private fun transparentLora(on: Boolean, hopLimit: Int = 3) = Config.LoRaConfig.Builder()
        .also { wb ->
            wb.hop_limit = hopLimit
            wb.transparent_mode = on
        }
        .build()

    /** A LoRa save to the connected node, whose writes the node answers as soon as they are sent. */
    private fun TestScope.saveLoraOnLocalNode(
        events: MutableList<String>,
        transparentMode: LoraSaveTransparentMode,
        reported: Config.LoRaConfig,
        saved: Config.LoRaConfig,
    ) {
        nodeRepository.setNodes(listOf(Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        adminController.onSetConfig = { _, _ ->
            events += "write sent"
            AdminResult.Success(Unit)
        }
        adminController.onSetLocalConfigOn = { _, _ ->
            events += "write sent on its session"
            AdminResult.Success(Unit)
        }
        viewModel = createViewModel()

        saveLora(viewModel, transparentMode, isLocal = true, reported = reported, saved = saved)
        runCurrent()
    }

    @Test
    fun `a reconnect while a local save is sent leaves its follow-up on the session the save started on`() = runTest {
        val events = mutableListOf<String>()
        val transparentMode = CountingTransparentMode(events)
        val writtenOn = mutableListOf<RadioSessionContext>()
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        adminController.onSetLocalConfigOn = { session, _ ->
            writtenOn += session
            transparentMode.session = RadioSessionContext(SAVE_SESSION.generation + 1, SAVE_SESSION.address)
            AdminResult.Success(Unit)
        }
        viewModel = createViewModel()

        saveLora(
            viewModel,
            transparentMode,
            isLocal = true,
            reported = transparentLora(true),
            saved = transparentLora(false),
        )
        runCurrent()

        assertEquals(listOf(SAVE_SESSION), writtenOn)
        assertEquals(listOf(SAVE_SESSION), transparentMode.turnOffs)
    }

    @Test
    fun `a LoRa save turning transparent mode off hands its result to the notice once the write is answered`() =
        runTest {
            val events = mutableListOf<String>()
            val transparentMode = CountingTransparentMode(events)
            saveLoraOnLocalNode(
                events,
                transparentMode,
                reported = transparentLora(true),
                saved = transparentLora(false),
            )

            assertEquals(listOf("write sent on its session", "turn off"), events)
            assertEquals(listOf(SAVE_SESSION), transparentMode.turnOffs)
            assertEquals(emptyList(), transparentMode.confirms)

            advanceTimeBy(31_000)
            runCurrent()

            assertEquals(ResponseState.Empty, viewModel.radioConfigState.value.responseState)
        }

    @Test
    fun `a LoRa save turning transparent mode on succeeds only once the node reads it back on`() = runTest {
        val events = mutableListOf<String>()
        val transparentMode = CountingTransparentMode(events)
        saveLoraOnLocalNode(events, transparentMode, reported = transparentLora(false), saved = transparentLora(true))

        assertEquals(listOf("write sent on its session", "read back"), events)
        assertEquals(emptyList(), transparentMode.turnOffs)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Loading)

        transparentMode.readBack.complete(true)
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
        assertEquals(listOf(SAVE_SESSION), transparentMode.confirms)
    }

    @Test
    fun `a LoRa save turning transparent mode on that the firmware drops says it is not supported`() = runTest {
        val events = mutableListOf<String>()
        val transparentMode = CountingTransparentMode(events)
        saveLoraOnLocalNode(events, transparentMode, reported = transparentLora(false), saved = transparentLora(true))

        transparentMode.readBack.complete(false)
        runCurrent()

        assertEquals(
            ResponseState.Error(UiText.Resource(Res.string.transparent_mode_unsupported)),
            viewModel.radioConfigState.value.responseState,
        )
    }

    @Test
    fun `a LoRa save leaving transparent mode alone neither turns it off nor reads it back`() = runTest {
        val events = mutableListOf<String>()
        val transparentMode = CountingTransparentMode(events)
        saveLoraOnLocalNode(
            events,
            transparentMode,
            reported = transparentLora(true),
            saved = transparentLora(true, hopLimit = 5),
        )

        assertEquals(listOf("write sent"), events)
        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
    }

    @Test
    fun `setConfig sends the config to the destination`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val config =
            Config.Builder()
                .also { wb ->
                    wb.device =
                        Config.DeviceConfig.Builder().also { wb -> wb.role = Config.DeviceConfig.Role.ROUTER }.build()
                }
                .build()

        viewModel.setConfig(config)

        viewModel.radioConfigState.test {
            val state = awaitItem()
            assertEquals(Config.DeviceConfig.Role.ROUTER, state.radioConfig.device?.role)
            cancelAndIgnoreRemainingEvents()
        }

        assertContains(adminController.callsTo(AdminController::setConfig), listOf(123, config))
    }

    @Test
    fun `toggleAnalyticsAllowed delegates to the prefs toggle`() {
        viewModel.toggleAnalyticsAllowed()

        assertTrue(analyticsPrefs.analyticsAllowed.value)
    }

    @Test
    fun `toggleHomoglyphCharactersEncodingEnabled delegates to the prefs toggle`() {
        viewModel.toggleHomoglyphCharactersEncodingEnabled()

        assertTrue(homoglyphEncodingPrefs.homoglyphEncodingEnabled.value)
    }

    @Test
    fun `setPreserveFavorites updates state`() = runTest {
        viewModel.radioConfigState.test {
            assertEquals(false, awaitItem().nodeDbResetPreserveFavorites)
            viewModel.setPreserveFavorites(true)
            assertEquals(true, awaitItem().nodeDbResetPreserveFavorites)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `setOwner sends the owner to the destination`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val user = User.Builder().also { wb -> wb.long_name = "Test User" }.build()

        viewModel.setOwner(user)

        assertContains(adminController.callsTo(AdminController::setOwner), listOf(123, user))
    }

    @Test
    fun `saveUserConfig sends setHamMode for licensed local node`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel()

        val user =
            User.Builder()
                .also { wb ->
                    wb.long_name = "KK7ABC"
                    wb.short_name = "KK7A"
                    wb.is_licensed = true
                }
                .build()

        viewModel.saveUserConfig(user)

        assertContains(
            adminController.callsTo(AdminController::setHamMode),
            listOf(
                123,
                HamParameters.Builder()
                    .also { wb ->
                        wb.call_sign = "KK7ABC"
                        wb.short_name = "KK7A"
                    }
                    .build(),
            ),
        )
        assertEquals(0, adminController.callsTo(AdminController::setOwner).size)
    }

    @Test
    fun `saveUserConfig splits a composed ham name into call sign and long name`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel()

        // The User form carries the composed name firmware builds; set_ham_mode wants the halves back.
        val user =
            User.Builder()
                .also { wb ->
                    wb.long_name = "KK7ABC//Attic Heltec"
                    wb.short_name = "KK7A"
                    wb.is_licensed = true
                }
                .build()

        viewModel.saveUserConfig(user)

        assertContains(
            adminController.callsTo(AdminController::setHamMode),
            listOf(
                123,
                HamParameters.Builder()
                    .also { wb ->
                        wb.call_sign = "KK7ABC"
                        wb.short_name = "KK7A"
                        wb.long_name = "Attic Heltec"
                    }
                    .build(),
            ),
        )
    }

    @Test
    fun `saveUserConfig sends setOwner for unlicensed user`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel()

        val user =
            User.Builder()
                .also { wb ->
                    wb.long_name = "Test User"
                    wb.short_name = "TU"
                }
                .build()

        viewModel.saveUserConfig(user)

        assertContains(adminController.callsTo(AdminController::setOwner), listOf(123, user))
        assertEquals(0, adminController.callsTo(AdminController::setHamMode).size)
    }

    @Test
    fun `saveUserConfig never sends setHamMode to a remote node`() = runTest {
        val localNode = Node(num = 100, user = User.Builder().also { wb -> wb.id = "!100" }.build())
        val remoteNode = Node(num = 456, user = User.Builder().also { wb -> wb.id = "!456" }.build())
        nodeRepository.setNodes(listOf(localNode, remoteNode))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 100))
        viewModel = createViewModel(destNum = 456)

        val user =
            User.Builder()
                .also { wb ->
                    wb.long_name = "KK7ABC"
                    wb.short_name = "KK7A"
                    wb.is_licensed = true
                }
                .build()

        viewModel.saveUserConfig(user)

        assertContains(adminController.callsTo(AdminController::setOwner), listOf(456, user))
        assertEquals(0, adminController.callsTo(AdminController::setHamMode).size)
    }

    @Test
    fun `saveUserConfig routes subsequent licensed saves to setOwner`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        viewModel = createViewModel()

        val user =
            User.Builder()
                .also { wb ->
                    wb.long_name = "KK7ABC"
                    wb.short_name = "KK7A"
                    wb.is_licensed = true
                }
                .build()

        // First save transitions OFF→ON and onboards via set_ham_mode.
        viewModel.saveUserConfig(user)
        // A later save while already licensed must use set_owner so other owner fields propagate.
        val edited = user.newBuilder().also { wb -> wb.short_name = "KK7B" }.build()
        viewModel.saveUserConfig(edited)

        assertEquals(1, adminController.callsTo(AdminController::setHamMode).size)
        assertContains(adminController.callsTo(AdminController::setOwner), listOf(123, edited))
    }

    @Test
    fun `saveUserConfig routes licensed save to setOwner when myNodeInfo is absent`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val user =
            User.Builder()
                .also { wb ->
                    wb.long_name = "KK7ABC"
                    wb.short_name = "KK7A"
                    wb.is_licensed = true
                }
                .build()

        viewModel.saveUserConfig(user)

        assertContains(adminController.callsTo(AdminController::setOwner), listOf(123, user))
        assertEquals(0, adminController.callsTo(AdminController::setHamMode).size)
    }

    @Test
    fun `setRingtone sends the ringtone to the destination`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        viewModel.setRingtone("ringtone.mp3")

        assertEquals("ringtone.mp3", viewModel.radioConfigState.value.ringtone)
        assertContains(adminController.callsTo(AdminController::setRingtone), listOf(123, "ringtone.mp3"))
    }

    @Test
    fun `playRingtone asks the destination node to play`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        viewModel.playRingtone()

        assertContains(adminController.callsTo(AdminController::playRingtone), listOf(123))
    }

    @Test
    fun `setCannedMessages sends the messages to the destination`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        viewModel.setCannedMessages("Hello|World")

        assertEquals("Hello|World", viewModel.radioConfigState.value.cannedMessageMessages)
        assertContains(adminController.callsTo(AdminController::setCannedMessages), listOf(123, "Hello|World"))
    }

    @Test
    fun `setModuleConfig sends the module config to the destination`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val config =
            org.meshtastic.proto.ModuleConfig.Builder()
                .also { wb ->
                    wb.mqtt =
                        org.meshtastic.proto.ModuleConfig.MQTTConfig.Builder().also { wb -> wb.enabled = true }.build()
                }
                .build()

        viewModel.setModuleConfig(config)

        assertContains(adminController.callsTo(AdminController::setModuleConfig), listOf(123, config))
        assertEquals(true, viewModel.radioConfigState.value.moduleConfig.mqtt?.enabled)
    }

    @Test
    fun `setModuleConfig merges mesh_beacon into state before the radio answers`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()
        val beacon = MeshBeaconConfig.Builder().also { wb -> wb.broadcast_message = "join us" }.build()

        viewModel.setModuleConfig(ModuleConfig.Builder().also { wb -> wb.mesh_beacon = beacon }.build())

        // Pins the optimistic mesh_beacon merge: a second save in the same session reads this, not the radio's reply.
        assertEquals(beacon, viewModel.radioConfigState.value.moduleConfig.mesh_beacon)
    }

    @Test
    fun `setFixedPosition sends the position to the destination`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val pos = org.meshtastic.core.model.Position(latitude = 1.0, longitude = 2.0, altitude = 0)

        viewModel.setFixedPosition(pos)

        assertContains(adminController.callsTo(AdminController::setFixedPosition), listOf(123, pos))
    }

    @Test
    fun `removeFixedPosition sends the removal position`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        viewModel.removeFixedPosition()

        val sent = adminController.callsTo(AdminController::setFixedPosition).single()
        assertEquals(123, sent[0])
        assertTrue((sent[1] as Position).isFixedPositionRemoval())
    }

    @Test
    fun `installProfile calls useCase`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val profile = DeviceProfile.Builder().build()
        viewModel.installProfile(profile)

        val install = installProfileUseCase.installs.single()
        assertEquals(123, install.destNum)
        assertEquals(profile, install.profile)
        assertNull(install.currentLoraConfig)
        assertTrue(install.isLocal)
    }

    @Test
    fun `installProfile surfaces malformed channel URL in snackbar`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()
        val profile = DeviceProfile.Builder().also { wb -> wb.channel_url = "not-a-channel-url" }.build()
        installProfileUseCase.onInvoke = { throw MalformedMeshtasticUrlException("bad profile") }
        val snackbar = snackbarShown()

        viewModel.installProfile(profile)
        snackbar.await()

        assertContains(
            snackbarManager.shown,
            SnackbarManager.SnackbarEvent(message = "This Channel URL is invalid and can not be used"),
        )
    }

    @Test
    fun `LoRa setConfig is not applied optimistically and issues no re-read`() = runTest {
        // A firmware region swap (e.g. EU sibling) is applied live; the form must reflect the device's actual
        // value, which is re-read on next LoRa-screen entry — NOT applied optimistically here, and the save ACK
        // must not trigger an in-place re-read (that would suppress the normal save-success UX).
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        nodeRepository.setMyNodeInfo(myNodeInfo(myNodeNum = 123))
        val saveReply = CompletableDeferred<AdminResult<Unit>>()
        adminController.onSetConfig = { _, _ -> saveReply.await() }
        radioConfigRepository.setLocalConfigDirect(
            LocalConfig.Builder()
                .also { wb ->
                    wb.lora =
                        Config.LoRaConfig.Builder()
                            .also { wb -> wb.region = Config.LoRaConfig.RegionCode.EU_868 }
                            .build()
                }
                .build(),
        )
        viewModel = createViewModel(destNum = 123)
        runCurrent()

        viewModel.setConfig(
            Config.Builder()
                .also { wb ->
                    wb.lora =
                        Config.LoRaConfig.Builder().also { wb -> wb.region = Config.LoRaConfig.RegionCode.US }.build()
                }
                .build(),
        )
        runCurrent()

        // The optimistic state still reflects the device's value, not the requested region.
        assertEquals(Config.LoRaConfig.RegionCode.EU_868, viewModel.radioConfigState.value.radioConfig.lora?.region)

        saveReply.complete(AdminResult.Success(Unit))
        runCurrent()

        assertTrue(viewModel.radioConfigState.value.responseState is ResponseState.Success)
        assertEquals(0, adminController.callsTo(AdminController::getConfig).size)
    }
}

private val SAVE_SESSION = RadioSessionContext(generation = 7L, address = "tcp:radio")
