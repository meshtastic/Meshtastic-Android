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
package org.meshtastic.core.service

import org.meshtastic.core.model.MqttConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MqttProxyWakeLockPolicyTest {

    @Test
    fun `a live broker connection holds the lock`() {
        assertNull(MqttConnectionState.Connected.proxyWakeLockReleaseDelayMs())
        assertNull(MqttConnectionState.SubscriptionRefused(emptyMap(), granted = 1).proxyWakeLockReleaseDelayMs())
    }

    @Test
    fun `a stopped proxy releases the lock at once`() {
        assertEquals(0L, MqttConnectionState.Inactive.proxyWakeLockReleaseDelayMs())
    }

    @Test
    fun `a lost broker connection releases the lock after two minutes`() {
        assertEquals(120_000L, MqttConnectionState.Reconnecting(attempt = 3).proxyWakeLockReleaseDelayMs())
        assertEquals(120_000L, MqttConnectionState.Disconnected.Idle.proxyWakeLockReleaseDelayMs())
        assertEquals(120_000L, MqttConnectionState.Connecting.proxyWakeLockReleaseDelayMs())
    }
}
