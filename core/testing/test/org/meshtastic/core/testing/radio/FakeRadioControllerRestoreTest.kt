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
package org.meshtastic.core.testing.radio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.util.NO_DEVICE_SELECTED
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.MeshtasticException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FakeRadioControllerRestoreTest {
    @Test
    fun resetClearsRestoreSessionState() = runTest {
        val controller = FakeRadioController()
        controller.beforeRestoreLocalConfiguration = { error("stale hook") }
        controller.selectedDeviceAddress = "x:DEVICE"
        controller.setSessionGeneration(7L)

        controller.reset()

        assertNull(controller.selectedDeviceAddress)
        assertEquals(0L, controller.sessionGeneration.value)
        controller.selectedDeviceAddress = "x:DEVICE"
        assertTrue(
            controller.restoreLocalConfiguration(
                expectedDeviceAddress = "x:DEVICE",
                config = Config.Builder().build(),
                primaryChannel = null,
            ),
        )
    }

    @Test
    fun restoreRequiresSelectedDeviceOwnership() = runTest {
        val controller = FakeRadioController().apply { selectedDeviceAddress = "x:CURRENT" }
        val channel =
            Channel.Builder()
                .also { wb ->
                    wb.index = 0
                    wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build()
                }
                .build()
        val config =
            Config.Builder()
                .also { wb -> wb.lora = Config.LoRaConfig.Builder().also { wb -> wb.use_preset = true }.build() }
                .build()

        assertFalse(
            controller.restoreLocalConfiguration(
                expectedDeviceAddress = "x:STALE",
                config = config,
                primaryChannel = channel,
            ),
        )
        assertTrue(controller.localChannels.isEmpty())
        assertTrue(controller.localConfigs.isEmpty())

        assertTrue(
            controller.restoreLocalConfiguration(
                expectedDeviceAddress = "x:CURRENT",
                config = config,
                primaryChannel = channel,
            ),
        )
        assertEquals(listOf(channel), controller.localChannels)
        assertEquals(listOf(config), controller.localConfigs)
    }

    @Test
    fun restoreRejectsMissingSelectedDeviceOwnership() = runTest {
        val controller = FakeRadioController()
        val channel =
            Channel.Builder()
                .also { wb ->
                    wb.index = 0
                    wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build()
                }
                .build()
        val config =
            Config.Builder()
                .also { wb -> wb.lora = Config.LoRaConfig.Builder().also { wb -> wb.use_preset = true }.build() }
                .build()

        val restored =
            controller.restoreLocalConfiguration(
                expectedDeviceAddress = null,
                config = config,
                primaryChannel = channel,
            )

        assertFalse(restored)
        assertTrue(controller.localChannels.isEmpty())
        assertTrue(controller.localConfigs.isEmpty())
    }

    @Test
    fun restorePropagatesConfigFailureAfterChannelWrite() = runTest {
        val controller =
            FakeRadioController().apply {
                selectedDeviceAddress = "x:CURRENT"
                throwOnSetLocalConfig = true
            }
        val channel =
            Channel.Builder()
                .also { wb ->
                    wb.index = 0
                    wb.settings = ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build()
                }
                .build()
        val config =
            Config.Builder()
                .also { wb -> wb.lora = Config.LoRaConfig.Builder().also { wb -> wb.use_preset = true }.build() }
                .build()

        assertFailsWith<IllegalStateException> {
            controller.restoreLocalConfiguration(
                expectedDeviceAddress = "x:CURRENT",
                config = config,
                primaryChannel = channel,
            )
        }

        assertEquals(listOf(channel), controller.localChannels)
        assertTrue(controller.localConfigs.isEmpty())
    }

    @Test
    fun factoryResetOnRequiresLocalIdentityAndMapsTransportFailureToTimeout() = runTest {
        val controller = FakeRadioController().apply { localNodeNum = 123 }
        val session = RadioSessionContext(generation = 1L, address = "x:DEVICE")
        controller.setActiveSession(session)
        controller.factoryResetFailure = MeshtasticException.Transport("reset link dropped")

        assertEquals(AdminResult.Timeout, controller.factoryResetOn(session, destNum = 123))
        assertEquals(listOf(123), controller.factoryResetCalls)
        assertEquals(listOf<RadioSessionContext?>(session), controller.factoryResetResolvedSessions)

        controller.factoryResetCalls.clear()
        controller.factoryResetResolvedSessions.clear()
        assertEquals(AdminResult.NodeUnreachable, controller.factoryResetOn(session, destNum = 456))
        assertTrue(controller.factoryResetCalls.isEmpty(), "a non-local destination is refused before recording")
        assertTrue(controller.factoryResetResolvedSessions.isEmpty())
        val stale = RadioSessionContext(generation = 2L, address = session.address)
        assertEquals(AdminResult.NodeUnreachable, controller.factoryResetOn(stale, destNum = 123))
        assertTrue(controller.factoryResetCalls.isEmpty(), "a stale session is refused before recording")

        controller.factoryResetFailure = CancellationException("cancelled")
        assertFailsWith<CancellationException> { controller.factoryResetOn(session, destNum = 123) }
        assertEquals(listOf(123), controller.factoryResetCalls, "cancellation propagates after the dispatch record")
    }

    @Test
    fun factoryResetOnRefusesAHookReplacedSessionAndRecordsAKeptOne() = runTest {
        val controller = FakeRadioController().apply { localNodeNum = 123 }
        val session = RadioSessionContext(generation = 1L, address = "x:DEVICE")
        controller.setActiveSession(session)
        controller.beforeFactoryReset = { controller.replaceSessionAtSameAddress() }

        assertEquals(AdminResult.NodeUnreachable, controller.factoryResetOn(session, destNum = 123))
        assertTrue(controller.factoryResetCalls.isEmpty(), "a hook replaced session is refused before recording")
        assertTrue(controller.factoryResetResolvedSessions.isEmpty(), "the refused reset records no session")

        controller.setActiveSession(session)
        var hookRan = false
        controller.beforeFactoryReset = { hookRan = true }

        assertEquals(AdminResult.Success(Unit), controller.factoryResetOn(session, destNum = 123))
        assertTrue(hookRan, "the hook runs before the dispatch record")
        assertEquals(listOf(123), controller.factoryResetCalls)
        assertEquals(listOf<RadioSessionContext?>(session), controller.factoryResetResolvedSessions)
    }

    @Test
    fun restoreSerializesWithDeviceSelection() = runTest {
        val controller = FakeRadioController()
        controller.setDeviceAddress("x:FIRST")
        val writeEntered = CompletableDeferred<Unit>()
        val releaseWrite = CompletableDeferred<Unit>()
        controller.beforeRestoreLocalConfiguration = {
            writeEntered.complete(Unit)
            releaseWrite.await()
        }
        val config =
            Config.Builder()
                .also { wb -> wb.lora = Config.LoRaConfig.Builder().also { wb -> wb.use_preset = true }.build() }
                .build()

        val restore = async {
            controller.restoreLocalConfiguration(
                expectedDeviceAddress = "x:FIRST",
                config = config,
                primaryChannel = null,
            )
        }
        writeEntered.await()
        val selection = async { controller.setDeviceAddress("x:SECOND") }
        runCurrent()

        assertFalse(selection.isCompleted, "device selection must wait for the in-flight restoration")
        releaseWrite.complete(Unit)
        assertTrue(restore.await())
        selection.await()
        assertEquals("x:SECOND", controller.selectedDeviceAddress)
        assertEquals(listOf(config), controller.localConfigs)
    }

    @Test
    fun `a refresh request stores its target without an overtaking change`() = runTest {
        val controller = FakeRadioController()
        val target = "xAA:BB:CC:DD:EE:FF"
        controller.setDeviceAddress(target)

        controller.requestGattCacheInvalidationOnNextConnect(target)

        assertEquals(target, controller.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a same-address reselection during the refresh arm preserves the request`() = runTest {
        val controller = FakeRadioController()
        val target = "xAA:BB:CC:DD:EE:FF"
        controller.setDeviceAddress(target)
        controller.beforeGattCacheInvalidation = { controller.setDeviceAddress(target) }

        controller.requestGattCacheInvalidationOnNextConnect(target)

        assertEquals(target, controller.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a refresh request overtaken by an A to B to A selection is dropped`() = runTest {
        val controller = FakeRadioController()
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        controller.setDeviceAddress(target)
        controller.beforeGattCacheInvalidation = {
            controller.setDeviceAddress(other)
            controller.setDeviceAddress(target)
        }

        controller.requestGattCacheInvalidationOnNextConnect(target)

        assertEquals(target, controller.selectedDeviceAddress)
        assertNull(controller.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a refresh request overtaken by a same-address disconnect is dropped`() = runTest {
        for (disconnected in listOf("", NO_DEVICE_SELECTED)) {
            val controller = FakeRadioController()
            val target = "xAA:BB:CC:DD:EE:FF"
            controller.setDeviceAddress(target)
            controller.beforeGattCacheInvalidation = {
                controller.setDeviceAddress(disconnected)
                controller.setDeviceAddress(target)
            }

            controller.requestGattCacheInvalidationOnNextConnect(target)

            assertEquals(target, controller.selectedDeviceAddress, "the reconnect returns to the same target")
            assertNull(
                controller.gattCacheInvalidationRequestedFor,
                "the disconnect overtook the arm for $disconnected",
            )
        }
    }

    @Test
    fun `a refresh request overtaken by a firmware stop is dropped`() = runTest {
        val controller = FakeRadioController()
        val target = "xAA:BB:CC:DD:EE:FF"
        controller.setDeviceAddress(target)
        val authorization = controller.beginFirmwareUpdate(target)
        controller.beforeGattCacheInvalidation = { controller.releaseForFirmwareUpdate(authorization) }

        controller.requestGattCacheInvalidationOnNextConnect(target)

        assertEquals("n", controller.selectedDeviceAddress)
        assertNull(controller.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a Bluetooth firmware restore arms the target refresh through its lifecycle`() = runTest {
        val controller = FakeRadioController()
        val target = "xAA:BB:CC:DD:EE:FF"
        val authorization = controller.beginFirmwareUpdate(target)
        controller.releaseForFirmwareUpdate(authorization)

        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))

        assertEquals(target, controller.selectedDeviceAddress)
        assertEquals(target, controller.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a TCP firmware restore leaves no refresh armed`() = runTest {
        val controller = FakeRadioController()
        val target = "t192.0.2.1"
        val authorization = controller.beginFirmwareUpdate(target)
        controller.releaseForFirmwareUpdate(authorization)

        assertTrue(controller.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = true))

        assertEquals(target, controller.selectedDeviceAddress)
        assertNull(controller.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `connected state admits a session only for a selected radio`() = runTest {
        for (deselection in listOf("", NO_DEVICE_SELECTED)) {
            val controller = FakeRadioController()
            var admitted = 0
            controller.onActiveSessionAdmitted = { admitted++ }

            controller.setDeviceAddress(deselection)
            controller.setConnectionState(ConnectionState.Connected)

            assertNull(controller.activeSession.value, "no session is admitted for $deselection")
            assertEquals(0L, controller.sessionGeneration.value)
            assertEquals(0, admitted)
        }

        val target = "xAA:BB:CC:DD:EE:FF"
        val controller = FakeRadioController()
        controller.setDeviceAddress(target)
        controller.setConnectionState(ConnectionState.Connected)

        assertEquals(target, controller.activeSession.value?.address)
        assertEquals(1L, controller.sessionGeneration.value)
    }
}
