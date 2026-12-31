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
package org.meshtastic.core.takserver

import org.meshtastic.tak.CotTypeMapper
import org.meshtastic.tak.TakPacketV2Data
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class RoutePackageZipTest {

    private fun entryNames(zip: ByteArray): List<String> = ZipInputStream(ByteArrayInputStream(zip)).use { zis ->
        generateSequence { zis.nextEntry }.map { it.name }.toList()
    }

    @Test
    fun `a route package holds its own kml and the manifest where ATAK reads it`() {
        val link = TakPacketV2Data.Payload.Route.Link(latI = 400_000_000, lonI = -750_000_000)
        val packet =
            TakPacketV2Data(
                cotTypeId = CotTypeMapper.COTTYPE_B_M_R,
                uid = "../../evil",
                payload = TakPacketV2Data.Payload.Route(links = listOf(link, link)),
            )

        val (_, zip) = assertNotNull(RouteDataPackageGenerator.generateDataPackage(packet))

        assertEquals(listOf("_.._evil-0fbfd372.kml", "MANIFEST/manifest.xml"), entryNames(zip))
    }

    @Test
    fun `an entry name that climbs or is absolute is refused`() {
        val names = listOf("../evil.kml", "dir/../../evil.kml", "/evil.kml", "dir//evil.kml", "dir\\evil.kml", "..", "")
        for (name in names) {
            assertFailsWith<IllegalArgumentException>(name) { ZipArchiver.createZip(mapOf(name to ByteArray(1))) }
        }
    }
}
