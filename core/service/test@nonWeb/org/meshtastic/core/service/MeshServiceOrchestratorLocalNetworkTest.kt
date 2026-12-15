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

import co.touchlab.kermit.Severity
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.util.safeCatchingAll
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.resources.local_network_permission_denied_hint
import org.meshtastic.core.testing.radio.FakeServiceRepository
import kotlin.test.Test
import kotlin.test.assertTrue

class MeshServiceOrchestratorLocalNetworkTest : MeshServiceOrchestratorTestFixture() {

    @Test
    fun tcpReconnectWarnsAndStillConnectsWhenLocalNetworkAccessIsMissing() = runTest {
        // Android 17 gates the socket: without ACCESS_LOCAL_NETWORK a local TCP connect times out silently. The
        // service has no Activity to request from, so the contract is warn-and-proceed — proceed because the address
        // prefix says nothing about locality (public-IP/VPN radios need no permission) and because connect() is the
        // sole installer of the transport-recovery listeners.
        //
        // Pre-warm the resource: the first read completes on compose-resources' own Dispatchers.Default scope, so an
        // un-warmed lookup lands after the assertions (see ScannerViewModelTest's warmScanFailureStrings). The same
        // safeCatchingAll-with-fallback shape as production keeps the expected text identical either way.
        val expectedMessage = safeCatchingAll {
            getStringSuspend(Res.string.local_network_permission_denied_hint)
        }
            .getOrDefault(UNTRANSLATED_LOCAL_NETWORK_PERMISSION_DENIED_HINT)
        val orchestrator =
            createOrchestrator(
                deviceAddress = "t192.168.1.100",
                localNetworkAccess = LocalNetworkAccess { false },
            )

        orchestrator.start()

        assertTrue(
            FakeServiceRepository.ErrorMessage(expectedMessage, Severity.Warn) in serviceRepository.errorMessages,
        )
        assertTrue(radioInterfaceService.connectCount >= 1)

        orchestrator.stop()
    }
}
