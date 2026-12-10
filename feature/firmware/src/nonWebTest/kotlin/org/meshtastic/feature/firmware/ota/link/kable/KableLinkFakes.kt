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
import com.juul.kable.Characteristic
import com.juul.kable.Descriptor
import com.juul.kable.DiscoveredService
import com.juul.kable.ExperimentalKableApi
import com.juul.kable.Identifier
import com.juul.kable.ManufacturerData
import com.juul.kable.Peripheral
import com.juul.kable.PeripheralBuilder
import com.juul.kable.ScannerBuilder
import com.juul.kable.State
import com.juul.kable.WriteType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.time.Duration
import kotlin.uuid.Uuid

/** A peripheral whose first [failConnects] connect calls throw; later ones leave it Connected. */
@OptIn(ExperimentalKableApi::class)
internal class FakePeripheral(
    private var failConnects: Int = 0,
    servicesDiscovered: Boolean = true,
    private val hangConnect: Boolean = false,
    private val maxWriteLength: Int = 244,
) : Peripheral {
    override val scope = CoroutineScope(Job())
    override val state = MutableStateFlow<State>(State.Disconnected())
    override val identifier: Identifier
        get() = error("not read")

    override val name: String? = null
    override val services = MutableStateFlow<List<DiscoveredService>?>(if (servicesDiscovered) emptyList() else null)
    var connectCalls = 0
        private set

    /** Runs at the start of every connect, so a test can read what the link had configured at that moment. */
    var onConnect: () -> Unit = {}

    override suspend fun connect(): CoroutineScope {
        connectCalls++
        onConnect()
        if (hangConnect) awaitCancellation()
        if (failConnects > 0) {
            failConnects--
            throw IllegalStateException("connect failed")
        }
        state.value = State.Connected(scope)
        return scope
    }

    override suspend fun disconnect() {
        state.value = State.Disconnected()
    }

    override suspend fun maximumWriteValueLengthForType(writeType: WriteType): Int = maxWriteLength

    override suspend fun rssi(): Int = 0

    override suspend fun read(characteristic: Characteristic): ByteArray = ByteArray(0)

    val writes = mutableListOf<WriteType>()

    override suspend fun write(characteristic: Characteristic, data: ByteArray, writeType: WriteType) {
        writes += writeType
    }

    override suspend fun read(descriptor: Descriptor): ByteArray = ByteArray(0)

    override suspend fun write(descriptor: Descriptor, data: ByteArray) = Unit

    override fun observe(characteristic: Characteristic, onSubscription: suspend () -> Unit): Flow<ByteArray> =
        emptyFlow()

    override fun close() = scope.cancel()
}

/** Records what the link asks of its host; the Kable builders it would configure are never built here. */
internal class RecordingLinkSetup : KableLinkSetup {
    val opened = mutableListOf<Pair<Peripheral, String>>()
    val closed = mutableListOf<Peripheral>()

    override fun configureScanner(builder: ScannerBuilder) = Unit

    override fun configurePeripheral(builder: PeripheralBuilder, address: String, autoConnect: () -> Boolean) = Unit

    override fun connectionOpened(peripheral: Peripheral, address: String) {
        opened += peripheral to address
    }

    override fun connectionClosed(peripheral: Peripheral) {
        closed += peripheral
    }

    override fun scanStartCause(reason: ScanStartReason, cause: Throwable, retryAfter: Duration?): Throwable =
        HostScanFailure(reason, cause)

    override fun bluetoothUnsupported(error: IllegalStateException): Throwable? = null
}

internal class HostScanFailure(val reason: ScanStartReason, cause: Throwable) :
    IllegalStateException("host: ${reason.name}", cause)

/** What the peripheral factory was asked for on one connect. */
internal class PeripheralRequest(val address: String, val advertisement: Advertisement?, val autoConnect: () -> Boolean)

/** An advertisement the link only passes through, so only its identity matters. */
internal class FakeAdvertisement : Advertisement {
    override val identifier: Identifier
        get() = error("not read")

    override val name: String? = null
    override val peripheralName: String? = null
    override val isConnectable: Boolean? = null
    override val rssi: Int = 0
    override val txPower: Int? = null
    override val uuids: List<Uuid> = emptyList()
    override val manufacturerData: ManufacturerData? = null

    override fun serviceData(uuid: Uuid): ByteArray? = null

    override fun manufacturerData(companyIdentifierCode: Int): ByteArray? = null
}
