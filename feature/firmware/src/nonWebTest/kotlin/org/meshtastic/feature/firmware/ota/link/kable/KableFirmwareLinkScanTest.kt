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

import com.juul.kable.Advertisement
import dev.mokkery.MockMode
import dev.mokkery.mock
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.meshtastic.feature.firmware.ota.link.FirmwareScanStartException
import org.meshtastic.feature.firmware.ota.link.LinkPeripheral
import org.meshtastic.sdk.LogSink
import org.meshtastic.sdk.transport.ble.BleScanQuotaExceededException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class KableFirmwareLinkScanTest {
    private val serviceUuid = Uuid.parse("00001530-1212-EFDE-1523-785FEABCD123")

    private fun link(results: Flow<KableScanResult>, onAdmit: () -> Unit = {}, onRecord: () -> Unit = {}) =
        KableFirmwareLink(
            setup = RecordingLinkSetup(),
            ioDispatcher = UnconfinedTestDispatcher(),
            log = LogSink.Silent,
            withScanQuota = { scan ->
                onAdmit()
                scan()
                onRecord()
            },
            advertisements = { results },
            newPeripheral = { _, _, _ -> error("not connecting") },
        )

    @Test
    fun `a scan result keeps the advertisement it was seen with`() = runTest {
        val advertisement: Advertisement = mock(MockMode.autofill)
        val link = link(flowOf(KableScanResult("AA:BB:CC:DD:EE:FF", "Meshtastic", advertisement)))

        val found: LinkPeripheral = link.scan(serviceUuid, 1.seconds).first()

        assertEquals("AA:BB:CC:DD:EE:FF", found.address)
        assertEquals("Meshtastic", found.name)
        assertSame(advertisement, assertIs<KableLinkPeripheral>(found).advertisement)
    }

    @Test
    fun `scan collects advertisements inside one scan quota`() = runTest {
        val events = mutableListOf<String>()
        val link =
            link(
                results = flow { events += "advertisements-collected" },
                onAdmit = { events += "quota-admitted" },
                onRecord = { events += "quota-recorded" },
            )

        link.scan(serviceUuid, 1.seconds).toList()

        assertEquals(listOf("quota-admitted", "advertisements-collected", "quota-recorded"), events)
    }

    @Test
    fun `an expired timeout does not enter the scan quota`() = runTest {
        var admissions = 0
        val link = link(emptyFlow(), onAdmit = { admissions += 1 })

        link.scan(serviceUuid, 0.seconds).toList()

        assertEquals(0, admissions)
    }

    @Test
    fun `a refused scan quota becomes a scan-start failure with its cooldown`() = runTest {
        val refusal = BleScanQuotaExceededException(retryAfter = 7.seconds)
        var collected = false
        val link = link(flow { collected = true }, onAdmit = { throw refusal })

        val failure = assertFailsWith<FirmwareScanStartException> { link.scan(serviceUuid, 1.seconds).toList() }

        assertEquals("ScanningTooFrequently", failure.reason)
        assertEquals(7.seconds, failure.retryAfter)
        val host = assertIs<HostScanFailure>(failure.cause)
        assertSame(refusal, host.cause)
        assertEquals(host.message, failure.message)
        assertFalse(collected)
    }

    @Test
    fun `the timeout ends a scan that never finishes`() = runTest {
        var cancelled = false
        val link =
            link(
                flow {
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                },
            )
        val collected = mutableListOf<LinkPeripheral>()

        val job = backgroundScope.launch { link.scan(serviceUuid, 1.seconds).toList(collected) }
        advanceTimeBy(1.seconds.inWholeMilliseconds + 1)
        advanceUntilIdle()
        job.join()

        assertTrue(job.isCompleted)
        assertTrue(cancelled)
        assertTrue(collected.isEmpty())
    }

    private suspend fun failureOf(error: Throwable): FirmwareScanStartException =
        assertFailsWith<FirmwareScanStartException> { link(flow { throw error }).scan(serviceUuid, 1.seconds).toList() }

    @Test
    fun `scanner registration failure is a scan-start failure`() = runTest {
        assertEquals(
            "ApplicationRegistrationFailed",
            failureOf(IllegalStateException("Failed to start scan as app cannot be registered")).reason,
        )
    }

    @Test
    fun `a nested scanner registration failure is a scan-start failure`() = runTest {
        val inner = IllegalStateException("Failed to start scan as app cannot be registered")
        assertEquals(
            "ApplicationRegistrationFailed",
            failureOf(IllegalStateException("Outer scanner failure", inner)).reason,
        )
    }

    @Test
    fun `a scanner registration failure four causes deep is still a scan-start failure`() = runTest {
        val root = IllegalStateException("Failed to start scan as app cannot be registered")
        val deep = IllegalStateException("one", IllegalStateException("two", IllegalStateException("three", root)))

        assertEquals("ApplicationRegistrationFailed", failureOf(deep).reason)
    }

    @Test
    fun `scanning too frequently is a scan-start failure`() = runTest {
        assertEquals(
            "ScanningTooFrequently",
            failureOf(IllegalStateException("Failed. App is scanning too frequently")).reason,
        )
    }

    @Test
    fun `a missing scan permission is a scan-start failure`() = runTest {
        assertEquals(
            "MissingScanPermission",
            failureOf(IllegalStateException("Missing required android.permission.ACCESS_COARSE_LOCATION for scanning"))
                .reason,
        )
    }

    @Test
    fun `an unrelated illegal state failure passes through unchanged`() = runTest {
        val failure =
            assertFailsWith<IllegalStateException> {
                link(flow { throw IllegalStateException("Unexpected scanner state") })
                    .scan(serviceUuid, 1.seconds)
                    .toList()
            }

        assertEquals("Unexpected scanner state", failure.message)
    }
}
