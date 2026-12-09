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
package org.meshtastic.feature.firmware.link

import org.meshtastic.core.ble.BleLoggingConfig
import org.meshtastic.core.ble.BleScanStartException
import org.meshtastic.core.ble.KableAppSetup
import org.meshtastic.feature.firmware.ota.link.kable.ScanStartReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

class AppKableLinkSetupTest {
    private val setup = AppKableLinkSetup(KableAppSetup(BleLoggingConfig.Release))

    @Test
    fun `each scan-start reason becomes the core ble reason of the same name`() {
        ScanStartReason.entries.forEach { reason ->
            val cause = setup.scanStartCause(reason, RuntimeException("platform"), null)

            assertEquals(reason.name, assertIs<BleScanStartException>(cause).reason.name)
        }
    }

    @Test
    fun `the scan-start cooldown reaches the core ble exception`() {
        val cause = setup.scanStartCause(ScanStartReason.ScanningTooFrequently, RuntimeException("quota"), 7.seconds)

        assertEquals(7.seconds, assertIs<BleScanStartException>(cause).retryAfter)
    }
}
