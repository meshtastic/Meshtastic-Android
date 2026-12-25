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

import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** The CTP-500's serial-over-BLE service (Microchip's Transparent UART), and the characteristic that takes the job. */
internal val CTP500_CHANNEL =
    NiimbotChannel(
        service = Uuid.parse("49535343-fe7d-4ae5-8fa9-9fafd205e455"),
        characteristic = Uuid.parse("49535343-8841-43f4-a8d4-ecbe34729bb3"),
    )

// "ESC @" resets the printer, then `1D 49 F0 n` sets the darkness.
private val START = byteArrayOf(0x1B, 0x40, 0x1D, 0x49, 0xF0.toByte(), 0x0F)

// "GS v 0", then bytes per row and rows, both 16-bit little-endian.
private val RASTER = byteArrayOf(0x1D, 0x76, 0x30, 0x00)

// Four line feeds, which bring the label past the tear bar.
private val FEED = ByteArray(size = 4) { 0x0A }

private const val BYTE_SHIFT = 8
private const val MAX_WRITE = 180
private const val MILLIS_PER_SECOND = 1000L

// The printer has no flow control over BLE and garbles a job sent faster than its head prints. Rates from one
// CTP500BL, in Dejniel/TiMini-Print#52: 180 bytes every 70 ms prints clean.
private const val SEND_BYTES_PER_SECOND = 2571L
private const val PRINT_BYTES_PER_SECOND = 2048L
private val PRINT_MARGIN = 1.seconds

/** The ESC/POS job that prints [bitmap], whose rows are already packed the way the CTP-500 reads them. */
internal fun ctp500Job(bitmap: LabelBitmap): ByteArray {
    val size = listOf(bitmap.bytesPerRow, bitmap.height).flatMap { listOf(it.toByte(), (it shr BYTE_SHIFT).toByte()) }
    val rows = ByteArray(bitmap.bytesPerRow * bitmap.height)
    for (y in 0 until bitmap.height) bitmap.row(y).copyInto(rows, destinationOffset = y * bitmap.bytesPerRow)
    return START + RASTER + size.toByteArray() + rows + FEED
}

/**
 * Sends [bitmap] through [write] in pieces of at most [writeLength] bytes, and returns once it should be on paper. The
 * CTP-500 never says a print is done, and drops what it has not printed yet when the link closes.
 */
internal suspend fun printOnCtp500(bitmap: LabelBitmap, writeLength: Int, write: suspend (ByteArray) -> Unit) {
    val job = ctp500Job(bitmap)
    val piece = minOf(writeLength, MAX_WRITE)
    for (offset in job.indices step piece) {
        val bytes = job.copyOfRange(offset, minOf(offset + piece, job.size))
        write(bytes)
        delay((bytes.size * MILLIS_PER_SECOND / SEND_BYTES_PER_SECOND).milliseconds)
    }
    val printing = job.size * MILLIS_PER_SECOND / PRINT_BYTES_PER_SECOND
    val sending = job.size * MILLIS_PER_SECOND / SEND_BYTES_PER_SECOND
    delay((printing - sending).milliseconds + PRINT_MARGIN)
}
