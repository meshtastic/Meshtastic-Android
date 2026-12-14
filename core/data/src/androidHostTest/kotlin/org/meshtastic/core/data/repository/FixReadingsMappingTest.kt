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
package org.meshtastic.core.data.repository

import org.meshtastic.core.repository.Location
import kotlin.test.Test
import kotlin.test.assertEquals

class FixReadingsMappingTest {

    private class FakeReadings(
        val altitudeReading: Double? = null,
        val mslReading: Double? = null,
        val accuracyReading: Float? = null,
        val speedReading: Float? = null,
        val bearingReading: Float? = null,
    ) : FixReadings {
        override val latitude = 39.7392
        override val longitude = -104.9903
        override val timeMillis = 1_700_000_000_000L

        override fun hasAltitude() = altitudeReading != null

        override val altitude
            get() = altitudeReading ?: 0.0

        override fun hasMslAltitude() = mslReading != null

        override val mslAltitude
            get() = mslReading ?: 0.0

        override fun hasAccuracy() = accuracyReading != null

        override val accuracy
            get() = accuracyReading ?: 0f

        override fun hasSpeed() = speedReading != null

        override val speed
            get() = speedReading ?: 0f

        override fun hasBearing() = bearingReading != null

        override val bearing
            get() = bearingReading ?: 0f
    }

    @Test
    fun `readings the fix does not carry map to null`() {
        assertEquals(
            Location(latitude = 39.7392, longitude = -104.9903, timeMillis = 1_700_000_000_000L),
            FakeReadings().toLocation(),
        )
    }

    @Test
    fun `zero readings the fix does carry stay zero`() {
        val location =
            FakeReadings(
                altitudeReading = 0.0,
                mslReading = 0.0,
                accuracyReading = 0f,
                speedReading = 0f,
                bearingReading = 0f,
            )
                .toLocation()

        assertEquals(
            Location(
                latitude = 39.7392,
                longitude = -104.9903,
                altitudeMeters = 0.0,
                mslAltitudeMeters = 0.0,
                accuracyMeters = 0f,
                speedMetersPerSecond = 0f,
                bearingDegrees = 0f,
                timeMillis = 1_700_000_000_000L,
            ),
            location,
        )
    }

    @Test
    fun `reported readings carry through unchanged`() {
        val location =
            FakeReadings(
                altitudeReading = 1650.5,
                mslReading = 1633.25,
                accuracyReading = 4.5f,
                speedReading = 12.25f,
                bearingReading = 271.5f,
            )
                .toLocation()

        assertEquals(
            Location(
                latitude = 39.7392,
                longitude = -104.9903,
                altitudeMeters = 1650.5,
                mslAltitudeMeters = 1633.25,
                accuracyMeters = 4.5f,
                speedMetersPerSecond = 12.25f,
                bearingDegrees = 271.5f,
                timeMillis = 1_700_000_000_000L,
            ),
            location,
        )
    }
}
