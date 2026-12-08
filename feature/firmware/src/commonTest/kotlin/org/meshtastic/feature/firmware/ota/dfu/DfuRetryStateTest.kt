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
package org.meshtastic.feature.firmware.ota.dfu

import kotlinx.coroutines.test.runTest
import org.meshtastic.core.ble.BleConnectionState
import org.meshtastic.sdk.LogSink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DfuRetryStateTest {

    private fun drop() =
        LegacyDfuException.MidStreamDisconnect(20, 200, BleConnectionState.Disconnected(), lastConfirmedBytes = -1)

    @Test
    fun `an engaged stale session promotes the budget before giving its attempt back`() {
        val upload = DfuRetryState(DfuProtocolKind.LEGACY, DfuAttemptBudget(1, 3), maxStaleResets = 2).nextUpload()

        val step = upload.state.afterFailure(DfuUploadResult.Failure(LegacyDfuException.StaleSessionReset(), true))

        assertIs<DfuRetryStep.StaleCleanup>(step)
        assertEquals(3, step.state.activeAttempts)
        assertEquals(0, step.state.uploadAttempts)
    }

    @Test
    fun `a later mid-stream drop keeps the first as the recorded cause`() {
        val first = drop()
        val budget = DfuAttemptBudget(LEGACY_SESSION_ATTEMPTS, LEGACY_SESSION_ATTEMPTS)
        val afterFirst =
            DfuRetryState(DfuProtocolKind.LEGACY, budget, MAX_LEGACY_STALE_RESETS)
                .nextUpload()
                .state
                .afterFailure(DfuUploadResult.Failure(first, true))

        val afterSecond = afterFirst.state.nextUpload().state.afterFailure(DfuUploadResult.Failure(drop(), true))

        assertSame(first, afterSecond.state.firstMidStreamDrop)
    }

    @Test
    fun `an exhausted run reports engagement from an earlier session`() = runTest {
        var sessions = 0
        val outcome =
            runDfuRetryLoop(
                log = LogSink.Silent,
                protocol = DfuProtocolKind.LEGACY,
                budget = DfuAttemptBudget(LEGACY_SESSION_ATTEMPTS, LEGACY_SESSION_ATTEMPTS),
                maxStaleResets = MAX_LEGACY_STALE_RESETS,
                runUploadSession = {
                    DfuUploadResult.Failure(DfuException.TransferFailed("refused"), protocolEngaged = ++sessions == 1)
                },
                resetStaleBootloader = {},
                interAttemptDelay = {},
            )

        assertIs<DfuUploadResult.Failure>(outcome)
        assertTrue(outcome.protocolEngaged)
    }
}
