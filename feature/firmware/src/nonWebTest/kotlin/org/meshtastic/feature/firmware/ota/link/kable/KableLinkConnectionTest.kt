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
package org.meshtastic.feature.firmware.ota.link.kable

import com.juul.kable.Advertisement
import com.juul.kable.NotConnectedException
import com.juul.kable.WriteType
import dev.mokkery.MockMode
import dev.mokkery.mock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.feature.firmware.ota.link.LinkState
import org.meshtastic.feature.firmware.ota.link.LinkWriteType
import org.meshtastic.sdk.LogSink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class KableLinkConnectionTest {
    private val serviceUuid = Uuid.parse("00001530-1212-EFDE-1523-785FEABCD123")
    private val address = "34:B7:DA:62:18:C5"
    private val setup = RecordingLinkSetup()
    private val requests = mutableListOf<PeripheralRequest>()
    private val autoConnectAtConnect = mutableListOf<Boolean>()

    private fun TestScope.connectionTo(
        peripheral: FakePeripheral,
        scope: CoroutineScope = backgroundScope,
    ): KableLinkConnection {
        peripheral.onConnect = { autoConnectAtConnect += requests.last().autoConnect() }
        return KableLinkConnection(
            scope = scope,
            setup = setup,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            log = LogSink.Silent,
            newPeripheral = { address, advertisement, autoConnect ->
                requests += PeripheralRequest(address, advertisement, autoConnect)
                peripheral
            },
        )
    }

    private fun scanned(advertisement: Advertisement?) = KableLinkPeripheral(address, "Meshtastic", advertisement)

    @Test
    fun `connecting a scanned peripheral builds the Kable peripheral from the advertisement that was seen`() = runTest {
        val advertisement: Advertisement = mock(MockMode.autofill)
        val connection = connectionTo(FakePeripheral())

        connection.connectAndAwait(scanned(advertisement), 5.seconds)

        assertSame(advertisement, requests.single().advertisement)
    }

    @Test
    fun `connecting by address builds an address-only peripheral that starts on autoConnect`() = runTest {
        val connection = connectionTo(FakePeripheral())

        connection.connectAndAwait(address, 5.seconds)

        val request = requests.single()
        assertEquals(address, request.address)
        assertNull(request.advertisement)
        assertEquals(listOf(true), autoConnectAtConnect)
    }

    @Test
    fun `a failed direct connect falls back to autoConnect and connects`() = runTest {
        val peripheral = FakePeripheral(failConnects = 1)
        val connection = connectionTo(peripheral)

        val result = connection.connectAndAwait(scanned(mock(MockMode.autofill)), 30.seconds)

        assertEquals(LinkState.Connected, result)
        assertEquals(2, peripheral.connectCalls)
        assertEquals(listOf(false, true), autoConnectAtConnect)
    }

    @Test
    fun `a direct connect is attempted without autoConnect`() = runTest {
        val connection = connectionTo(FakePeripheral())

        connection.connectAndAwait(scanned(mock(MockMode.autofill)), 30.seconds)

        assertEquals(listOf(false), autoConnectAtConnect)
    }

    @Test
    fun `a connect that fails on both attempts reports a failed connection`() = runTest {
        val peripheral = FakePeripheral(failConnects = 2)
        val connection = connectionTo(peripheral)

        val result = connection.connectAndAwait(scanned(mock(MockMode.autofill)), 30.seconds)

        assertEquals(LinkState.Disconnected("ConnectionFailed"), result)
        assertEquals(LinkState.Disconnected("ConnectionFailed"), connection.currentState)
        assertEquals(2, peripheral.connectCalls)
    }

    @Test
    fun `an open connection tells the host which peripheral it owns and disconnecting releases it`() = runTest {
        val peripheral = FakePeripheral()
        val connection = connectionTo(peripheral)

        connection.connectAndAwait(address, 5.seconds)
        val (openedPeripheral, openedAddress) = setup.opened.single()
        assertSame(peripheral, openedPeripheral)
        assertEquals(address, openedAddress)

        connection.disconnect()

        assertSame(peripheral, setup.closed.single())
        assertEquals(LinkState.Disconnected("LocalDisconnect"), connection.currentState)
    }

    @Test
    fun `a connection scope that dies during profile setup fails with a lost link`() = runTest {
        val peripheral = FakePeripheral()
        val connection = connectionTo(peripheral)
        connection.connectAndAwait(address, 5.seconds)

        backgroundScope.launch {
            delay(1.seconds)
            peripheral.scope.cancel()
        }

        val failure =
            assertFailsWith<NotConnectedException> { connection.profile<Unit>(serviceUuid) { awaitCancellation() } }

        assertEquals(
            org.meshtastic.feature.firmware.ota.link.LinkFailureKind.LinkLost,
            connection.classifyFailure(failure),
        )
    }

    @Test
    fun `write types reach Kable as the engine stated them`() = runTest {
        val peripheral = FakePeripheral()
        val connection = connectionTo(peripheral)
        connection.connectAndAwait(address, 5.seconds)
        val characteristic = Uuid.parse("00001532-1212-EFDE-1523-785FEABCD123")

        connection.profile(serviceUuid) { service ->
            service.write(characteristic, byteArrayOf(1), LinkWriteType.WITHOUT_RESPONSE)
            service.write(characteristic, byteArrayOf(2), LinkWriteType.WITH_RESPONSE)
        }

        assertEquals(listOf(WriteType.WithoutResponse, WriteType.WithResponse), peripheral.writes)
    }

    @Test
    fun `disconnecting ends the state forwarding before the peripheral reports its own disconnect`() = runTest {
        val peripheral = FakePeripheral()
        val connection =
            connectionTo(
                peripheral,
                CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            )
        connection.connectAndAwait(address, 5.seconds)
        val seen = mutableListOf<LinkState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { connection.connectionState.toList(seen) }

        connection.disconnect()

        assertEquals(listOf(LinkState.Connected, LinkState.Disconnected("LocalDisconnect")), seen)
    }

    @Test
    fun `profile setup waits until the peripheral has discovered its services`() = runTest {
        val peripheral = FakePeripheral(servicesDiscovered = false)
        val connection = connectionTo(peripheral)
        connection.connectAndAwait(address, 5.seconds)
        var setupRan = false

        backgroundScope.launch { connection.profile<Unit>(serviceUuid) { setupRan = true } }
        runCurrent()
        assertFalse(setupRan)

        peripheral.services.value = emptyList()
        runCurrent()
        assertTrue(setupRan)
    }

    @Test
    fun `a connect that outlasts its own timeout reports a timeout`() = runTest {
        val connection = connectionTo(FakePeripheral(hangConnect = true))

        val result = connection.connectAndAwait(address, 5.seconds)

        assertEquals(LinkState.Disconnected("Timeout"), result)
    }
}
