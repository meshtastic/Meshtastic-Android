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
package org.meshtastic.core.data.radio.sim

import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.ToRadio
import org.meshtastic.sdk.Frame
import org.meshtastic.sdk.TransportIdentity
import org.meshtastic.sdk.WireFraming
import kotlin.test.Test
import kotlin.test.assertEquals

class VirtualRadioLinkFrameLimitTest {

    private class RecordingLink : VirtualRadioLink() {
        override val identity = TransportIdentity("test:frame-limit")
        val requests = mutableListOf<ToRadio>()

        override suspend fun connect() = connected()

        override suspend fun disconnect() = disconnected()

        override fun respond(request: ToRadio) {
            requests += request
        }
    }

    @Test
    fun `a 512 byte ToRadio frame is delivered and a 513 byte frame is dropped`() = runTest {
        val link = RecordingLink()
        link.connect()
        val atLimit = toRadioOfPayloadSize(512)
        val overLimit = toRadioOfPayloadSize(513)

        link.send(framed(ToRadio.ADAPTER.encode(overLimit)))
        assertEquals(emptyList<ToRadio>(), link.requests)

        link.send(framed(ToRadio.ADAPTER.encode(atLimit)))
        assertEquals(listOf(atLimit), link.requests)
    }

    private fun toRadioOfPayloadSize(size: Int): ToRadio {
        for (dataBytes in 0..size) {
            val candidate =
                ToRadio.Builder()
                    .also { wb ->
                        wb.packet =
                            MeshPacket.Builder()
                                .also { pb ->
                                    pb.decoded = Data.Builder().also { db -> db.payload = payloadOf(dataBytes) }.build()
                                }
                                .build()
                    }
                    .build()
            if (ToRadio.ADAPTER.encode(candidate).size == size) return candidate
        }
        error("No ToRadio encodes to $size bytes")
    }

    private fun payloadOf(size: Int) = ByteArray(size).toByteString()

    private fun framed(payload: ByteArray) = Frame(
        Buffer()
            .writeByte(WireFraming.MAGIC_0.toInt())
            .writeByte(WireFraming.MAGIC_1.toInt())
            .writeShort(payload.size)
            .write(payload)
            .readByteString(),
    )
}
