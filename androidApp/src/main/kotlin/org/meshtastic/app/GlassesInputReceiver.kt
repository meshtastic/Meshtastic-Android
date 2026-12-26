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

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import androidx.xr.projected.ProjectedActivityCompat
import androidx.xr.projected.experimental.ExperimentalProjectedApi
import co.touchlab.kermit.Logger
import org.meshtastic.core.common.util.PendingIntents
import org.meshtastic.core.common.util.safeCatching

/**
 * Names [activity] as the one the glasses send touchpad input to. Without it, taps still arrive while the activity is
 * in front.
 */
@OptIn(ExperimentalProjectedApi::class)
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
class GlassesInputReceiver(private val activity: ComponentActivity) {

    private var receiver: ProjectedActivityCompat? = null

    suspend fun register() {
        safeCatching {
            val created = ProjectedActivityCompat.create(activity)
            if (activity.lifecycle.currentState == Lifecycle.State.DESTROYED) {
                created.close()
            } else {
                receiver = created
                created.setActivityAsInputReceiver(inputIntent())
            }
        }
            .onFailure { Logger.w(it) { "Glasses input receiver was not registered" } }
    }

    fun clear() {
        receiver?.let { registered ->
            safeCatching { registered.use { it.clearActivityAsInputReceiver() } }
                .onFailure { Logger.w(it) { "Glasses input receiver was not cleared" } }
        }
        receiver = null
    }

    private fun inputIntent(): PendingIntent {
        val intent =
            Intent(activity, activity.javaClass)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_INPUT_ONLY, true)
        return PendingIntents.activity(activity, 0, intent)
    }

    companion object {
        private const val EXTRA_INPUT_ONLY = "org.meshtastic.app.GLASSES_INPUT_ONLY"

        /** Whether the system sent [intent] to route input, rather than the wearer asking for a new readout. */
        fun isInputOnly(intent: Intent) = intent.getBooleanExtra(EXTRA_INPUT_ONLY, false)
    }
}
