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
package org.meshtastic.feature.connections.model

import org.meshtastic.core.ble.addressOnlyBleDevice
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.testing.ble.FakeBleDevice
import kotlin.test.Test
import kotlin.test.assertEquals

class DeviceListEntryTest {
    @Test
    fun mock_uses_interface_id_prefix() {
        val entry = DeviceListEntry.Mock(name = "Test")

        assertEquals(InterfaceId.MOCK.id.toString(), entry.fullAddress)
    }

    @Test
    fun replay_uses_interface_id_prefix() {
        val entry = DeviceListEntry.Replay(name = "Test")

        assertEquals(InterfaceId.REPLAY.id.toString(), entry.fullAddress)
    }

    @Test
    fun ble_entry_displays_colon_mac_for_bluez_path_but_connects_by_raw_identifier() {
        val raw = """{"path":"/org/bluez/hci0/dev_ED_D2_65_9A_10_F7"}"""
        val entry = DeviceListEntry.Ble(addressOnlyBleDevice(raw))

        assertEquals("ED:D2:65:9A:10:F7", entry.displayAddress)
        assertEquals("unnamed-ED:D2:65:9A:10:F7", entry.name)
        assertEquals("x" + raw, entry.fullAddress)
    }

    @Test
    fun ble_entry_uses_fallback_for_blank_device_name() {
        val entry = DeviceListEntry.Ble(FakeBleDevice(address = "AA:BB:CC:DD:EE:FF", name = "   "))

        assertEquals("unnamed-AA:BB:CC:DD:EE:FF", entry.name)
    }

    @Test
    fun tcp_entry_displays_host_and_port_unchanged() {
        val entry = DeviceListEntry.Tcp(name = "n", fullAddress = "tnode-1.local:4403")

        assertEquals("node-1.local:4403", entry.displayAddress)
    }
}
