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
package org.meshtastic.core.testing

import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.ContactSettings
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.QuickChatAction
import org.meshtastic.core.repository.EditSettingsTransactionException
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.testing.database.FakeDatabaseManager
import org.meshtastic.core.testing.device.FakeDeviceHardwareRepository
import org.meshtastic.core.testing.device.FakeFirmwareReleaseRepository
import org.meshtastic.core.testing.message.FakeQuickChatActionRepository
import org.meshtastic.core.testing.node.FakeTracerouteSnapshotRepository
import org.meshtastic.core.testing.packet.FakePacketHandler
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.meshtastic.core.model.Position as ModelPosition

class RepositoryFakesTest {

    @Test
    fun `FakeDeviceHardwareRepository returns seeded hardware and records calls`() = runTest {
        val repo = FakeDeviceHardwareRepository()
        val hw = DeviceHardware(hwModel = 42, hwModelSlug = "TEST", platformioTarget = "tlora")
        repo.setHardware(hwModel = 42, target = "tlora", device = hw)

        val hit = repo.getDeviceHardwareByModel(hwModel = 42, target = "tlora", forceRefresh = false)
        val miss = repo.getDeviceHardwareByModel(hwModel = 99)

        assertEquals(hw, hit.getOrNull())
        assertNull(miss.getOrNull())
        assertEquals(2, repo.recordedCalls.size)
        assertEquals(Triple(42, "tlora", false), repo.recordedCalls.first())
    }

    @Test
    fun `FakeFirmwareReleaseRepository emits stable and alpha releases`() = runTest {
        val repo = FakeFirmwareReleaseRepository()
        val stable = FirmwareRelease(id = "1.0", title = "1.0", pageUrl = "", zipUrl = "")
        val alpha = FirmwareRelease(id = "1.1-a", title = "1.1-a", pageUrl = "", zipUrl = "")

        repo.setStableRelease(stable)
        repo.setAlphaRelease(alpha)

        assertEquals(stable, repo.stableRelease.first())
        assertEquals(alpha, repo.alphaRelease.first())

        repo.invalidateCache()
        repo.invalidateCache()
        assertEquals(2, repo.invalidateCacheCalls)
    }

    @Test
    fun `FakeQuickChatActionRepository upsert delete and reorder`() = runTest {
        val repo = FakeQuickChatActionRepository()
        val a = QuickChatAction(uuid = 1L, name = "A", message = "hi", position = 0)
        val b = QuickChatAction(uuid = 2L, name = "B", message = "bye", position = 1)

        repo.upsert(a)
        repo.upsert(b)
        assertEquals(listOf(a, b), repo.getAllActions().first())

        repo.setItemPosition(uuid = 1L, newPos = 5)
        assertEquals(listOf(2L, 1L), repo.getAllActions().first().map { it.uuid })

        repo.delete(b)
        assertEquals(1, repo.currentActions.size)

        repo.deleteAll()
        assertTrue(repo.currentActions.isEmpty())
    }

    @Test
    fun `FakeQuickChatActionRepository delete compacts positions`() = runTest {
        val repo = FakeQuickChatActionRepository()
        val a = QuickChatAction(uuid = 1L, name = "A", message = "", position = 0)
        val b = QuickChatAction(uuid = 2L, name = "B", message = "", position = 1)
        val c = QuickChatAction(uuid = 3L, name = "C", message = "", position = 2)
        repo.upsert(a)
        repo.upsert(b)
        repo.upsert(c)

        repo.delete(b)

        // Matches real DAO's decrementPositionsAfter: positions must stay contiguous.
        assertEquals(listOf(1L to 0, 3L to 1), repo.currentActions.map { it.uuid to it.position })
    }

    @Test
    fun `FakeTracerouteSnapshotRepository roundtrips positions keyed by log uuid`() = runTest {
        val repo = FakeTracerouteSnapshotRepository()
        val positions =
            mapOf(
                1 to Position.Builder().also { wb -> wb.latitude_i = 10 }.build(),
                2 to Position.Builder().also { wb -> wb.latitude_i = 20 }.build(),
            )
        repo.upsertSnapshotPositions(logUuid = "log-1", requestId = 99, positions = positions)

        repo.getSnapshotPositions("log-1").test { assertEquals(positions, awaitItem()) }
        assertEquals(99, repo.lastRequestId("log-1"))
        assertNull(repo.lastRequestId("other"))
    }

    @Test
    fun `FakeDatabaseManager associates only the active address`() = runTest {
        val manager = FakeDatabaseManager()
        manager.switchActiveDatabase("active")

        manager.associateDevice(address = "stale", nodeNum = 1, deviceId = "old", isSessionActive = { true })
        assertNull(manager.lastAssociatedAddress)
        assertNull(manager.lastAssociatedNode)
        assertNull(manager.lastAssociatedDeviceId)

        manager.associateDevice(address = "active", nodeNum = 2, deviceId = "inactive", isSessionActive = { false })
        assertNull(manager.lastAssociatedAddress)
        assertNull(manager.lastAssociatedNode)
        assertNull(manager.lastAssociatedDeviceId)

        manager.associateDevice(address = "active", nodeNum = 3, deviceId = "fresh", isSessionActive = { true })
        assertEquals("active", manager.lastAssociatedAddress)
        assertEquals(3, manager.lastAssociatedNode)
        assertEquals("fresh", manager.lastAssociatedDeviceId)
    }

    @Test
    fun `FakeRadioController preserves configuration and fixed-position evidence until reset`() = runTest {
        val controller = FakeRadioController()
        val local = Config.Builder().also { wb -> wb.device = Config.DeviceConfig.Builder().build() }.build()
        val admin =
            Config.Builder()
                .also { wb -> wb.lora = Config.LoRaConfig.Builder().also { wb -> wb.hop_limit = 5 }.build() }
                .build()
        val module =
            ModuleConfig.Builder()
                .also { wb -> wb.serial = ModuleConfig.SerialConfig.Builder().also { wb -> wb.enabled = true }.build() }
                .build()
        val position = ModelPosition(latitude = 1.0, longitude = 2.0, altitude = 3)

        controller.setLocalConfig(local)
        controller.setConfig(destNum = 7, config = admin)
        controller.setModuleConfig(destNum = 7, config = module)
        controller.setFixedPosition(destNum = 7, position = position)
        controller.setConnectionState(ConnectionState.Connected)

        assertEquals(
            listOf(
                FakeRadioController.ConfigWrite(destination = null, config = local),
                FakeRadioController.ConfigWrite(destination = 7, config = admin),
            ),
            controller.configWrites,
        )
        assertEquals(listOf(local), controller.localConfigs)
        assertEquals(local, controller.lastLocalConfig)
        assertEquals(
            listOf(FakeRadioController.ModuleConfigWrite(destination = 7, config = module)),
            controller.moduleConfigWrites,
        )
        assertEquals(listOf(module), controller.allModuleConfigs)
        assertEquals(listOf(7), controller.moduleConfigDestinations)
        assertEquals(listOf(position), controller.fixedPositions)
        assertEquals(ConnectionState.Connected, controller.connectionState.value)

        controller.reset()

        assertTrue(controller.configWrites.isEmpty())
        assertTrue(controller.localConfigs.isEmpty())
        assertTrue(controller.moduleConfigWrites.isEmpty())
        assertTrue(controller.allModuleConfigs.isEmpty())
        assertTrue(controller.moduleConfigDestinations.isEmpty())
        assertTrue(controller.fixedPositions.isEmpty())
        assertEquals(ConnectionState.Disconnected, controller.connectionState.value)
    }

    @Test
    fun `FakeRadioController uses null destination consistently for local config writes`() = runTest {
        val controller = FakeRadioController()
        val config = Config.Builder().also { wb -> wb.device = Config.DeviceConfig.Builder().build() }.build()
        val moduleConfig =
            ModuleConfig.Builder()
                .also { wb -> wb.serial = ModuleConfig.SerialConfig.Builder().also { wb -> wb.enabled = true }.build() }
                .build()

        controller.setConfig(destNum = 0, config = config)
        controller.setModuleConfig(destNum = 0, config = moduleConfig)
        controller.editLocalSettings {
            setConfig(config)
            setModuleConfig(moduleConfig)
        }

        assertEquals(
            List(2) { FakeRadioController.ConfigWrite(destination = null, config = config) },
            controller.configWrites,
        )
        assertEquals(
            List(2) { FakeRadioController.ModuleConfigWrite(destination = null, config = moduleConfig) },
            controller.moduleConfigWrites,
        )
        assertEquals(List(2) { moduleConfig }, controller.localModuleConfigs)
        assertEquals(List<Int?>(2) { null }, controller.moduleConfigDestinations)
    }

    @Test
    fun `FakePacketHandler mirrors queued status after successful admission`() = runTest {
        val sender = FakePacketHandler()
        val packet =
            DataPacket(bytes = null, dataType = PortNum.TEXT_MESSAGE_APP.value).apply { errorMessage = "original" }

        sender.sendData(packet)

        assertEquals(MessageStatus.QUEUED, packet.status)
        assertTrue(packet.id != 0)
        assertTrue(packet.time > 0)
        val stored = sender.sentPackets.single()
        assertNotSame(packet, stored)
        assertEquals(packet, stored)
        assertEquals("original", stored.errorMessage)

        val storedId = stored.id
        packet.id = storedId + 1
        packet.errorMessage = "caller mutation"
        stored.status = MessageStatus.ERROR
        assertEquals(storedId, sender.sentPackets.single().id)
        assertEquals(MessageStatus.QUEUED, sender.sentPackets.single().status)
        assertEquals("original", sender.sentPackets.single().errorMessage)
    }

    @Test
    fun `FakePacketHandler rejects data packets without a port number before assigning an id`() = runTest {
        val sender = FakePacketHandler()
        val packet = DataPacket(bytes = null, dataType = 0)
        assertFailsWith<IllegalArgumentException> { sender.sendData(packet) }
        assertEquals(0, packet.id)
        assertEquals(1, sender.generatePacketId())
        assertTrue(sender.sentPackets.isEmpty())
    }

    @Test
    fun `FakePacketHandler mirrors rejected data admission`() = runTest {
        val sender = FakePacketHandler()
        val rejection = RadioRequestRejectedException("Test packet")
        val packet = DataPacket(bytes = null, dataType = PortNum.TEXT_MESSAGE_APP.value, time = 123L)
        sender.sendDataFailure = rejection

        val failure = assertFailsWith<RadioRequestRejectedException> { sender.sendData(packet) }

        assertSame(rejection, failure)
        assertEquals(MessageStatus.ERROR, packet.status)
        assertEquals(123L, packet.time)
        assertTrue(sender.sentPackets.isEmpty())
    }

    @Test
    fun `FakeRadioController scopes standalone hooks per write`() = runTest {
        val controller = FakeRadioController()
        val transactionStarted = CompletableDeferred<Unit>()
        val finishTransaction = CompletableDeferred<Unit>()
        val standaloneHooks = mutableListOf<String>()
        controller.onStandaloneConfig = { standaloneHooks += "config" }
        controller.onStandaloneModuleConfig = { standaloneHooks += "module" }

        val transaction = async {
            controller.editSettings(destNum = 7) {
                transactionStarted.complete(Unit)
                finishTransaction.await()
                setConfig(Config.Builder().also { wb -> wb.device = Config.DeviceConfig.Builder().build() }.build())
                setModuleConfig(
                    ModuleConfig.Builder()
                        .also { wb ->
                            wb.serial = ModuleConfig.SerialConfig.Builder().also { wb -> wb.enabled = true }.build()
                        }
                        .build(),
                )
            }
        }
        transactionStarted.await()

        controller.setConfig(
            destNum = 8,
            config = Config.Builder().also { wb -> wb.power = Config.PowerConfig.Builder().build() }.build(),
        )
        controller.setModuleConfig(
            destNum = 8,
            config =
            ModuleConfig.Builder()
                .also { wb -> wb.mqtt = ModuleConfig.MQTTConfig.Builder().also { wb -> wb.enabled = true }.build() }
                .build(),
        )
        finishTransaction.complete(Unit)
        transaction.await()

        assertEquals(listOf("config", "module"), standaloneHooks)
        assertEquals(
            listOf(
                FakeRadioController.ConfigWrite(
                    destination = 8,
                    config = Config.Builder().also { wb -> wb.power = Config.PowerConfig.Builder().build() }.build(),
                ),
                FakeRadioController.ConfigWrite(
                    destination = 7,
                    config = Config.Builder().also { wb -> wb.device = Config.DeviceConfig.Builder().build() }.build(),
                ),
            ),
            controller.configWrites,
        )
        assertEquals(
            listOf(
                FakeRadioController.ModuleConfigWrite(
                    destination = 8,
                    config =
                    ModuleConfig.Builder()
                        .also { wb ->
                            wb.mqtt = ModuleConfig.MQTTConfig.Builder().also { wb -> wb.enabled = true }.build()
                        }
                        .build(),
                ),
                FakeRadioController.ModuleConfigWrite(
                    destination = 7,
                    config =
                    ModuleConfig.Builder()
                        .also { wb ->
                            wb.serial = ModuleConfig.SerialConfig.Builder().also { wb -> wb.enabled = true }.build()
                        }
                        .build(),
                ),
            ),
            controller.moduleConfigWrites,
        )
        assertEquals(
            listOf("begin", "config:update", "module:update", "config:update", "module:update", "commit"),
            controller.adminOperations,
        )
    }

    @Test
    fun `FakeRadioController records owner destinations consistently`() = runTest {
        val controller = FakeRadioController()
        val localOwner =
            User.Builder()
                .also { wb ->
                    wb.id = "!00000001"
                    wb.long_name = "Local"
                }
                .build()
        val remoteOwner =
            User.Builder()
                .also { wb ->
                    wb.id = "!00000002"
                    wb.long_name = "Remote"
                }
                .build()

        controller.setOwner(destNum = 0, user = localOwner)
        controller.setOwner(destNum = 7, user = remoteOwner)

        assertEquals(
            listOf(
                FakeRadioController.OwnerWrite(destination = null, user = localOwner),
                FakeRadioController.OwnerWrite(destination = 7, user = remoteOwner),
            ),
            controller.ownerWrites,
        )

        controller.reset()
        assertTrue(controller.ownerWrites.isEmpty())
    }

    @Test
    fun `FakeRadioController rejects edit settings before running writes when begin fails`() = runTest {
        val controller = FakeRadioController().apply { failEditSettingsBegin = true }
        var blockRan = false

        assertFailsWith<EditSettingsTransactionException> { controller.editLocalSettings { blockRan = true } }

        assertFalse(blockRan)
        assertTrue(controller.editSettingsCalled)
        assertEquals(listOf(0), controller.editSettingsDestinations)
        assertTrue(controller.adminOperations.isEmpty())
    }

    @Test
    fun `FakeRadioController reset clears begin-boundary failure hook`() {
        val controller = FakeRadioController().apply { failEditSettingsBegin = true }

        controller.reset()

        assertFalse(controller.failEditSettingsBegin)
    }

    @Test
    fun `FakeRadioController commits after block failure and preserves failure precedence`() = runTest {
        val controller = FakeRadioController()
        val blockFailure = IllegalStateException("write failed")
        val commitFailure = IllegalArgumentException("commit failed")
        controller.onEditSettingsCommitted = { throw commitFailure }

        val failure = assertFailsWith<IllegalStateException> { controller.editLocalSettings { throw blockFailure } }

        assertSame(blockFailure, failure)
        assertEquals(listOf(commitFailure.message), failure.suppressedExceptions.map(Throwable::message))
        assertIs<IllegalArgumentException>(failure.suppressedExceptions.single())
        assertEquals(listOf("begin", "commit"), controller.adminOperations)
    }

    @Test
    fun `FakeRadioController preserves a distinct same-looking commit failure`() = runTest {
        val controller = FakeRadioController()
        val blockFailure = IllegalStateException("same recovered failure")
        controller.onEditSettingsCommitted = { throw IllegalStateException("same recovered failure") }

        val failure = assertFailsWith<IllegalStateException> { controller.editLocalSettings { throw blockFailure } }

        assertSame(blockFailure, failure)
        assertEquals(1, failure.suppressedExceptions.size)
        assertNotSame(blockFailure, failure.suppressedExceptions.single())
        assertEquals(blockFailure.message, failure.suppressedExceptions.single().message)
    }

    @Test
    fun `FakeRadioController does not suppress a recovered copy of the block failure`() = runTest {
        val controller = FakeRadioController()
        val blockFailure = IllegalStateException("same recovered failure")
        controller.onEditSettingsCommitted = { throw blockFailure }

        val failure = assertFailsWith<IllegalStateException> { controller.editLocalSettings { throw blockFailure } }

        assertSame(blockFailure, failure)
        assertTrue(failure.suppressedExceptions.isEmpty())
    }

    @Test
    fun `FakeRadioConfigRepository tracks channel set and module config`() = runTest {
        val repo = FakeRadioConfigRepository()
        val a = ChannelSettings.Builder().also { wb -> wb.name = "A" }.build()
        val b = ChannelSettings.Builder().also { wb -> wb.name = "B" }.build()

        repo.replaceAllSettings(listOf(a, b))
        assertEquals(listOf(a, b), repo.currentChannelSet.settings)

        repo.updateChannelSettings(
            Channel.Builder()
                .also { wb ->
                    wb.index = 1
                    wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "B2" }.build()
                }
                .build(),
        )
        assertEquals("B2", repo.currentChannelSet.settings[1].name)

        repo.clearChannelSet()
        assertTrue(repo.currentChannelSet.settings.isEmpty())
    }

    @Test
    fun `FakePacketRepository republishes non-paged messages and reply parents when the source changes`() = runTest {
        val fake = FakePacketRepository()
        val node = TestDataFactory.createTestNodes(1).first()
        val parent =
            DataPacket(
                from = node.user.id,
                to = "^all",
                bytes = "parent".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 10,
                status = MessageStatus.RECEIVED,
            )
        val reply = parent.copy(id = 11, bytes = "reply".encodeToByteArray().toByteString(), replyId = 10)
        fake.savePacket(0, "0^all", parent, 1L)
        fake.savePacket(0, "0^all", reply, 2L)
        val published = fake.currentMessageSource.first()

        val emissions = mutableListOf<List<Message>>()
        val collector =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                fake.getMessagesFrom("0^all", getNode = { node }).collect { emissions += it }
            }
        testScheduler.advanceUntilIdle()
        val initial = emissions.last().single { it.replyId != null }
        assertEquals(published, initial.source)
        assertEquals(published, initial.originalMessage?.source)

        // A publication alone re-maps rows and decorated parents with the new token, without a row change.
        val nextSource = DatabaseSource()
        fake.publishMessageSource(nextSource)
        testScheduler.advanceUntilIdle()
        val next = emissions.last().single { it.replyId != null }
        assertEquals(nextSource, next.source)
        assertEquals(nextSource, next.originalMessage?.source)
        assertTrue(emissions.size >= 2, "source publication must emit a new non-paged list")
        collector.cancel()
    }

    @Test
    fun `FakePacketRepository honors seeded contact settings drafts per active source`() = runTest {
        val fake = FakePacketRepository()
        val contact = "0!12345678"
        fake.seedContactSettings(ContactSettings(contactKey = contact, draft = "seeded draft"))
        val sourceA = fake.currentMessageSource.first()
        assertEquals("seeded draft", fake.getDraft(contact, sourceA))

        val sourceB = DatabaseSource()
        fake.publishMessageSource(sourceB)
        assertEquals("", fake.getDraft(contact, sourceB))
    }

    @Test
    fun `FakePacketRepository clearPacketDB removes only the active source drafts`() = runTest {
        val fake = FakePacketRepository()
        val contact = "0!12345678"
        val sourceA = fake.currentMessageSource.first()
        val sourceB = DatabaseSource()
        fake.seedDraft(contact, "draft in A", sourceA)
        fake.seedDraft(contact, "draft in B", sourceB)

        fake.clearPacketDB()

        assertEquals("", fake.getDraft(contact, sourceA), "the active source's draft goes with its settings row")
        assertEquals("", fake.getContactSettings(contact).draft)
        fake.publishMessageSource(sourceB)
        assertEquals("draft in B", fake.getDraft(contact, sourceB), "another source's pending draft is preserved")
    }

    @Test
    fun `FakePacketRepository reset clears draft and acknowledgment suspension hooks`() {
        val fake = FakePacketRepository()
        fake.holdDraftReads = CompletableDeferred()
        fake.onReadAcknowledgmentAdmitted = {}
        fake.reset()
        assertNull(fake.holdDraftReads)
        assertNull(fake.onReadAcknowledgmentAdmitted)
    }
}
