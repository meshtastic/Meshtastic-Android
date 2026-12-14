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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

/**
 * The SceneView AAR's manifest marks GLES 3.0 as a required feature and requests VIBRATE. The 3D viewer is optional, so
 * the app manifest neutralizes both; these assertions read the merged manifest and fail if either override is dropped.
 */
class SceneViewManifestTest {

    private val manifest = MergedManifest.load()

    @Test
    fun `gles 3 is declared but not required`() {
        val gles =
            assertNotNull(manifest.features.firstOrNull { it.glEsVersion == GLES_3_0 }, "no GLES 3.0 uses-feature")
        assertFalse(gles.required, "GLES 3.0 is required; the viewer must stay optional")
    }

    @Test
    fun `vibrate is not requested`() {
        assertFalse(manifest.permissions.contains("android.permission.VIBRATE"))
    }

    private companion object {
        const val GLES_3_0 = 0x00030000
    }
}
