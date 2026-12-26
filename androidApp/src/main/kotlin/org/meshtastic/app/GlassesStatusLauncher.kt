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

import android.companion.virtual.VirtualDeviceManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.xr.projected.ProjectedContext
import androidx.xr.projected.experimental.ExperimentalProjectedApi
import co.touchlab.kermit.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import org.meshtastic.core.common.util.safeCatching

/** Starts the spoken mesh status on the connected glasses. Null while none are connected. */
@Composable
internal fun rememberGlassesStatusLauncher(): (() -> Unit)? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return null
    val context = LocalContext.current
    val connected by remember(context) { glassesConnected(context) }.collectAsStateWithLifecycle(false)
    return if (connected) ({ startGlassesStatus(context) }) else null
}

@OptIn(ExperimentalProjectedApi::class)
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
private fun glassesConnected(context: Context): Flow<Boolean> {
    // The library assumes the service exists, and a device without companion device support has none.
    if (context.getSystemService(VirtualDeviceManager::class.java) == null) return flowOf(false)
    return ProjectedContext.isProjectedDeviceConnected(context, Dispatchers.Default).catch { e ->
        Logger.w(e) { "Glasses connection is unknown" }
        emit(false)
    }
}

@OptIn(ExperimentalProjectedApi::class)
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
private fun startGlassesStatus(context: Context) {
    safeCatching {
        val intent =
            Intent(context, GlassesStatusActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        context.startActivity(intent, ProjectedContext.createProjectedActivityOptions(context).toBundle())
    }
        .onFailure { Logger.w(it) { "Mesh status did not start on the glasses" } }
}
