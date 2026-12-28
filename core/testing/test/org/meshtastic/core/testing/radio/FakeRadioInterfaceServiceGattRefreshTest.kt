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
package org.meshtastic.core.testing.radio

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The fake's own GATT refresh arm and transfer contracts. The shared positive control proves a normal arm is stored and
 * handed to a later stop. The negative cases cover the interleavings production cannot produce: the shared service
 * serializes its arm and its disconnect on the link mutex, so no production call can land inside the link's refresh
 * hook, and holds the mutex across its whole drain, so no re-arm can replace the stored request while a production stop
 * runs. The production proofs of the same rejections run against SharedRadioInterfaceService with a lock-free lifecycle
 * stop inside the hook and stops or connections during the drain; these assertions pin the fake to the same stop
 * generation and identity re-check so tests built on the fake cannot pass on an arm or transfer production rejects.
 */
class FakeRadioInterfaceServiceGattRefreshTest {

    @Test
    fun `a normal arm is stored and transferred exactly once by disconnect`() = runTest {
        val service = FakeRadioInterfaceService(serviceScope = backgroundScope)
        val target = "xAA:BB:CC:DD:EE:FF"
        service.setDeviceAddress(target)

        service.requestGattCacheInvalidationOnNextConnect(target, null)

        assertEquals(target, service.pendingGattCacheInvalidationAddress, "a normal arm stores its target")
        assertEquals(target, service.disconnect(), "a stop with no overtaking stop transfers the armed target")
        assertNull(service.pendingGattCacheInvalidationAddress, "the transfer clears the request slot")
        assertNull(service.disconnect(), "a transferred request is never handed back twice")
    }

    @Test
    fun `a disconnect inside the arm hook rejects the arm and transfers nothing`() = runTest {
        val service = FakeRadioInterfaceService(serviceScope = backgroundScope)
        val target = "xAA:BB:CC:DD:EE:FF"
        service.setDeviceAddress(target)
        service.onRequestGattCacheInvalidation = { service.disconnect() }

        service.requestGattCacheInvalidationOnNextConnect(target, null)

        assertNull(service.pendingGattCacheInvalidationAddress, "a stop inside the hook overtakes the arm")
        assertNull(service.disconnect(), "the rejected request is never handed back by a later stop")
    }

    @Test
    fun `disconnect does not transfer a request the stop replaced while it ran`() = runTest {
        val service = FakeRadioInterfaceService(serviceScope = backgroundScope)
        service.requestGattCacheInvalidationOnNextConnect("xAA:BB:CC:DD:EE:FF", null)
        service.onDisconnect = { service.requestGattCacheInvalidationOnNextConnect("xBB:BB:CC:DD:EE:FF", null) }

        assertNull(service.disconnect(), "a re-arm during the stop owns its own request, not the stop")
        assertNull(service.pendingGattCacheInvalidationAddress, "the stop clears the request slot when it ends")
    }
}
