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

import com.juul.kable.GattStatusException
import com.juul.kable.NotConnectedException
import com.juul.kable.State
import kotlinx.coroutines.test.TestScope
import org.meshtastic.feature.firmware.ota.link.LinkFailureKind
import org.meshtastic.feature.firmware.ota.link.LinkState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KableLinkMappingTest {
    @Test
    fun `connecting connected and disconnecting states map to their link states`() {
        assertEquals(LinkState.Connecting, State.Connecting.Bluetooth.toLinkState(hasStartedConnecting = false))
        assertEquals(LinkState.Connected, State.Connected(TestScope()).toLinkState(hasStartedConnecting = true))
        assertEquals(LinkState.Disconnecting, State.Disconnecting.toLinkState(hasStartedConnecting = true))
    }

    @Test
    fun `the Disconnected a state flow emits on subscription is ignored until a connect starts`() {
        assertNull(State.Disconnected(status = null).toLinkState(hasStartedConnecting = false))
    }

    @Test
    fun `a disconnect after connecting started carries its reason text`() {
        assertEquals(
            LinkState.Disconnected("Timeout"),
            State.Disconnected(State.Disconnected.Status.Timeout).toLinkState(hasStartedConnecting = true),
        )
    }

    @Test
    fun `each disconnect status reads as the reason text the engine logs`() {
        val reasons =
            mapOf(
                null to "Unknown",
                State.Disconnected.Status.CentralDisconnected to "LocalDisconnect",
                State.Disconnected.Status.PeripheralDisconnected to "RemoteDisconnect",
                State.Disconnected.Status.Failed to "ConnectionFailed",
                State.Disconnected.Status.L2CapFailure to "ConnectionFailed",
                State.Disconnected.Status.ConnectionLimitReached to "ConnectionFailed",
                State.Disconnected.Status.UnknownDevice to "ConnectionFailed",
                State.Disconnected.Status.Timeout to "Timeout",
                State.Disconnected.Status.LinkManagerProtocolTimeout to "Timeout",
                State.Disconnected.Status.Cancelled to "Cancelled",
                State.Disconnected.Status.EncryptionTimedOut to "EncryptionFailed",
                State.Disconnected.Status.Unknown(status = 42) to "PlatformSpecific(code=42)",
            )

        reasons.forEach { (status, text) -> assertEquals(text, status.toDisconnectReasonText(), "$status") }
    }

    @Test
    fun `a lost link is a link loss`() {
        assertEquals(LinkFailureKind.LinkLost, classifyLinkFailure(NotConnectedException("link gone")))
    }

    @Test
    fun `a failure that says nothing about the link is not a link loss`() {
        assertEquals(LinkFailureKind.Other, classifyLinkFailure(IllegalStateException("write refused")))
    }

    @Test
    fun `GATT link terminations are link losses`() {
        listOf(19, 22, 34).forEach { status ->
            assertEquals(
                LinkFailureKind.LinkLost,
                classifyLinkFailure(GattStatusException(message = "link", status = status)),
                "status $status",
            )
        }
    }

    @Test
    fun `a GATT status that is not a link termination is not a link loss`() {
        listOf(5, 8, 15, 62, 133, 137, 147).forEach { status ->
            assertEquals(
                LinkFailureKind.Other,
                classifyLinkFailure(GattStatusException(message = "link", status = status)),
                "status $status",
            )
        }
    }

    @Test
    fun `a supervision timeout deeper in the chain outranks a link loss`() {
        val outOfRange = GattStatusException(message = "supervision", status = 8)

        assertEquals(
            LinkFailureKind.Other,
            classifyLinkFailure(GattStatusException(message = "dropped", cause = outOfRange, status = 19)),
        )
    }

    @Test
    fun `a link loss wrapped in an unrelated failure is still a link loss`() {
        val wrapped = RuntimeException("write failed", NotConnectedException("link gone"))

        assertEquals(LinkFailureKind.LinkLost, classifyLinkFailure(wrapped))
    }

    @Test
    fun `a missing Bluetooth adapter outranks a link loss`() {
        val unsupported = IllegalStateException("Bluetooth not supported", NotConnectedException("link gone"))

        assertEquals(LinkFailureKind.Other, classifyLinkFailure(unsupported))
    }
}
