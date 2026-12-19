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
package org.meshtastic.app.map

import com.google.maps.android.data.parser.geojson.GeoJsonParser
import com.google.maps.android.data.renderer.mapper.toLayer
import com.google.maps.android.data.renderer.model.PointStyle
import org.meshtastic.feature.map.kml.importKml
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The bare-KML half of the KML-to-maps-utils handover: no archive, so no image decoding is involved. */
class KmlToGoogleLayerPlainKmlTest {

    private val kmlWithIcon =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <kml xmlns="http://www.opengis.net/kml/2.2"><Document>
          <Style id="tower"><IconStyle><Icon>
            <href>files/tower.png</href>
          </Icon></IconStyle></Style>
          <Placemark><name>Repeater</name><styleUrl>#tower</styleUrl>
            <Point><coordinates>-107.62,34.07</coordinates></Point></Placemark>
          <Placemark><name>Plain</name>
            <Point><coordinates>-107.60,34.05</coordinates></Point></Placemark>
        </Document></kml>
        """
            .trimIndent()

    private val kmlWithRemoteIcon =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <kml xmlns="http://www.opengis.net/kml/2.2"><Document>
          <Style id="tower"><IconStyle><Icon>
            <href>https://example.org/tower.png</href>
          </Icon></IconStyle></Style>
          <Placemark><name>Repeater</name><styleUrl>#tower</styleUrl>
            <Point><coordinates>-107.62,34.07</coordinates></Point></Placemark>
        </Document></kml>
        """
            .trimIndent()

    private fun layerFrom(kml: String) = importKml(kml.toByteArray())?.let { imported ->
        GeoJsonParser().parse(imported.featureCollection.byteInputStream())?.toLayer()?.applySimpleStyleSpec()
    }

    @Test
    fun `maps-utils parses what the converter writes`() {
        val layer = assertNotNull(layerFrom(kmlWithIcon))

        assertEquals(2, layer.features.size)
    }

    @Test
    fun `a remote icon url is stripped before maps utils sees it`() {
        val layer = assertNotNull(layerFrom(kmlWithRemoteIcon))

        assertTrue(layer.features.none { (it.style as? PointStyle)?.iconUrl != null })
    }

    @Test
    fun `a file with nothing mappable yields no layer rather than an empty one`() {
        assertEquals(null, layerFrom("<kml><Document><Folder/></Document></kml>"))
    }
}
