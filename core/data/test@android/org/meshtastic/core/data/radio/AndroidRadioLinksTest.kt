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
package org.meshtastic.core.data.radio

import android.app.Application
import android.hardware.usb.UsbDevice
import com.hoho.android.usbserial.driver.UsbSerialDriver
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import org.meshtastic.core.common.state.HiddenFeaturesUnlock
import org.meshtastic.core.network.repository.UsbRepository
import org.meshtastic.core.repository.TransportDisconnectReason
import org.meshtastic.core.testing.ble.FakeBluetoothRepository
import org.meshtastic.core.testing.network.FakeNetworkRepository
import org.meshtastic.core.testing.platform.FakeBuildConfigProvider
import org.meshtastic.sdk.MeshtasticException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AndroidRadioLinksTest {

    private val links =
        AndroidRadioLinks(
            application = Application(),
            buildConfigProvider = FakeBuildConfigProvider(isDebug = true),
            usbRepository = UnusedUsbRepository(),
            networkRepository = FakeNetworkRepository(),
            hiddenFeaturesUnlock = HiddenFeaturesUnlock(),
            bluetoothRepository = FakeBluetoothRepository(),
            pipeline = RadioSessionPipeline(unused(), unused(), unused()),
        )

    @Test
    fun `an opened BLE link classifies a wrapped scan registration refusal`() {
        val link = assertNotNull(links.open("xAA:BB:CC:DD:EE:FF", TestScope()))
        val refusal =
            MeshtasticException.Transport(
                "scan start failed",
                IllegalStateException("Failed to start scan as app cannot be registered"),
            )

        assertEquals(TransportDisconnectReason.BleScanRegistrationFailed, link.failureReason(refusal))
        assertNull(link.failureReason(MeshtasticException.Transport("open failed", RuntimeException("GATT 133"))))
    }
}

/** A USB bus this test never reaches: only the BLE link is opened here. */
private class UnusedUsbRepository : UsbRepository {
    override val isSupported: Boolean = false
    override val serialDevices = MutableStateFlow<Map<String, UsbSerialDriver>>(emptyMap())

    override fun requestPermission(device: UsbDevice): Flow<Boolean> = emptyFlow()

    override fun hasPermission(device: UsbDevice): Boolean = false

    override suspend fun pokeDtr(driver: UsbSerialDriver, holdMillis: Long): Boolean = false

    override fun refreshState() = Unit
}

/** A pipeline dependency this test never reaches: no link it opens runs its sessions. */
private fun <T> unused(): Lazy<T> = lazy { error("not used by this test") }
