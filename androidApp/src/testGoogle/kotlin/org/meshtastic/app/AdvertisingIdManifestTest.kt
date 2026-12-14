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
package org.meshtastic.app

import org.meshtastic.app.manifest.MergedManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Play's advertising ID declaration can say "No" only while the merged manifest requests none of the permissions that
 * Firebase Analytics' measurement libraries declare.
 */
class AdvertisingIdManifestTest {

    private val manifest = MergedManifest.load()

    @Test
    fun `the merged manifest requests no advertising ID or ad services permission`() {
        assertNotNull(
            manifest.service(MEASUREMENT_SERVICE),
            "$MEASUREMENT_SERVICE is not merged, so the libraries that declare these permissions are absent",
        )

        assertEquals(emptySet(), AD_PERMISSIONS intersect manifest.permissions)
    }

    private companion object {
        const val MEASUREMENT_SERVICE = "com.google.android.gms.measurement.AppMeasurementService"

        val AD_PERMISSIONS =
            setOf(
                "com.google.android.gms.permission.AD_ID",
                "android.permission.ACCESS_ADSERVICES_AD_ID",
                "android.permission.ACCESS_ADSERVICES_ATTRIBUTION",
            )
    }
}
