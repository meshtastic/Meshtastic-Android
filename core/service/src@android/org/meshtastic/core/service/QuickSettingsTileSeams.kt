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
package org.meshtastic.core.service

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.common.util.safeCatching

/** Asks the system to re-render the Quick Settings tile. */
interface TileRefresher {
    fun requestRefresh()
}

/** What the Quick Settings tile needs from the mesh service: whether it is up, and a way to start it. */
interface TileServiceControl {
    val isRunning: Boolean

    /** Returns whether the start was requested and accepted by the platform. */
    fun start(): Boolean
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class AndroidTileRefresher(private val context: Context) : TileRefresher {
    override fun requestRefresh() {
        safeCatching {
            TileService.requestListeningState(context, ComponentName(context, MeshQuickSettingsTileService::class.java))
        }
            .onFailure { error -> Logger.w(error) { "Quick Settings tile refresh request failed" } }
    }
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class AndroidTileServiceControl(private val context: Context, private val orchestrator: MeshServiceOrchestrator) :
    TileServiceControl {
    override val isRunning: Boolean
        get() = orchestrator.isRunning

    override fun start(): Boolean = MeshService.startService(context, ServiceStartTrigger.QuickSettingsTile)
}
