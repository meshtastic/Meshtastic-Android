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
package org.meshtastic.core.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class MaintenanceUf2ManifestTest {
    private val json = Json { ignoreUnknownKeys = true }

    private val rak4631 =
        OtafixBleDfuEntry(
            otafixBoardSlug = "wiscore_rak4631_board",
            softDevice = "6.1.1",
            bleModel = "WisBlock RAK4631",
            sha256 = "70598a1e37422213740600dce215bd362565eb09d910d1f677b570480f014678",
        )

    // Rows shaped like `resource/maintenanceUf2`; the t-echo row has no bleModel.
    private val manifestWithOneIncompleteRow =
        """
        {
          "otafixReleaseTag": "2.6.2",
          "otafixByBoardId": {
            "WisBlock-RAK4631-Board": { "otafixBoardSlug": "wiscore_rak4631_board", "sha256": "ab" }
          },
          "otafixBleDfuByTarget": {
            "rak4631": {
              "otafixBoardSlug": "wiscore_rak4631_board",
              "softDevice": "6.1.1",
              "bleModel": "WisBlock RAK4631",
              "sha256": "70598a1e37422213740600dce215bd362565eb09d910d1f677b570480f014678"
            },
            "t-echo": { "otafixBoardSlug": "lilygo_techo", "softDevice": "6.1.1", "sha256": "b1" }
          }
        }
        """
            .trimIndent()

    @Test
    fun `an incomplete BLE row is dropped and the rest of the manifest is still taken`() {
        val manifest = json.decodeFromString<MaintenanceUf2Manifest>(manifestWithOneIncompleteRow)

        assertEquals(mapOf("rak4631" to rak4631), manifest.otafixBleDfuByTarget)
        assertEquals("2.6.2", manifest.otafixReleaseTag)
        assertEquals(setOf("WisBlock-RAK4631-Board"), manifest.otafixByBoardId.keys)
    }

    @Test
    fun `BLE rows survive the cache encode and decode`() {
        val manifest =
            MaintenanceUf2Manifest(otafixReleaseTag = "2.6.2", otafixBleDfuByTarget = mapOf("rak4631" to rak4631))

        assertEquals(manifest, json.decodeFromString<MaintenanceUf2Manifest>(json.encodeToString(manifest)))
    }
}
