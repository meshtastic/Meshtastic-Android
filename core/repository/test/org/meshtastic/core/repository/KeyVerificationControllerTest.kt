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
package org.meshtastic.core.repository

import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.testing.radio.FakeKeyVerifier
import org.meshtastic.core.testing.radio.keyVerificationControllerFor
import org.meshtastic.sdk.KeyVerificationOutcome
import org.meshtastic.sdk.KeyVerificationPeer
import org.meshtastic.sdk.KeyVerificationState
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.NumberCheck
import kotlin.test.Test
import kotlin.test.assertEquals

class KeyVerificationControllerTest {

    private val peer = KeyVerificationPeer(NodeId(2), "Peer")

    @Test
    fun `with requests held back only a verification this side starts is shown`() = runTest {
        val verifier = FakeKeyVerifier()
        val ours = KeyVerificationState.EnterNumber(peer, NumberCheck.None, nonce = 2)

        keyVerificationControllerFor(verifier, answersRequests = false).state.test {
            assertEquals(KeyVerificationState.Idle, awaitItem())

            verifier.state.value = KeyVerificationState.ShowNumber(peer, securityNumber = 1, nonce = 1)
            verifier.state.value = KeyVerificationState.Compare(peer, "0000 0000", isInitiator = false, nonce = 1)
            verifier.state.value = KeyVerificationState.Finished(peer, KeyVerificationOutcome.TimedOut)
            verifier.state.value = ours

            assertEquals(ours, awaitItem())
        }
    }

    @Test
    fun `the result of a held back request stays hidden from a screen that opens later`() = runTest {
        val verifier = FakeKeyVerifier()
        val controller = keyVerificationControllerFor(verifier, answersRequests = false)

        verifier.state.value = KeyVerificationState.ShowNumber(peer, securityNumber = 1, nonce = 1)
        verifier.state.value = KeyVerificationState.Finished(peer, KeyVerificationOutcome.TimedOut)

        controller.state.test {
            assertEquals(KeyVerificationState.Idle, awaitItem())
            expectNoEvents()
        }
    }

    // The verifier ignores a start while it holds a session, and the user would see nothing happen.
    @Test
    fun `starting one ends a request that is held back`() {
        val verifier = FakeKeyVerifier()
        val controller = keyVerificationControllerFor(verifier, answersRequests = false)
        verifier.state.value = KeyVerificationState.ShowNumber(peer, securityNumber = 1, nonce = 1)

        controller.start(3)

        assertEquals(KeyVerificationState.Idle, verifier.state.value)
        assertEquals(listOf(NodeId(3)), verifier.started)
    }
}
