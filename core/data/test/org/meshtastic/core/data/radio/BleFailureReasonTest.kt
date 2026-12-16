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

import kotlinx.coroutines.CancellationException
import org.meshtastic.core.repository.TransportDisconnectReason
import org.meshtastic.sdk.MeshtasticException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Android refuses to register the app's BLE scanner with one fixed sentence, and the SDK surfaces it as the cause of
// the session's failure, so the classifier matches that sentence and nothing else: a reconnect loop whose every
// attempt dies before a scan starts must still name something the user can act on.
class BleFailureReasonTest {

    private val refusal = "Failed to start scan as app cannot be registered"

    @Test
    fun `the platform's registration refusal names the reason`() {
        assertEquals(
            TransportDisconnectReason.BleScanRegistrationFailed,
            bleFailureReason(MeshtasticException.Transport("scan failed", IllegalStateException(refusal))),
        )
        // The sentence on the failure itself reads the same to the user as the sentence on one of its causes.
        assertEquals(
            TransportDisconnectReason.BleScanRegistrationFailed,
            bleFailureReason(MeshtasticException.Transport(refusal)),
        )
    }

    @Test
    fun `a refusal wrapped deep in the cause chain names the reason`() {
        val deep =
            MeshtasticException.Transport(
                "scan start failed",
                RuntimeException("wrapped", RuntimeException("wrapped again", IllegalStateException(refusal))),
            )
        assertEquals(TransportDisconnectReason.BleScanRegistrationFailed, bleFailureReason(deep))
    }

    @Test
    fun `the cause walk matches the refusal at entry ten and stops before entry eleven`() {
        var wrapped: Throwable = IllegalStateException(refusal)
        repeat(8) { wrapped = RuntimeException("wrapped", wrapped) }

        // The outer exception is entry 1: eight wrappers put the refusal at entry 10, the last entry checked.
        val atEntryTen = MeshtasticException.Transport("scan failed", wrapped)
        assertEquals(TransportDisconnectReason.BleScanRegistrationFailed, bleFailureReason(atEntryTen))

        // One more wrapper moves the same refusal to entry 11, beyond the cause walk's limit.
        val atEntryEleven = MeshtasticException.Transport("scan failed", RuntimeException("one more", wrapped))
        assertNull(bleFailureReason(atEntryEleven))
    }

    @Test
    fun `anything but the exact refusal sentence stays unclassified`() {
        // No normalization: a recased or whitespace-padded copy of the sentence is not the sentence.
        listOf(
            "Failed to start scan as app cannot be registered by the system",
            "Bluetooth scan failed: app cannot be registered by another app",
            "app cannot be registered",
            "Failed to start scan as app cannot be registered.",
            "Failed to start scan as BT is not enabled",
            refusal.lowercase(),
            "  $refusal  ",
        )
            .forEach { text ->
                assertNull(bleFailureReason(MeshtasticException.Transport("scan failed", IllegalStateException(text))))
            }
    }

    @Test
    fun `a failure without a scan signature stays unclassified`() {
        assertNull(bleFailureReason(MeshtasticException.Transport("open failed", RuntimeException("GATT 133"))))
        assertNull(bleFailureReason(MeshtasticException.Transport("link lost")))
    }

    @Test
    fun `a cancelled attempt stays unclassified`() {
        assertNull(
            bleFailureReason(MeshtasticException.Transport("scan cancelled", CancellationException("cancelled"))),
        )
    }
}
