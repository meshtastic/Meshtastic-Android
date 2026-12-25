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
package org.meshtastic.app.widget

import org.meshtastic.app.manifest.MergedManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Glance's trampoline activities crash on any launch without their intent extra, and no widget here uses them. */
class GlanceTrampolineManifestTest {

    private val glanceActions =
        MergedManifest.load().components.map { it.name }.filter { it.startsWith(ACTION_PACKAGE) }

    @Test
    fun `crash-on-launch trampolines are absent from the merged manifest`() {
        // The receiver proves Glance's own manifest was merged, so a missing trampoline was really removed.
        assertTrue("$ACTION_PACKAGE.ActionCallbackBroadcastReceiver" in glanceActions, "Glance is not merged")

        assertEquals(emptyList(), glanceActions.filter { "Trampoline" in it })
    }

    private companion object {
        const val ACTION_PACKAGE = "androidx.glance.appwidget.action"
    }
}
