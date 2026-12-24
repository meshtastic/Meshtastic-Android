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
package org.meshtastic.core.ble.niimbot

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.ble.BleCharacteristicInfo
import org.meshtastic.core.ble.BleServiceInfo
import org.meshtastic.core.testing.ble.FakeBleConnection
import org.meshtastic.core.testing.ble.FakeBleConnectionFactory
import org.meshtastic.core.testing.ble.FakeBleDevice
import org.meshtastic.core.testing.ble.FakeBleScanner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** Expected bytes, UUIDs and rates are the ones other projects measured on a CTP-500, not a run of this code. */
@OptIn(ExperimentalCoroutinesApi::class)
class Ctp500Test {
    private val uart = Uuid.parse("49535343-fe7d-4ae5-8fa9-9fafd205e455")
    private val write = Uuid.parse("49535343-8841-43f4-a8d4-ecbe34729bb3")
    private val decoy = Uuid.parse("49535343-1e4d-4bd9-ba61-23c647249616")
    private val device = FakeBleDevice("AA:BB:CC:DD:EE:FF", name = "CorePrint-85A8")

    // The decoy is what the Niimbot channel rule would pick.
    private val connection =
        FakeBleConnection().apply {
            discoveredServices =
                listOf(
                    BleServiceInfo(
                        uart,
                        listOf(BleCharacteristicInfo(decoy, notifies = true, writesWithoutResponse = true)),
                    ),
                )
            maxWriteValueLength = 244
        }

    @Test
    fun `a job is one raster with 16-bit little-endian sizes and the bitmap's rows in order`() {
        val bitmap = LabelBitmap(width = 384, height = 300)
        bitmap.setInk(x = 0, y = 0)
        bitmap.setInk(x = 9, y = 299)

        val job = ctp500Job(bitmap)

        // 48 bytes per row and 300 rows, 0x012c.
        assertEquals("1b401d49f00f1d76300030002c01", job.copyOf(14).toHexString())
        val rows = job.copyOfRange(14, 14 + 48 * 300)
        val inked = rows.indices.filter { rows[it] != 0.toByte() }.associateWith { rows[it].toUByte().toInt() }
        assertEquals(mapOf(0 to 0x80, 299 * 48 + 1 to 0x40), inked)
        assertEquals("0a0a0a0a", job.copyOfRange(14 + 48 * 300, job.size).toHexString())
    }

    @Test
    fun `a CTP-500 gets the whole job on its UART no faster than it prints`() = runTest {
        val printer = NiimbotPrinter(FakeBleScanner(), FakeBleConnectionFactory(connection), backgroundScope)
        val bitmap = LabelBitmap(width = 384, height = 236)
        val sentAt = mutableListOf<Long>()
        connection.service.beforeWrite = { _, _ -> sentAt += currentTime }

        printer.connect(device)
        printer.print(bitmap)

        val writes = connection.service.writes
        assertEquals(setOf(write), writes.map { it.characteristic.uuid }.toSet())
        assertEquals(ctp500Job(bitmap).toHexString(), writes.joinToString("") { it.data.toHexString() })
        assertEquals(180, writes.maxOf { it.data.size })
        // 40 ms per 180 bytes garbled the print and 70 ms was clean.
        assertTrue(sentAt.zipWithNext().all { (before, after) -> after - before >= 70 })
        // The sheet may close once print returns, which drops what is not on paper: 11346 bytes at 2 KB/s.
        assertTrue(currentTime >= 11_346 * 1000L / 2048)
    }

    @Test
    fun `a printer with a CTP-500's name but not its UART is reported as unsupported`() = runTest {
        connection.discoveredServices =
            listOf(BleServiceInfo(Uuid.parse("0000ae30-0000-1000-8000-00805f9b34fb"), emptyList()))
        val printer = NiimbotPrinter(FakeBleScanner(), FakeBleConnectionFactory(connection), backgroundScope)

        assertFailsWith<NiimbotException.Unsupported> { printer.connect(device) }
    }
}
