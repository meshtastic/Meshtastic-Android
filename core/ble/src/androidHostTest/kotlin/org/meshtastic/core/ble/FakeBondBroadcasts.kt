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

/** In-memory [BondBroadcasts] that records registrations and delivers events by hand. */
internal class FakeBondBroadcasts(var connectPermissionGranted: Boolean = true, private val sdk: String = "36") :
    BondBroadcasts {
    class Registration(val actions: List<String>, val onEvent: (BondEvent) -> Unit) {
        var closed = false
    }

    val registrations = mutableListOf<Registration>()

    val active: List<Registration>
        get() = registrations.filter { !it.closed }

    override fun sdkLabel(): String = sdk

    override fun hasConnectPermission(): Boolean = connectPermissionGranted

    override fun register(actions: List<String>, onEvent: (BondEvent) -> Unit): AutoCloseable {
        val registration = Registration(actions, onEvent)
        registrations += registration
        return AutoCloseable { registration.closed = true }
    }

    fun deliver(event: BondEvent) {
        active.forEach { it.onEvent(event) }
    }
}
