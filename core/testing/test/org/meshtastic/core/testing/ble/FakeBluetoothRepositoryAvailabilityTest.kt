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
package org.meshtastic.core.testing.ble

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith

/**
 * The fake's own availability contract, kept because it is a deliberate divergence production alone cannot catch: the
 * real AndroidBluetoothRepository carries a DROP_OLDEST handoff buffer and a suspended emitter, and its newest tail
 * behavior is proven in AndroidBluetoothRepositoryTest. The fake fails loudly instead, so a test that stalls a consumer
 * cannot silently lose the readings the fake handed to the service under test.
 */
class FakeBluetoothRepositoryAvailabilityTest {

    @Test
    fun `an adapter reading that overflows the buffer fails instead of dropping`() = runTest {
        val ble = FakeBluetoothRepository()
        val stalled = CompletableDeferred<Unit>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var consumed = false
            ble.adapterAvailability.collect {
                if (!consumed) {
                    consumed = true
                    stalled.complete(Unit)
                    // Stay subscribed but never consume again, so every later reading buffers up.
                    awaitCancellation()
                }
            }
        }
        stalled.await()

        // The flow holds one replayed reading plus a 16-reading buffer: 17 uncollected readings fill it exactly,
        // and the next emission must fail loudly rather than disappear.
        repeat(17) { index -> ble.setAdapterEnabled(index % 2 == 0) }

        assertFailsWith<IllegalStateException> { ble.setAdapterEnabled(true) }
    }
}
