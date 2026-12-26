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

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.meshtastic.core.model.MqttConnectionState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class MqttProxyWakeLockTest {

    private val state = MutableStateFlow<MqttConnectionState>(MqttConnectionState.Inactive)
    private var held = false

    private fun TestScope.drive() {
        backgroundScope.launch {
            state.driveProxyWakeLock(testTimeSource, start = { held = true }, stop = { held = false })
        }
        runCurrent()
    }

    private fun TestScope.enter(next: MqttConnectionState, stay: Duration = Duration.ZERO) {
        state.value = next
        runCurrent()
        advanceTimeBy(stay)
        runCurrent()
    }

    @Test
    fun `the lock is held for hours of broker connection and dropped when the proxy stops`() = runTest {
        drive()

        enter(MqttConnectionState.Connected, stay = 5.hours)
        assertTrue(held)

        enter(MqttConnectionState.Inactive)
        assertFalse(held)
    }

    @Test
    fun `a first connect gets the lock for two minutes`() = runTest {
        drive()

        enter(MqttConnectionState.Connecting, stay = 119.seconds)
        assertTrue(held)

        advanceTimeBy(2.seconds)
        assertFalse(held)
    }

    @Test
    fun `failed attempts do not extend the two minutes a lost connection gets`() = runTest {
        drive()
        enter(MqttConnectionState.Connected, stay = 1.hours)

        enter(MqttConnectionState.Reconnecting(attempt = 0), stay = 50.seconds)
        enter(MqttConnectionState.Reconnecting(attempt = 1, lastError = "unreachable"), stay = 50.seconds)
        assertTrue(held)

        enter(MqttConnectionState.Disconnected("unreachable"), stay = 21.seconds)
        assertFalse(held)
    }

    @Test
    fun `a broker that drops every connection does not hold the lock between attempts`() = runTest {
        drive()
        repeat(10) {
            enter(MqttConnectionState.Connected, stay = 10.seconds)
            enter(MqttConnectionState.Reconnecting(), stay = 10.seconds)
        }

        assertFalse(held)
    }

    @Test
    fun `a connection that comes back after the grace holds the lock and earns a new grace`() = runTest {
        drive()
        enter(MqttConnectionState.Connected, stay = 1.hours)
        enter(MqttConnectionState.Reconnecting(), stay = 10.minutes)
        assertFalse(held)

        enter(MqttConnectionState.Connected, stay = 1.hours)
        assertTrue(held)

        enter(MqttConnectionState.Reconnecting(), stay = 119.seconds)
        assertTrue(held)
    }
}
