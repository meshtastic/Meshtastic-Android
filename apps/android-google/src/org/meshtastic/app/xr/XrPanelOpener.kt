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
package org.meshtastic.app.xr

import android.app.Application
import androidx.compose.runtime.State
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.navigation.PanelHost
import org.meshtastic.core.navigation.PanelOpener
import org.meshtastic.core.navigation.PanelTarget
import org.meshtastic.core.ui.viewmodel.DefaultPanelOpener
import org.meshtastic.feature.xr.PanelPlacement
import org.meshtastic.feature.xr.XrSpace
import org.meshtastic.feature.xr.placementFor
import org.meshtastic.feature.xr.windowIntent

/** On Android XR: Full Space docks the screen around the table, Home Space opens it in a window of its own. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, replaces = [DefaultPanelOpener::class])
@Inject
class XrPanelOpener(private val application: Application, private val xrSpace: XrSpace) : PanelOpener {
    override val canOpen: State<Boolean> = xrSpace.session

    override fun open(target: PanelTarget) {
        val placement = placementFor(target, xrSpace.fullSpace.value)
        if (placement == PanelPlacement.DOCKED_PANEL) {
            PanelHost.docked.open(target)
        } else {
            application.startActivity(windowIntent(application, target, placement))
        }
    }
}
