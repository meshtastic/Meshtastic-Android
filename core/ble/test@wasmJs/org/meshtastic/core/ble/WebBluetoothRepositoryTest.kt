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
package org.meshtastic.core.ble

import kotlin.js.JsAny
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The test drives the browser's answer through both of its states and asserts pinned state, so the repository's
 * constructor probe and [WebBluetoothRepository.refreshState] are both demonstrated against a known answer. The
 * injected own property is removed, or the captured prior descriptor restored, in `finally`.
 */
class WebBluetoothRepositoryTest {
    @Test
    fun `a repository reports the browser's answer from construction and refresh follows the live probe`() {
        val prior = captureOwnBluetoothDescriptor()
        try {
            defineNavigatorBluetooth()
            val exposed = WebBluetoothRepository()

            assertEquals(BluetoothState(hasPermissions = true, enabled = true), exposed.state.value)
            assertTrue(exposed.isSupported, "an exposed browser supports Bluetooth LE")

            // Absence is forced by shadowing the own property with undefined: deleting would let a prototype's
            // answer leak back through, so the probe must meet an own property it cannot treat as usable.
            undefineNavigatorBluetooth()
            val absent = WebBluetoothRepository()

            assertEquals(BluetoothState(), absent.state.value, "the constructor probe reads the absent browser")
            assertFalse(absent.isSupported, "an absent `navigator.bluetooth` can never carry a BLE transport")

            exposed.refreshState()

            assertEquals(
                BluetoothState(),
                exposed.state.value,
                "a refresh follows the browser's live answer, not a frozen one",
            )
            assertFalse(
                exposed.isSupported,
                "isSupported reads the browser live, not the answer captured at construction",
            )
        } finally {
            restoreOwnBluetoothDescriptor(prior)
        }
    }
}

/** Captures any own `navigator.bluetooth` property descriptor so the test can restore exactly what it found. */
private fun captureOwnBluetoothDescriptor(): JsAny? = js("Object.getOwnPropertyDescriptor(navigator, 'bluetooth')")

/** Adds an own, configurable `navigator.bluetooth` whose value is usable, whatever the prototype may say. */
private fun defineNavigatorBluetooth(): Unit =
    js("Object.defineProperty(navigator, 'bluetooth', { value: {}, writable: true, configurable: true })")

/** Shadows `navigator.bluetooth` with an own property whose value is undefined, so the probe reports absent. */
private fun undefineNavigatorBluetooth(): Unit =
    js("Object.defineProperty(navigator, 'bluetooth', { value: undefined, configurable: true })")

/** Restores the captured own descriptor, or removes the injected property when there was none before the test. */
private fun restoreOwnBluetoothDescriptor(descriptor: JsAny?): Unit = js(
    "descriptor == null ? delete navigator.bluetooth : " +
        "Object.defineProperty(navigator, 'bluetooth', descriptor)",
)
