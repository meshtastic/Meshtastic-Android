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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.meshtastic.sdk.transport.ble.BleScanQuotaExceededException
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

// Runs against the SDK's process-wide Android quota, so it leaves that quota full: no other test in this module may
// scan through the real KableBleScanner.withScanQuota. Robolectric supplies the SystemClock the quota reads.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KableBleScannerScanQuotaTest {

    // Android refuses a scan once 5 scans have stopped within 30 s (AOSP AppScanStats.isScanningTooFrequently).
    @Test
    fun `sixth scan inside the Android quota window fails as scanning too frequently`() = runTest {
        val scanner =
            object : KableBleScanner(BleLoggingConfig.Release) {
                override fun advertisements(filter: KableScanFilter): Flow<KableScanResult> = emptyFlow()
            }

        repeat(5) { scanner.scan(timeout = 1.seconds).toList() }
        val failure = assertFailsWith<BleScanStartException> { scanner.scan(timeout = 1.seconds).toList() }

        assertEquals(BleScanStartFailureReason.ScanningTooFrequently, failure.reason)
        assertIs<BleScanQuotaExceededException>(failure.cause)
    }
}
