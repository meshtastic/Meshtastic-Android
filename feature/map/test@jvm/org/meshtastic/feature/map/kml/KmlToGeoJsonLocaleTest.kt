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
package org.meshtastic.feature.map.kml

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KmlToGeoJsonLocaleTest {

    @Test
    fun `a comma-decimal locale still emits valid json`() {
        // `%f` follows the device locale, so on a German phone the default would write 0,498 — invalid JSON, and
        // MapLibre rejects the whole file, so every KML import would silently draw nothing.
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val result =
                assertNotNull(
                    KmlToGeoJson.convert(
                        """
                        <kml><Document>
                          <Style id="zone"><PolyStyle><color>7f00ff00</color></PolyStyle></Style>
                          <Placemark><styleUrl>#zone</styleUrl><Polygon><outerBoundaryIs><LinearRing>
                            <coordinates>0,0 1,0 1,1 0,0</coordinates>
                          </LinearRing></outerBoundaryIs></Polygon></Placemark>
                        </Document></kml>
                        """,
                    ),
                )

            assertContains(result, """"fill-opacity":0.498""")
            assertTrue(""""fill-opacity":0,""" !in result, result)
        } finally {
            Locale.setDefault(original)
        }
    }
}
