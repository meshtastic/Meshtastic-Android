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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.meshtastic.core.ble.BleConnection
import org.meshtastic.core.ble.BleConnectionFactory
import org.meshtastic.core.ble.BleConnectionState
import org.meshtastic.core.ble.BleDevice
import org.meshtastic.core.ble.BleScanStartException
import org.meshtastic.core.ble.BleScanner
import org.meshtastic.core.ble.BleService
import org.meshtastic.core.ble.BleWriteType
import org.meshtastic.core.ble.MeshtasticBleDevice
import org.meshtastic.core.ble.classifyBleFailure
import org.meshtastic.core.model.TransportFailureKind
import org.meshtastic.feature.firmware.ota.link.FirmwareLink
import org.meshtastic.feature.firmware.ota.link.FirmwareScanStartException
import org.meshtastic.feature.firmware.ota.link.LinkConnection
import org.meshtastic.feature.firmware.ota.link.LinkFailureKind
import org.meshtastic.feature.firmware.ota.link.LinkPeripheral
import org.meshtastic.feature.firmware.ota.link.LinkService
import org.meshtastic.feature.firmware.ota.link.LinkState
import org.meshtastic.feature.firmware.ota.link.LinkWriteType
import kotlin.time.Duration
import kotlin.uuid.Uuid

/** The firmware update engine's [FirmwareLink], backed by the app's `core.ble` scanner and connections. */
class CoreBleFirmwareLink(private val scanner: BleScanner, private val connectionFactory: BleConnectionFactory) :
    FirmwareLink {
    override fun scan(serviceUuid: Uuid, timeout: Duration): Flow<LinkPeripheral> = scanner
        .scan(timeout = timeout, serviceUuid = serviceUuid)
        .map<BleDevice, LinkPeripheral> { CoreBlePeripheral(it) }
        .catch { error -> throw (error as? BleScanStartException)?.toFirmwareException() ?: error }

    override fun open(scope: CoroutineScope, tag: String): LinkConnection =
        CoreBleLinkConnection(connectionFactory.create(scope, tag))
}

internal class CoreBlePeripheral(val device: BleDevice) : LinkPeripheral {
    override val address: String
        get() = device.address

    override val name: String?
        get() = device.name
}

internal class CoreBleLinkConnection(private val connection: BleConnection) : LinkConnection {
    override val currentState: LinkState
        get() = connection.connectionState.value.toLinkState()

    override val connectionState: Flow<LinkState> = connection.connectionState.map { it.toLinkState() }

    override suspend fun connectAndAwait(peripheral: LinkPeripheral, timeout: Duration): LinkState {
        val device = (peripheral as? CoreBlePeripheral)?.device ?: MeshtasticBleDevice(peripheral.address)
        return connection.connectAndAwait(device, timeout).toLinkState()
    }

    override suspend fun connectAndAwait(address: String, timeout: Duration): LinkState =
        connection.connectAndAwait(MeshtasticBleDevice(address), timeout).toLinkState()

    override suspend fun disconnect() = connection.disconnect()

    override suspend fun <T> profile(
        serviceUuid: Uuid,
        timeout: Duration,
        setup: suspend CoroutineScope.(LinkService) -> T,
    ): T = connection.profile(serviceUuid, timeout) { service -> setup(CoreBleLinkService(service)) }

    override fun maximumWriteValueLength(writeType: LinkWriteType): Int? =
        connection.maximumWriteValueLength(writeType.toBleWriteType())

    override fun requestHighConnectionPriority(): Boolean = connection.requestHighConnectionPriority()

    override fun invalidateServiceCache(): Boolean = connection.invalidateServiceCache()

    override fun classifyFailure(error: Throwable): LinkFailureKind =
        if (error.classifyBleFailure().kind == TransportFailureKind.LinkLost) {
            LinkFailureKind.LinkLost
        } else {
            LinkFailureKind.Other
        }
}

internal class CoreBleLinkService(private val service: BleService) : LinkService {
    override fun hasCharacteristic(characteristic: Uuid): Boolean =
        service.hasCharacteristic(service.characteristic(characteristic))

    override fun discoveredCharacteristicUuids(): List<Uuid> = service.discoveredCharacteristicUuids()

    override fun observe(characteristic: Uuid): Flow<ByteArray> =
        service.observe(service.characteristic(characteristic))

    override fun observe(characteristic: Uuid, onSubscription: suspend () -> Unit): Flow<ByteArray> =
        service.observe(service.characteristic(characteristic), onSubscription)

    override suspend fun read(characteristic: Uuid): ByteArray = service.read(service.characteristic(characteristic))

    override suspend fun write(characteristic: Uuid, data: ByteArray, writeType: LinkWriteType) =
        service.write(service.characteristic(characteristic), data, writeType.toBleWriteType())
}

internal fun BleConnectionState.toLinkState(): LinkState = when (this) {
    is BleConnectionState.Disconnected -> LinkState.Disconnected(reason.toString())
    BleConnectionState.Connecting -> LinkState.Connecting
    BleConnectionState.Connected -> LinkState.Connected
    BleConnectionState.Disconnecting -> LinkState.Disconnecting
}

internal fun LinkWriteType.toBleWriteType(): BleWriteType = when (this) {
    LinkWriteType.WITH_RESPONSE -> BleWriteType.WITH_RESPONSE
    LinkWriteType.WITHOUT_RESPONSE -> BleWriteType.WITHOUT_RESPONSE
}

internal fun BleScanStartException.toFirmwareException() =
    FirmwareScanStartException(reason.name, retryAfter, message, this)
