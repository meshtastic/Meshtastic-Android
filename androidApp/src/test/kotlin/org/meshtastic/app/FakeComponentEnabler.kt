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

import android.content.pm.PackageManager

internal class FakeComponentEnabler(initial: Map<String, Int>) : ComponentEnabler {
    constructor(
        entryPoints: List<String>,
    ) : this(entryPoints.associateWith { PackageManager.COMPONENT_ENABLED_STATE_DEFAULT })

    val states = initial.toMutableMap()

    override fun enabledSetting(className: String) = states.getValue(className)

    override fun setEnabledSetting(className: String, state: Int) {
        states[className] = state
    }
}
