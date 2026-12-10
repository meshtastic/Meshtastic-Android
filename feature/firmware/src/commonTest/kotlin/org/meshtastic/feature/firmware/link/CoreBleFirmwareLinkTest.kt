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
package org.meshtastic.feature.firmware.link

import com.juul.kable.NotConnectedException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.ble.BleDevice
import org.meshtastic.core.ble.BleScanStartException
import org.meshtastic.core.ble.BleScanStartFailureReason
import org.meshtastic.core.ble.BleScanner
import org.meshtastic.core.ble.BleWriteType
import org.meshtastic.core.ble.DisconnectReason
import org.meshtastic.core.testing.FakeBleConnection
import org.meshtastic.core.testing.FakeBleConnectionFactory
import org.meshtastic.core.testing.FakeBleDevice
import org.meshtastic.core.testing.FakeBleScanner
import org.meshtastic.feature.firmware.ota.link.FirmwareScanStartException
import org.meshtastic.feature.firmware.ota.link.LinkFailureKind
import org.meshtastic.feature.firmware.ota.link.LinkState
import org.meshtastic.feature.firmware.ota.link.LinkWriteType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class CoreBleFirmwareLinkTest {
    private val serviceUuid = Uuid.parse("00001530-1212-EFDE-1523-785FEABCD123")
    private val characteristic = Uuid.parse("00001532-1212-EFDE-1523-785FEABCD123")

    private fun connectionOf(fake: FakeBleConnection) =
        CoreBleFirmwareLink(FakeBleScanner(), FakeBleConnectionFactory(fake))
            .open(CoroutineScope(Dispatchers.Unconfined), "t")

    @Test
    fun `a link loss the platform reports is classified as a link loss and nothing else is`() {
        val connection = connectionOf(FakeBleConnection())

        assertEquals(LinkFailureKind.LinkLost, connection.classifyFailure(NotConnectedException("link gone")))
        assertEquals(LinkFailureKind.Other, connection.classifyFailure(IllegalStateException("write refused")))
    }

    @Test
    fun `a scan the platform will not start surfaces as the engine's scan-start failure with its cooldown`() = runTest {
        val refused =
            BleScanStartException(
                BleScanStartFailureReason.ScanningTooFrequently,
                RuntimeException("quota"),
                30.seconds,
            )
        val scanner =
            object : BleScanner {
                override fun scan(timeout: Duration, serviceUuid: Uuid?, address: String?): Flow<BleDevice> = flow {
                    throw refused
                }
            }

        val failure =
            assertFailsWith<FirmwareScanStartException> {
                CoreBleFirmwareLink(scanner, FakeBleConnectionFactory()).scan(serviceUuid, 1.seconds).toList()
            }

        assertEquals("ScanningTooFrequently", failure.reason)
        assertEquals(30.seconds, failure.retryAfter)
        assertSame(refused, failure.cause)
    }

    @Test
    fun `write types and the disconnect reason reach the engine as the platform stated them`() = runTest {
        val fake = FakeBleConnection()
        val connection = connectionOf(fake)

        connection.profile(serviceUuid) { service ->
            service.write(characteristic, byteArrayOf(1), LinkWriteType.WITHOUT_RESPONSE)
            service.write(characteristic, byteArrayOf(2), LinkWriteType.WITH_RESPONSE)
        }
        fake.simulateRemoteDisconnect(DisconnectReason.Timeout)

        assertEquals(
            listOf(BleWriteType.WITHOUT_RESPONSE, BleWriteType.WITH_RESPONSE),
            fake.service.writes.map { it.writeType },
        )
        assertEquals(LinkState.Disconnected("Timeout"), connection.currentState)
    }

    @Test
    fun `connecting a scanned peripheral hands the connection the device the scanner produced`() = runTest {
        val scanned = FakeBleDevice("34:B7:DA:62:18:C5")
        val scanner = FakeBleScanner().apply { emitDevice(scanned) }
        val fake = FakeBleConnection()
        val link = CoreBleFirmwareLink(scanner, FakeBleConnectionFactory(fake))

        val peripheral = link.scan(serviceUuid, 1.seconds).first()
        link.open(CoroutineScope(Dispatchers.Unconfined), "t").connectAndAwait(peripheral, 1.seconds)

        assertSame(scanned, fake.device)
    }
}
