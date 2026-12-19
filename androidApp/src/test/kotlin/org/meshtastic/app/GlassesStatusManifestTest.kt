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

import org.meshtastic.app.manifest.ManifestIntentFilter
import org.meshtastic.app.manifest.MergedManifest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The glasses status readout must stay off the phone: without its display category any app could start it on the phone
 * screen, and a launcher category would put a second icon in the app drawer.
 */
class GlassesStatusManifestTest {

    private val activity =
        checkNotNull(MergedManifest.load().activity(GLASSES_STATUS_ACTIVITY)) {
            "$GLASSES_STATUS_ACTIVITY is not in the merged manifest"
        }

    @Test
    fun `the glasses status activity only starts on a projected display`() {
        assertEquals("android.hardware.display.category.XR_PROJECTED", activity.requiredDisplayCategory)
    }

    @Test
    fun `the glasses status activity is listed for the glasses launcher and nothing else`() {
        val glassesLauncher =
            ManifestIntentFilter(
                actions = setOf("android.intent.action.MAIN"),
                categories = setOf("android.intent.category.XR_PROJECTED_LAUNCHER"),
                hasData = false,
            )

        assertEquals(listOf(glassesLauncher), activity.intentFilters)
    }

    private companion object {
        const val GLASSES_STATUS_ACTIVITY = "org.meshtastic.app.GlassesStatusActivity"
    }
}
