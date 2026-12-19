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
package org.meshtastic.feature.xr

import org.meshtastic.core.repository.SpatialAnchorRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DeskAnchorPolicyTest {
    private val now = 1_766_000_000_000L
    private val sixtyDaysMillis = 60L * 24 * 60 * 60 * 1000
    private val record = SpatialAnchorRecord("a1", now - 1_000L, failedLoads = 0, northYawDegrees = 12.5f)

    // Showing the room prompt the moment the table appears, with no gesture, is what this rule forbids.
    @Test
    fun `the table appearing never prompts for scene understanding`() {
        assertFalse(DeskAnchorPolicy.shouldPrompt(DeskAnchorTrigger.START, granted = false, askedThisSession = false))
    }

    @Test
    fun `the first drop without the permission prompts and a held permission never does`() {
        assertEquals(
            listOf(true, false),
            listOf(
                DeskAnchorPolicy.shouldPrompt(DeskAnchorTrigger.DROP, granted = false, askedThisSession = false),
                DeskAnchorPolicy.shouldPrompt(DeskAnchorTrigger.DROP, granted = true, askedThisSession = false),
            ),
        )
    }

    // A denial, including one with don't ask again, must not bring the prompt back on every later drop.
    @Test
    fun `a drop after the session already asked does not prompt again`() {
        assertFalse(DeskAnchorPolicy.shouldPrompt(DeskAnchorTrigger.DROP, granted = false, askedThisSession = true))
    }

    // No room anchor id may outlive the permission that made it.
    @Test
    fun `a denied or revoked permission floats the table and forgets its anchor`() {
        assertEquals(
            DeskAnchorStep(DeskAnchorAction.FLOAT, null),
            DeskAnchorPolicy.start(record, permissionGranted = false, nowMillis = now),
        )
    }

    // Scene understanding failing to start is not a refusal: the desk must still be found once it works.
    @Test
    fun `with the permission held but scene understanding unavailable the anchor is kept`() {
        assertEquals(
            DeskAnchorStep(DeskAnchorAction.FLOAT, record),
            DeskAnchorPolicy.start(record, permissionGranted = true, nowMillis = now, sceneAvailable = false),
        )
    }

    @Test
    fun `with no stored anchor the table is placed afresh`() {
        assertEquals(
            DeskAnchorStep(DeskAnchorAction.PLACE, null),
            DeskAnchorPolicy.start(null, permissionGranted = true, nowMillis = now),
        )
    }

    // Starting a session must not touch the failure count, or an anchor that never loads is never forgotten.
    @Test
    fun `a stored anchor is loaded as it is`() {
        val failedOnce = record.copy(failedLoads = 1)

        assertEquals(
            DeskAnchorStep(DeskAnchorAction.LOAD, failedOnce),
            DeskAnchorPolicy.start(failedOnce, permissionGranted = true, nowMillis = now),
        )
    }

    // The idle limit is 60 days to the millisecond: one past it forgets, at it still loads.
    @Test
    fun `an anchor idle past 60 days is forgotten and one idle exactly 60 days is loaded`() {
        val atLimit = record.copy(savedAtMillis = now - sixtyDaysMillis)
        val pastLimit = record.copy(savedAtMillis = now - sixtyDaysMillis - 1)

        assertEquals(
            listOf(DeskAnchorStep(DeskAnchorAction.LOAD, atLimit), DeskAnchorStep(DeskAnchorAction.PLACE, null)),
            listOf(
                DeskAnchorPolicy.start(atLimit, permissionGranted = true, nowMillis = now),
                DeskAnchorPolicy.start(pastLimit, permissionGranted = true, nowMillis = now),
            ),
        )
    }

    // A restore restarts the idle clock and the failure count and keeps the north calibration made on this anchor.
    @Test
    fun `a restored anchor is re-saved now with its failures cleared and its calibration kept`() {
        val failedTwice = record.copy(failedLoads = 2)

        assertEquals(
            DeskAnchorStep(DeskAnchorAction.RESTORE, failedTwice.copy(savedAtMillis = now, failedLoads = 0)),
            DeskAnchorPolicy.loaded(failedTwice, DeskAnchorLoad.LOADED, now),
        )
    }

    @Test
    fun `an anchor the system no longer has is forgotten at once`() {
        assertEquals(
            DeskAnchorStep(DeskAnchorAction.PLACE, null),
            DeskAnchorPolicy.loaded(record, DeskAnchorLoad.NOT_FOUND, now),
        )
    }

    // A permission withdrawn while the anchor loads forgets it like a revocation at start.
    @Test
    fun `a load refused for want of permission floats the table and forgets the anchor`() {
        assertEquals(
            DeskAnchorStep(DeskAnchorAction.FLOAT, null),
            DeskAnchorPolicy.loaded(record, DeskAnchorLoad.NOT_AUTHORIZED, now),
        )
    }

    @Test
    fun `the first two failed loads are counted and the record kept for another try`() {
        val once = DeskAnchorPolicy.loaded(record, DeskAnchorLoad.FAILED, now)
        val twice = DeskAnchorPolicy.loaded(record.copy(failedLoads = 1), DeskAnchorLoad.FAILED, now)

        assertEquals(
            listOf(
                DeskAnchorStep(DeskAnchorAction.PLACE, record.copy(failedLoads = 1)),
                DeskAnchorStep(DeskAnchorAction.PLACE, record.copy(failedLoads = 2)),
            ),
            listOf(once, twice),
        )
    }

    @Test
    fun `the third failed load in a row forgets the anchor`() {
        assertEquals(
            DeskAnchorStep(DeskAnchorAction.PLACE, null),
            DeskAnchorPolicy.loaded(record.copy(failedLoads = 2), DeskAnchorLoad.FAILED, now),
        )
    }

    // An anchor in another room loads but is never found: it counts as a failed load, not a restore.
    @Test
    fun `an anchor that loads but is never found in the room counts as a failed load`() {
        assertEquals(
            DeskAnchorStep(DeskAnchorAction.PLACE, record.copy(failedLoads = 1)),
            DeskAnchorPolicy.loaded(record, DeskAnchorLoad.NOT_TRACKING, now),
        )
    }
}
